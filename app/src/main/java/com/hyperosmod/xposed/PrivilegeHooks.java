package com.hyperosmod.xposed;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.ProxyInfo;
import android.os.Binder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface;

/**
 * 「特权增强」：在 system_server 里对选定应用隐藏 VPN / 代理痕迹。
 *
 * <p>思路来自 sing-box-for-android 的 Privileged Enhancement，但实现层次不同：那边在
 * {@code ConnectivityService} 和 {@code AppsFilter} 内部逐个方法 hook，需要处理可更新
 * 模块（connectivity APEX）自带的 ClassLoader；这里选的是两个更稳定的「出口」：</p>
 *
 * <ul>
 *   <li><b>Parcel 出口</b>：{@code NetworkCapabilities / LinkProperties / NetworkInfo}
 *       的 {@code writeToParcel}。所有跨进程返回给应用的网络信息都必须经过这里，
 *       而 binder 线程上 {@link Binder#getCallingUid()} 正好是被查询应用自己的 uid。
 *       一处 hook 就覆盖 getNetworkCapabilities / getAllNetworks / getActiveNetwork /
 *       getLinkProperties 等所有查询方式，也不必关心 ConnectivityService 被搬到了哪个
 *       APEX、方法签名怎么变。</li>
 *   <li><b>包可见性出口</b>：{@code AppsFilterBase#shouldFilterApplication}。这是
 *       PackageManagerService 在给调用者过滤包列表时必经的一步，返回 true 即对调用者隐藏，
 *       一次 hook 覆盖 getInstalledPackages / queryIntent* / getPackageInfo 等所有路径。</li>
 * </ul>
 *
 * <p>设置读取走本模块既有的远程 SharedPreferences（{@link HookPrefs}），不需要额外的
 * 配置文件或自定义 binder 事务；hook 常驻安装、运行时判开关，改设置不用重启系统。</p>
 */
final class PrivilegeHooks {
    private final XposedInterface xposed;
    private final ClassLoader classLoader;

    /** 防止「复制对象 → writeToParcel」这一步又进到自己的 hook 里。 */
    private static final ThreadLocal<Boolean> IN_WRITE = new ThreadLocal<>();

    private static volatile Method removeTransportType;
    private static volatile Method addCapability;
    private static volatile Method setInterfaceName;
    private static volatile Method setHttpProxy;

    PrivilegeHooks(XposedInterface xposed, ClassLoader classLoader) {
        this.xposed = xposed;
        this.classLoader = classLoader;
    }

    void install() {
        int hooks = 0;
        hooks += hookNetworkCapabilities();
        hooks += hookLinkProperties();
        hooks += hookNetworkInfo();
        hooks += hookAppsFilter();
        try {
            new VpnInterfaceRename(xposed, classLoader).install();
        } catch (Throwable t) {
            Logs.w("privilege: kernel interface rename unavailable", t);
        }
        Logs.i("privilege: installed " + hooks + " hook families in system_server");
    }

    // ─────────────────────────── NetworkCapabilities ───────────────────────────

    private int hookNetworkCapabilities() {
        Method write = Reflect.findMethod(NetworkCapabilities.class, "writeToParcel",
                Parcel.class, int.class);
        if (write == null) {
            Logs.w("privilege: NetworkCapabilities#writeToParcel not found", null);
            return 0;
        }
        try {
            xposed.hook(write).intercept(chain -> {
                Object self = chain.getThisObject();
                if (IN_WRITE.get() != null || !(self instanceof NetworkCapabilities)) {
                    return chain.proceed();
                }
                if (!PrivilegeState.isTargetUid(Binder.getCallingUid())) {
                    return chain.proceed();
                }
                NetworkCapabilities copy = copyCapabilities((NetworkCapabilities) self);
                if (copy == null) {
                    return chain.proceed();
                }
                stripVpn(copy);
                IN_WRITE.set(Boolean.TRUE);
                try {
                    return chain.proceedWith(copy, new Object[]{chain.getArg(0), chain.getArg(1)});
                } finally {
                    IN_WRITE.remove();
                }
            });
            return 1;
        } catch (Throwable t) {
            Logs.w("privilege: hook NetworkCapabilities failed", t);
            return 0;
        }
    }

