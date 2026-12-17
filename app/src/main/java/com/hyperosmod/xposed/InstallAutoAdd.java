package com.hyperosmod.xposed;

import android.content.Context;
import android.content.Intent;

import com.hyperosmod.Keys;

import java.lang.reflect.Method;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;

/**
 * 新装应用自动加入「隐藏 VPN」名单。
 *
 * <p>主模块只有被打开时才能发现新装的包，用户经常忘记回去补勾。这里在 system_server 的
 * {@code InstallPackageHelper#handlePackagePostInstall} 之后拿到安装结果，通过一条显式
 * 广播（setPackage 指向主模块）让它把新包写进名单；名单写回远程 SharedPreferences 后，
 * 特权增强最多 3.5s 内对目标应用生效，不用重启系统。</p>
 *
 * <p>只处理全新安装（{@code isUpdate()} 为 false），更新已有应用不动；主模块自己、
 * 代理客户端（{@link Keys#PRIVILEGE_HIDDEN_APPS}）以及已在名单里的包跳过；
 * 取消勾选 {@link Keys#PRIVILEGE_AUTO_ADD} 后即时停止。</p>
 */
final class InstallAutoAdd {
    private static final String MODULE_PACKAGE = "com.hyperosmod";
    /** PackageManager.INSTALL_SUCCEEDED，SDK 里是 @hide。 */
    private static final int INSTALL_SUCCEEDED = 1;
    /** Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND，SDK 里是 @hide。 */
    private static final int FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000;
    /** Intent.FLAG_INCLUDE_STOPPED_PACKAGES。 */
    private static final int FLAG_INCLUDE_STOPPED_PACKAGES = 0x00000020;

    private final XposedInterface xposed;
    private final ClassLoader classLoader;

    InstallAutoAdd(XposedInterface xposed, ClassLoader classLoader) {
        this.xposed = xposed;
        this.classLoader = classLoader;
    }

    void install() {
        Class<?> helper = Reflect.findClass(classLoader,
                "com.android.server.pm.InstallPackageHelper");
        if (helper == null) {
            Logs.w("auto-add: InstallPackageHelper not found; new installs will not be added", null);
            return;
        }
        Method postInstall = findPostInstall(helper);
        if (postInstall == null) {
            Logs.w("auto-add: handlePackagePostInstall not found; new installs will not be added", null);
            return;
        }
        xposed.hook(postInstall).intercept(chain -> {
            Object result = chain.proceed();
            try {
                maybeAnnounce(chain.getThisObject(), chain.getArg(0));
            } catch (Throwable t) {
                Logs.w("auto-add: post-install announce failed", t);
            }
            return result;
        });
        Logs.i("auto-add: hooked InstallPackageHelper#handlePackagePostInstall");
        try {
            hookWakePathGate();
        } catch (Throwable t) {
            Logs.w("auto-add: wake-path gate hook failed", t);
        }
    }

