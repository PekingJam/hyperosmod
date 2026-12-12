package com.hyperosmod.xposed;

import java.lang.reflect.Method;
import java.net.NetworkInterface;

import io.github.libxposed.api.XposedInterface;

/**
 * 目标应用进程内的「接口名伪装」。
 *
 * <p>system_server 侧只能改它自己发出去的 {@code LinkProperties}；应用若自己枚举
 * {@link NetworkInterface#getNetworkInterfaces()}，读的是内核，必须在该应用进程里改名。
 * 所以这个 hook 只在「特权增强」开着、且当前进程的包名在目标名单里时才安装——这也意味着
 * 用户要真正挡住接口枚举，需要把目标应用一并勾进 LSPosed 作用域。</p>
 *
 * <p>只改名字，不隐藏接口：把 tun0 → wlan1 这类映射做出来即可骗过
 * {@code name.startsWith("tun")} 一类的判断，同时不会让应用拿到一个「名字不存在」的
 * 网卡对象（那反而更容易崩）。</p>
 */
final class NetworkInterfaceHooks {
    private final XposedInterface xposed;
    private final ClassLoader classLoader;

    NetworkInterfaceHooks(XposedInterface xposed, ClassLoader classLoader) {
        this.xposed = xposed;
        this.classLoader = classLoader;
    }

    void install() {
        int hooked = 0;
        hooked += hookName("getName");
        hooked += hookName("getDisplayName");
        if (hooked == 0) {
            Logs.w("privilege: NetworkInterface name hooks not installed", null);
        } else {
            Logs.i("privilege: NetworkInterface name hooks = " + hooked);
        }
    }

    private int hookName(String methodName) {
        try {
            Method method = Reflect.findMethod(NetworkInterface.class, methodName);
            if (method == null || method.getParameterCount() != 0) {
                return 0;
            }
            xposed.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                if (!(result instanceof String)) {
                    return result;
                }
                String name = (String) result;
                if (!PrivilegeState.isVpnInterface(name)) {
                    return name;
                }
                return PrivilegeState.renameEnabled()
                        ? PrivilegeState.fakeInterfaceName(name) : name;
            });
            return 1;
        } catch (Throwable t) {
            Logs.w("privilege: hook NetworkInterface#" + methodName + " failed", t);
            return 0;
        }
    }
}