    private static void stripVpn(NetworkCapabilities caps) {
        try {
            Method remove = removeTransportType;
            if (remove == null) {
                remove = NetworkCapabilities.class.getMethod("removeTransportType", int.class);
                remove.setAccessible(true);
                removeTransportType = remove;
            }
            remove.invoke(caps, NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignored) {
            // 老版本没有 removeTransportType 时退回直接清位字段。
            Reflect.call(caps, "clearAllTransports");
        }
        try {
            Method add = addCapability;
            if (add == null) {
                add = NetworkCapabilities.class.getMethod("addCapability", int.class);
                add.setAccessible(true);
                addCapability = add;
            }
            add.invoke(caps, NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
        } catch (Throwable ignored) {
            // 缺 NOT_VPN 能力只会让「是否 VPN」更可疑，不影响其它字段。
        }
        Object info = Reflect.getField(caps, "mTransportInfo");
        if (info != null && info.getClass().getName().contains("VpnTransportInfo")) {
            Reflect.setField(caps, "mTransportInfo", null);
        }
        Reflect.setField(caps, "mUnderlyingNetworks", null);
        Reflect.setField(caps, "mOwnerUid", Process.INVALID_UID);
    }

    private static NetworkCapabilities copyCapabilities(NetworkCapabilities source) {
        IN_WRITE.set(Boolean.TRUE);
        try {
            try {
                Constructor<NetworkCapabilities> ctor = NetworkCapabilities.class
                        .getDeclaredConstructor(NetworkCapabilities.class, long.class);
                ctor.setAccessible(true);
                return ctor.newInstance(source, 0L);
            } catch (Throwable ignored) {
                // API 31 之前没有带 timeout 的复制构造。
            }
            try {
                Constructor<NetworkCapabilities> ctor = NetworkCapabilities.class
                        .getDeclaredConstructor(NetworkCapabilities.class);
                ctor.setAccessible(true);
                return ctor.newInstance(source);
            } catch (Throwable ignored) {
                // 最后走 parcel 克隆。
            }
            return cloneViaParcel(source, NetworkCapabilities.CREATOR);
        } finally {
            IN_WRITE.remove();
        }
    }

    // ─────────────────────────── LinkProperties ───────────────────────────

    private int hookLinkProperties() {
        Method write = Reflect.findMethod(LinkProperties.class, "writeToParcel",
                Parcel.class, int.class);
        if (write == null) {
            Logs.w("privilege: LinkProperties#writeToParcel not found", null);
            return 0;
        }
        try {
            xposed.hook(write).intercept(chain -> {
                Object self = chain.getThisObject();
                if (IN_WRITE.get() != null || !(self instanceof LinkProperties)) {
                    return chain.proceed();
                }
                if (!PrivilegeState.isTargetUid(Binder.getCallingUid())) {
                    return chain.proceed();
                }
                IN_WRITE.set(Boolean.TRUE);
                LinkProperties copy;
                try {
                    copy = cloneViaParcel((LinkProperties) self, LinkProperties.CREATOR);
                } finally {
                    IN_WRITE.remove();
                }
                if (copy == null) {
                    return chain.proceed();
                }
                sanitizeLinkProperties(copy);
                IN_WRITE.set(Boolean.TRUE);
                try {
                    return chain.proceedWith(copy, new Object[]{chain.getArg(0), chain.getArg(1)});
                } finally {
                    IN_WRITE.remove();
                }
            });
            return 1;
        } catch (Throwable t) {
            Logs.w("privilege: hook LinkProperties failed", t);
            return 0;
        }
    }

    private static void sanitizeLinkProperties(LinkProperties lp) {
        String iface = lp.getInterfaceName();
        if (PrivilegeState.isVpnInterface(iface)) {
            String fake = PrivilegeState.renameEnabled()
                    ? PrivilegeState.fakeInterfaceName(iface) : null;
            setInterface(lp, fake);
            rewriteRouteInterfaces(lp, fake);
            dropVpnStackedLinks(lp);
        }
        stripLoopbackProxy(lp);
    }

    private static void setInterface(LinkProperties lp, String name) {
        try {
            Method method = setInterfaceName;
            if (method == null) {
                method = LinkProperties.class.getMethod("setInterfaceName", String.class);
                method.setAccessible(true);
                setInterfaceName = method;
            }
            method.invoke(lp, name);
        } catch (Throwable ignored) {
            // 拿不到 setter 时保留原名，至少其它字段已经处理过。
        }
    }

    /** 路由里也带着网卡名（tun0），只改 LinkProperties 的 interfaceName 不够。 */
    private static void rewriteRouteInterfaces(LinkProperties lp, String fake) {
        Object routes = Reflect.call(lp, "getRoutes");
        if (!(routes instanceof List)) {
            return;
        }
        for (Object route : (List<?>) routes) {
            Object iface = Reflect.call(route, "getInterface");
            if (iface instanceof String && PrivilegeState.isVpnInterface((String) iface)) {
                Reflect.setField(route, "mInterface", fake);
            }
        }
    }

    private static void dropVpnStackedLinks(LinkProperties lp) {
        Object stacked = Reflect.call(lp, "getStackedLinks");
        if (!(stacked instanceof List)) {
            return;
        }
        for (Object link : (List<?>) stacked) {
            if (!(link instanceof LinkProperties)) {
                continue;
            }
            String iface = ((LinkProperties) link).getInterfaceName();
            if (PrivilegeState.isVpnInterface(iface)) {
                Reflect.call(lp, "removeStackedLink", iface);
            }
        }
    }

    /** 只清掉指向本机的代理（Clash/sing-box 的典型配置），企业代理保持原样。 */
    private static void stripLoopbackProxy(LinkProperties lp) {
        Object proxy = Reflect.call(lp, "getHttpProxy");
        if (!(proxy instanceof ProxyInfo)) {
            return;
        }
        String host = ((ProxyInfo) proxy).getHost();
        if (host == null) {
            return;
        }
        String lower = host.toLowerCase(java.util.Locale.US);
        if (!lower.equals("127.0.0.1") && !lower.equals("localhost") && !lower.equals("::1")) {
            return;
        }
        try {
            Method method = setHttpProxy;
            if (method == null) {
                method = LinkProperties.class.getMethod("setHttpProxy", ProxyInfo.class);
                method.setAccessible(true);
                setHttpProxy = method;
            }
            method.invoke(lp, new Object[]{null});
        } catch (Throwable ignored) {
            // 清不掉就保留，属于次要痕迹。
        }
    }

    // ─────────────────────────── NetworkInfo ───────────────────────────

    private int hookNetworkInfo() {
        Method write = Reflect.findMethod(NetworkInfo.class, "writeToParcel",
                Parcel.class, int.class);
        if (write == null) {
            Logs.w("privilege: NetworkInfo#writeToParcel not found", null);
            return 0;
        }
        try {
            xposed.hook(write).intercept(chain -> {
                Object self = chain.getThisObject();
                if (IN_WRITE.get() != null || !(self instanceof NetworkInfo)) {
                    return chain.proceed();
                }
                if (!PrivilegeState.isTargetUid(Binder.getCallingUid())) {
                    return chain.proceed();
                }
                IN_WRITE.set(Boolean.TRUE);
                NetworkInfo copy;
                try {
                    copy = cloneViaParcel((NetworkInfo) self, NetworkInfo.CREATOR);
                } finally {
                    IN_WRITE.remove();
                }
                if (copy == null || copy.getType() != ConnectivityManager.TYPE_VPN) {
                    return chain.proceed();
                }
                // 把「VPN」这个类型换成 WIFI：只影响类型与类型名，连接状态原样保留。
                Reflect.setField(copy, "mNetworkType", ConnectivityManager.TYPE_WIFI);
                Reflect.setField(copy, "mTypeName", "WIFI");
                IN_WRITE.set(Boolean.TRUE);
                try {
                    return chain.proceedWith(copy, new Object[]{chain.getArg(0), chain.getArg(1)});
                } finally {
                    IN_WRITE.remove();
                }
            });
            return 1;
        } catch (Throwable t) {
            Logs.w("privilege: hook NetworkInfo failed", t);
            return 0;
        }
    }

    // ─────────────────────────── AppsFilter ───────────────────────────

    private int hookAppsFilter() {
        String[] candidates = {
                "com.android.server.pm.AppsFilterBase",
                "com.android.server.pm.AppsFilterImpl",
        };
        int hooked = 0;
        for (String name : candidates) {
            Class<?> type = Reflect.findClass(classLoader, name);
            if (type == null) {
                continue;
            }
            for (Method method : type.getDeclaredMethods()) {
                if (!"shouldFilterApplication".equals(method.getName())) {
                    continue;
                }
                Class<?>[] types = method.getParameterTypes();
                int uidIndex = -1;
                int stateIndex = -1;
                for (int i = 0; i < types.length; i++) {
                    if (types[i] == int.class && uidIndex < 0) {
                        uidIndex = i;
                    } else if (types[i].getName().endsWith("PackageStateInternal")
                            || types[i].getName().endsWith("PackageSetting")) {
                        stateIndex = i;
                    }
                }
                if (uidIndex < 0 || stateIndex < 0) {
                    continue;
                }
                final int uidArg = uidIndex;
                final int stateArg = stateIndex;
                try {
                    method.setAccessible(true);
                    xposed.hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        if (Boolean.TRUE.equals(result)) {
                            return result;
                        }
                        Object uidValue = chain.getArg(uidArg);
                        if (!(uidValue instanceof Number)) {
                            return result;
                        }
                        int uid = ((Number) uidValue).intValue();
                        if (!PrivilegeState.isTargetUid(uid)) {
                            return result;
                        }
                        if (PrivilegeState.isHiddenPackage(
                                PrivilegeState.packageNameOf(chain.getArg(stateArg)))) {
                            return Boolean.TRUE;
                        }
                        return result;
                    });
                    hooked++;
                } catch (Throwable t) {
                    Logs.w("privilege: hook " + name + "#" + method.getName() + " failed", t);
                }
            }
        }
        if (hooked == 0) {
            Logs.w("privilege: no AppsFilter#shouldFilterApplication overload hooked", null);
        }
        return hooked > 0 ? 1 : 0;
    }

    // ─────────────────────────── 共用 ───────────────────────────

    @SuppressWarnings("unchecked")
    private static <T> T cloneViaParcel(Parcelable source, Parcelable.Creator<T> creator) {
        Parcel parcel = Parcel.obtain();
        try {
            source.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return creator.createFromParcel(parcel);
        } catch (Throwable t) {
            Logs.w("privilege: clone via parcel failed", t);
            return null;
        } finally {
            parcel.recycle();
        }
    }
}
