package com.hyperosmod;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Process;

import com.hyperosmod.data.Prefs;

import java.util.Set;

/**
 * 接收 system_server 在全新安装完成后发来的包名，自动加入隐藏 VPN 名单。
 *
 * <p>只接受系统 uid 发来的广播，并确认包确实已安装；代理客户端（已在
 * {@link Keys#PRIVILEGE_HIDDEN_APPS} 里）不自动加入，避免把 VPN 状态从代理客户端
 * 自己眼里藏掉。</p>
 */
public final class InstallAutoAddReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null
                || !Keys.ACTION_PACKAGE_INSTALLED.equals(intent.getAction())) {
            return;
        }
        String pkg = intent.getStringExtra(Keys.EXTRA_PACKAGE);
        int sender = Integer.MIN_VALUE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                sender = getSentFromUid();
            } catch (Throwable ignored) {
                // 拿不到发送方 uid 时按未知处理。
            }
        }
        if (sender != Integer.MIN_VALUE
                && sender != Process.SYSTEM_UID
                && sender != Process.ROOT_UID
                && sender != -1) {
            return;
        }
        if (pkg == null || pkg.isEmpty() || context.getPackageName().equals(pkg)) {
            return;
        }
        if (!Prefs.getBoolean(Keys.PRIVILEGE_AUTO_ADD, true)) {
            return;
        }
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
        } catch (Throwable t) {
            return;
        }
        if (Prefs.getStringSet(Keys.PRIVILEGE_HIDDEN_APPS).contains(pkg)) {
            return;
        }
        Set<String> targets = Prefs.getStringSet(Keys.PRIVILEGE_TARGETS);
        if (targets.add(pkg)) {
            Prefs.setStringSet(Keys.PRIVILEGE_TARGETS, targets);
            android.util.Log.i("HyperOSMod", "auto-add: added " + pkg + " sender=" + sender);
        }
    }
}
