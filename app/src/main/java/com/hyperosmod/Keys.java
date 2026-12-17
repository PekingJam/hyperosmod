package com.hyperosmod;

/**
 * Keys and defaults shared by the manager app and the hooked processes.
 *
 * <p>Keep this class free of Android dependencies: it is loaded in system_server and
 * SystemUI as well.</p>
 */
public final class Keys {
    public static final String PREFS_FILE = "hyperosmod";
    public static final String REMOTE_GROUP = "hyperosmod_prefs";

    /** SystemUI: force the packages in {@link #KEYGUARD_NOTIFY_TARGETS} onto the keyguard. */
    public static final String KEYGUARD_NOTIFY_TARGETS_ENABLED = "keyguard_notify_targets_enabled";
    /** Set&lt;String&gt; of packages whose notifications are always shown on the keyguard. */
    public static final String KEYGUARD_NOTIFY_TARGETS = "keyguard_notify_targets";
    /** SystemUI: keep keyguard notifications after unlocking. */
    public static final String KEEP_NOTIFICATION = "keep_notification";

    /** SystemUI: override the Monet seed color. */
    public static final String CUSTOM_THEME_ENABLED = "custom_theme_enabled";
    /** SystemUI: ARGB seed color used when {@link #CUSTOM_THEME_ENABLED} is on. */
    public static final String CUSTOM_THEME_COLOR = "custom_theme_color";

    /** system_server: reject updates of the packages in {@link #BLOCKED_PACKAGES}. */
    public static final String BLOCK_UPDATES_ENABLED = "block_updates_enabled";
    /** Set&lt;String&gt; of package names whose updates must be rejected. */
    public static final String BLOCKED_PACKAGES = "blocked_packages";

    /** Mi Fitness: restore the band &lt;-&gt; phone DND/zen-mode sync removed on Android 15+. */
    public static final String RESTORE_DND_SYNC = "restore_dnd_sync";

    /** Telephony/SIM spoofing for selected apps. */
    public static final String TELEPHONY_ENABLED = "telephony_enabled";
    /** Set&lt;String&gt; of packages that should receive the spoofed telephony values. */
    public static final String TELEPHONY_TARGETS = "telephony_targets";
    public static final String TELEPHONY_DEFAULT_SLOT = "telephony_default_slot";
    public static final String TELEPHONY_PRESET = "telephony_preset";

    public static final String TELEPHONY_PHONE = "phone";
    public static final String TELEPHONY_SIM_SERIAL = "sim_serial";
    public static final String TELEPHONY_NETWORK_COUNTRY = "network_country";
    public static final String TELEPHONY_NETWORK_OPERATOR = "network_operator";
    public static final String TELEPHONY_NETWORK_OPERATOR_NAME = "network_operator_name";
    public static final String TELEPHONY_SIM_COUNTRY = "sim_country";
    public static final String TELEPHONY_SIM_OPERATOR = "sim_operator";
    public static final String TELEPHONY_SIM_OPERATOR_NAME = "sim_operator_name";

    /** FCM/GCM wake-up and HyperOS restriction fixes. */
    public static final String FCM_FIX_ENABLED = "fcm_fix_enabled";
    public static final String FCM_TARGETS = "fcm_targets";
    public static final String FCM_KEEP_NOTIFICATION = "fcm_keep_notification";

    /** 特权增强：在 system_server 里给选定应用隐藏 VPN / 代理痕迹。 */
    public static final String PRIVILEGE_ENABLED = "privilege_enabled";
    /** Set&lt;String&gt; 需要被隐藏 VPN 的目标应用。 */
    public static final String PRIVILEGE_TARGETS = "privilege_targets";
    /** 安装完成后自动把新装应用加入 {@link #PRIVILEGE_TARGETS}。 */
    public static final String PRIVILEGE_AUTO_ADD = "privilege_auto_add";
    /** system_server 在全新安装完成后发给主模块的显式广播。 */
    public static final String ACTION_PACKAGE_INSTALLED = "com.hyperosmod.action.PACKAGE_INSTALLED";
    /** {@link #ACTION_PACKAGE_INSTALLED} 携带的新装包名。 */
    public static final String EXTRA_PACKAGE = "package";
    /** Set&lt;String&gt; 需要从目标应用眼里消失的代理应用（sing-box / Clash 等）。 */
    public static final String PRIVILEGE_HIDDEN_APPS = "privilege_hidden_apps";
    /** 把 tun/ppp 接口名改成以 {@link #PRIVILEGE_IFACE_PREFIX} 开头的普通网卡名。 */
    public static final String PRIVILEGE_IFACE_RENAME = "privilege_iface_rename";
    public static final String PRIVILEGE_IFACE_PREFIX = "privilege_iface_prefix";

    /** 应用选择页：勾选名单时是否排除系统应用（纯 UI 偏好）。 */
    public static final String PICKER_EXCLUDE_SYSTEM = "picker_exclude_system";

    /** Preference key for one telephony field of SIM slot 0 or 1. */
    public static String telephony(String field, int slot) {
        return "telephony_" + field + "_" + slot;
    }

    /** Material-ish indigo used when the user enables the color override without picking one. */
    public static final int DEFAULT_THEME_COLOR = 0xFF4C6FFF;

    private Keys() {
    }
}
