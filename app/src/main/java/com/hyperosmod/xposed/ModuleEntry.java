package com.hyperosmod.xposed;

import androidx.annotation.NonNull;

import io.github.libxposed.api.XposedModule;

/**
 * libxposed API 102 entry point.
 *
 * <p>The module declares only static scopes ({@code system} and
 * {@code com.android.systemui}), so this entry is loaded in exactly those processes.</p>
 */
public final class ModuleEntry extends XposedModule {
    private String processName = "";

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        Logs.attach(this);
        HookPrefs.init(this);
        processName = param.getProcessName();
        Logs.i("Loaded in " + processName + " (systemServer=" + param.isSystemServer() + ")");
    }

    @Override
    public void onSystemServerStarting(@NonNull SystemServerStartingParam param) {
        try {
            new UpdateGuard(this, param.getClassLoader()).install();
        } catch (Throwable t) {
            Logs.e("Failed to install update guard", t);
        }
        try {
            new FcmSystemHooks(this, param.getClassLoader()).install();
        } catch (Throwable t) {
            Logs.e("Failed to install FCM system hooks", t);
        }
        try {
            new PrivilegeHooks(this, param.getClassLoader()).install();
        } catch (Throwable t) {
            Logs.e("Failed to install privilege hooks", t);
        }
    }

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        String packageName = param.getPackageName();
        if (!param.isFirstPackage()) {
            return;
        }
        if ("com.android.systemui".equals(processName)
                && "com.android.systemui".equals(packageName)) {
            try {
                new SystemUiHooks(this, param.getClassLoader()).install();
            } catch (Throwable t) {
                Logs.e("Failed to install SystemUI hooks", t);
            }
            return;
        }
        if ("com.miui.home".equals(packageName)) {
            try {
                new GestureLineHook(this, param.getClassLoader()).install();
            } catch (Throwable t) {
                Logs.e("Failed to install gesture-line hooks", t);
            }
            return;
        }
        if (("com.mi.health".equals(packageName) || "com.xiaomi.wearable".equals(packageName))) {
            try {
                new MiFitnessHooks(this, param.getClassLoader()).install();
            } catch (Throwable t) {
                Logs.e("Failed to install Mi Fitness DND hooks", t);
            }
        }
        if (HookPrefs.getBoolean(com.hyperosmod.Keys.TELEPHONY_ENABLED, false)
                && HookPrefs.getStringSet(com.hyperosmod.Keys.TELEPHONY_TARGETS)
                .contains(packageName)) {
            try {
                new TelephonyHooks(this, param.getClassLoader()).install();
            } catch (Throwable t) {
                Logs.e("Failed to install telephony hooks", t);
            }
        }
        if (HookPrefs.getBoolean(com.hyperosmod.Keys.PRIVILEGE_ENABLED, false)
                && HookPrefs.getBoolean(com.hyperosmod.Keys.PRIVILEGE_IFACE_RENAME, true)
                && HookPrefs.getStringSet(com.hyperosmod.Keys.PRIVILEGE_TARGETS)
                .contains(packageName)) {
            try {
                new NetworkInterfaceHooks(this, param.getClassLoader()).install();
            } catch (Throwable t) {
                Logs.e("Failed to install interface rename hooks", t);
            }
        }
        if ("com.miui.powerkeeper".equals(packageName)) {
            try {
                new FcmPowerkeeperHooks(this, param.getClassLoader()).install();
            } catch (Throwable t) {
                Logs.e("Failed to install FCM powerkeeper hooks", t);
            }
        }
    }
}