    /**
     * HyperOS 在 {@code BroadcastQueueImpl#shouldSkipReceiver} 里以
     * 「Security_WakePath Restrict」拦掉发往未运行应用的显式广播。模块进程被系统回收后
     * 正是这种情况，所以只对这条自动加入广播放行，其余广播保持原样。
     */
    private void hookWakePathGate() {
        Class<?> queue = Reflect.findClass(classLoader,
                "com.android.server.am.BroadcastQueueImpl");
        if (queue == null) {
            return;
        }
        int hooked = 0;
        for (Method method : queue.getDeclaredMethods()) {
            if (!method.getName().equals("shouldSkipReceiver")
                    || method.getReturnType() != String.class
                    || method.getParameterCount() != 3) {
                continue;
            }
            method.setAccessible(true);
            xposed.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object skip = chain.proceed();
                        if (!(skip instanceof String)) {
                            return skip;
                        }
                        Object record = chain.getArg(1);
                        Object rawIntent = Reflect.getField(record, "intent");
                        if (!(rawIntent instanceof Intent)) {
                            return skip;
                        }
                        Intent intent = (Intent) rawIntent;
                        if (Keys.ACTION_PACKAGE_INSTALLED.equals(intent.getAction())
                                && MODULE_PACKAGE.equals(intent.getPackage())) {
                            Logs.i("auto-add: bypassed wake-path skip (" + skip + ")");
                            return null;
                        }
                        return skip;
                    });
            hooked++;
        }
        if (hooked == 0) {
            Logs.w("auto-add: BroadcastQueueImpl#shouldSkipReceiver not found", null);
        } else {
            Logs.i("auto-add: hooked BroadcastQueueImpl#shouldSkipReceiver");
        }
    }

    private static Method findPostInstall(Class<?> helper) {
        for (Method method : helper.getDeclaredMethods()) {
            if (!method.getName().equals("handlePackagePostInstall")
                    || method.getParameterCount() != 2) {
                continue;
            }
            Class<?>[] types = method.getParameterTypes();
            if (!"com.android.server.pm.InstallRequest".equals(types[0].getName())
                    || types[1] != boolean.class) {
                continue;
            }
            method.setAccessible(true);
            return method;
        }
        return null;
    }

    private static void maybeAnnounce(Object helper, Object request) {
        if (helper == null || request == null) {
            return;
        }
        if (!HookPrefs.getBoolean(Keys.PRIVILEGE_AUTO_ADD, true)) {
            return;
        }
        Object code = Reflect.call(request, "getReturnCode");
        if (!(code instanceof Integer) || (Integer) code != INSTALL_SUCCEEDED) {
            return;
        }
        Object update = Reflect.call(request, "isUpdate");
        if (!(update instanceof Boolean) || (Boolean) update) {
            return;
        }
        Object archived = Reflect.call(request, "isArchived");
        if (archived instanceof Boolean && (Boolean) archived) {
            return;
        }
        Object name = Reflect.call(request, "getName");
        if (!(name instanceof String)) {
            return;
        }
        String pkg = (String) name;
        if (pkg.isEmpty() || MODULE_PACKAGE.equals(pkg)) {
            return;
        }
        Set<String> hidden = HookPrefs.getStringSet(Keys.PRIVILEGE_HIDDEN_APPS);
        if (hidden.contains(pkg)) {
            return;
        }
        Set<String> targets = HookPrefs.getStringSet(Keys.PRIVILEGE_TARGETS);
        if (targets.contains(pkg)) {
            return;
        }
        Context context = systemContext(helper);
        if (context == null) {
            Logs.w("auto-add: no system context to broadcast " + pkg, null);
            return;
        }
        Intent intent = new Intent(Keys.ACTION_PACKAGE_INSTALLED);
        intent.setPackage(MODULE_PACKAGE);
        intent.putExtra(Keys.EXTRA_PACKAGE, pkg);
        intent.addFlags(FLAG_RECEIVER_INCLUDE_BACKGROUND);
        intent.addFlags(FLAG_INCLUDE_STOPPED_PACKAGES);
        try {
            context.sendBroadcast(intent);
            Logs.i("auto-add: announced new package " + pkg);
        } catch (Throwable t) {
            Logs.w("auto-add: sendBroadcast failed for " + pkg, t);
        }
    }

    /** system_server 里拿到一个可用的 Context：优先 InstallPackageHelper 持有的 PMS Context。 */
    private static Context systemContext(Object helper) {
        Object pm = Reflect.getField(helper, "mPm");
        Object ctx = Reflect.getField(pm, "mContext");
        if (ctx instanceof Context) {
            return (Context) ctx;
        }
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object thread = activityThread.getMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                Object sys = activityThread.getMethod("getSystemContext").invoke(thread);
                if (sys instanceof Context) {
                    return (Context) sys;
                }
            }
        } catch (Throwable ignored) {
            // Fall through to null; caller logs.
        }
        return null;
    }
}
