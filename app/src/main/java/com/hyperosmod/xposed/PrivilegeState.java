package com.hyperosmod.xposed;

import android.os.Process;
import android.os.SystemClock;

import com.hyperosmod.Keys;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「特权增强」在 system_server 里的设置快照与判定。
 *
 * <p>和 sing-box-for-android 的做法相比，这里不需要额外的设置文件，也不需要自定义
 * binder 事务：本模块本来就有 App ↔ hook 的远程 SharedPreferences 通道，设置直接读
 * {@link HookPrefs}。省掉的那套文件/事务同步，正是「结合本模块现状」的部分。</p>
 *
 * <p>热路径（每一次 parcel 写出、每一次包可见性判断）都会走到这里，所以判定结果按 uid
 * 缓存 {@value #TTL_MS}ms；设置变化最多 1.5s（HookPrefs 自己的 TTL）+ 2s 后生效，
 * 不需要重启 system_server。</p>
 */
final class PrivilegeState {
    private static final long TTL_MS = 2000L;

    /** 判定为「代理隧道」的网卡名前缀：tun/utun、ppp、wireguard、ipsec、tap。 */
    private static final String[] VPN_PREFIXES = {"tun", "utun", "ppp", "wg", "ipsec", "tap"};

    private static final ConcurrentHashMap<Integer, Boolean> UID_TARGET_CACHE = new ConcurrentHashMap<>();
    private static volatile long cacheBuiltAt;

    /** 防止「查 uid → 包名」的反射调用又绕回我们自己的 hook，形成递归。 */
    private static final ThreadLocal<Boolean> IN_LOOKUP = new ThreadLocal<>();

    private static volatile Method getPackagesForUid;
    private static volatile Object packageManager;

    private PrivilegeState() {
    }

    static boolean isActive() {
        return HookPrefs.getBoolean(Keys.PRIVILEGE_ENABLED, false);
    }

    static boolean isTargetUid(int uid) {
        if (uid < Process.FIRST_APPLICATION_UID) {
            return false;
        }
        if (!isActive()) {
            return false;
        }
        long now = SystemClock.uptimeMillis();
        if (now - cacheBuiltAt > TTL_MS) {
            UID_TARGET_CACHE.clear();
            cacheBuiltAt = now;
        }
        Boolean cached = UID_TARGET_CACHE.get(uid);
        if (cached != null) {
            return cached;
        }
        boolean target = false;
        Set<String> targets = HookPrefs.getStringSet(Keys.PRIVILEGE_TARGETS);
        if (!targets.isEmpty()) {
            String[] packages = packagesForUid(uid);
            if (packages != null) {
                for (String name : packages) {
                    if (targets.contains(name)) {
                        target = true;
                        break;
                    }
                }
            }
        }
        UID_TARGET_CACHE.put(uid, target);
        return target;
    }

    /** 该包名是否需要从目标应用眼里消失（代理客户端本身）。 */
    static boolean isHiddenPackage(String packageName) {
        if (packageName == null || !isActive()) {
            return false;
        }
        Set<String> hidden = HookPrefs.getStringSet(Keys.PRIVILEGE_HIDDEN_APPS);
        return !hidden.isEmpty() && hidden.contains(packageName);
    }

    static boolean isVpnInterface(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        for (String prefix : VPN_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    static boolean renameEnabled() {
        return HookPrefs.getBoolean(Keys.PRIVILEGE_IFACE_RENAME, true);
    }

    /**
     * 把 tun0 映射成 wlan1 这种「像物理网卡」的名字。
     *
     * <p>前缀本身以数字结尾（例如用户写 {@code ap0}）时直接当前缀用，不再追加数字；
     * 否则追加 1-4 之间一个由原名字决定的稳定数字。内核接口名上限 15 字节，超长会截断。</p>
     */
    static String fakeInterfaceName(String original) {
        String prefix = HookPrefs.getString(Keys.PRIVILEGE_IFACE_PREFIX, "wlan");
        StringBuilder builder = new StringBuilder();
        if (prefix != null) {
            for (int i = 0; i < prefix.length(); i++) {
                char ch = prefix.charAt(i);
                if (Character.isLetterOrDigit(ch) || ch == '_') {
                    builder.append(ch);
                }
            }
        }
        if (builder.length() == 0) {
            builder.append("wlan");
        }
        String base = builder.toString();
        if (Character.isDigit(base.charAt(base.length() - 1))) {
            return truncate(base, 15);
        }
        int suffix = original == null ? 1 : Math.abs(original.hashCode() % 4) + 1;
        return truncate(base + suffix, 15);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** PackageStateInternal / PackageSetting 之类的对象里取出包名。 */
    static String packageNameOf(Object state) {
        if (state == null) {
            return null;
        }
        Object name = Reflect.call(state, "getPackageName");
        if (name instanceof String) {
            return (String) name;
        }
        Object fieldValue = Reflect.getField(state, "mPackageName");
        if (fieldValue instanceof String) {
            return (String) fieldValue;
        }
        Object setting = Reflect.getField(state, "mPkgSetting");
        return setting == null ? null : (String) Reflect.call(setting, "getName");
    }

    private static String[] packagesForUid(int uid) {
        if (IN_LOOKUP.get() != null) {
            return null;
        }
        IN_LOOKUP.set(Boolean.TRUE);
        try {
            Object manager = packageManager;
            if (manager == null) {
                manager = Class.forName("android.app.AppGlobals")
                        .getMethod("getPackageManager").invoke(null);
                if (manager == null) {
                    return null;
                }
                packageManager = manager;
            }
            Method method = getPackagesForUid;
            if (method == null) {
                method = manager.getClass().getMethod("getPackagesForUid", int.class);
                method.setAccessible(true);
                getPackagesForUid = method;
            }
            Object result = method.invoke(manager, uid);
            return result instanceof String[] ? (String[]) result : null;
        } catch (Throwable t) {
            return null;
        } finally {
            IN_LOOKUP.remove();
        }
    }
}
