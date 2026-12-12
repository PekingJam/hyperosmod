package com.hyperosmod.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.util.TypedValue;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.hyperosmod.App;
import com.hyperosmod.Keys;
import com.hyperosmod.R;
import com.hyperosmod.data.Prefs;
import com.hyperosmod.databinding.ActivityGroupSettingsBinding;
import com.hyperosmod.databinding.RowAppsBinding;
import com.hyperosmod.databinding.RowSwitchBinding;
import com.hyperosmod.databinding.ViewSettingsCardBinding;

import java.util.Set;

/**
 * 二级页面：主界面「系统」里各个功能分组的详细设置。
 *
 * <p>用同一个 Activity 承载五组设置，按 extra 决定往卡片里塞哪些行——避免为每个分组
 * 复制一份几乎相同的 Activity。行本身仍然是 {@code row_switch} / {@code row_apps}，
 * 和一级页面完全同源，样式不会漂移。</p>
 */
public final class GroupSettingsActivity extends AppCompatActivity {

    public static final String EXTRA_GROUP = "group";
    public static final String GROUP_LOCK = "lock";
    public static final String GROUP_UPDATE = "update";
    public static final String GROUP_TELEPHONY = "telephony";
    public static final String GROUP_FCM = "fcm";
    public static final String GROUP_FITNESS = "fitness";
    public static final String GROUP_PRIVILEGE = "privilege";

    private ActivityGroupSettingsBinding binding;
    private LayoutInflater inflater;
    private ViewSettingsCardBinding currentCard;
    private boolean firstRowInCard;
    private boolean dndPromptShown;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityGroupSettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applySystemBars(this);
        inflater = LayoutInflater.from(this);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        String group = getIntent().getStringExtra(EXTRA_GROUP);
        if (GROUP_UPDATE.equals(group)) {
            binding.toolbar.setTitle(R.string.section_updates);
            buildUpdate();
        } else if (GROUP_TELEPHONY.equals(group)) {
            binding.toolbar.setTitle(R.string.section_telephony);
            buildTelephony();
        } else if (GROUP_FCM.equals(group)) {
            binding.toolbar.setTitle(R.string.section_fcm);
            buildFcm();
        } else if (GROUP_FITNESS.equals(group)) {
            binding.toolbar.setTitle(R.string.section_mifitness);
            buildFitness();
        } else if (GROUP_PRIVILEGE.equals(group)) {
            binding.toolbar.setTitle(R.string.section_privilege);
            buildPrivilege();
        } else {
            binding.toolbar.setTitle(R.string.section_lockscreen);
            buildLockScreen();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        UiUtils.applySystemBars(this);
        String group = getIntent().getStringExtra(EXTRA_GROUP);
        if (GROUP_FITNESS.equals(group)) {
            updateFitnessRow();
        } else if (GROUP_LOCK.equals(group)) {
            updateKeyguardNotifyRow();
        } else if (GROUP_PRIVILEGE.equals(group)) {
            updatePrivilegeRows();
        }
    }

    // ==================================================================================
    // 行构造
    // ==================================================================================

    private ViewSettingsCardBinding card() {
        ViewSettingsCardBinding card = ViewSettingsCardBinding.inflate(inflater,
                binding.container, false);
        binding.container.addView(card.getRoot());
        firstRowInCard = true;
        return card;
    }

    private View divider(LinearLayout parent) {
        View view = inflater.inflate(R.layout.view_divider, parent, false);
        parent.addView(view);
        return view;
    }

    private RowSwitchBinding addSwitch(ViewSettingsCardBinding card, String key,
                                       int title, int summary, boolean defaultValue) {
        LinearLayout parent = card.cardContent;
        if (!firstRowInCard) {
            divider(parent);
        }
        firstRowInCard = false;
        View view = inflater.inflate(R.layout.row_switch, parent, false);
        parent.addView(view);
        RowSwitchBinding row = RowSwitchBinding.bind(view);
        row.title.setText(title);
        row.summary.setText(summary);
        row.switchView.setChecked(Prefs.getBoolean(key, defaultValue));
        row.switchView.setOnCheckedChangeListener((button, checked) ->
                Prefs.setBoolean(key, checked));
        return row;
    }

    private RowAppsBinding addEntry(ViewSettingsCardBinding card, int title, String summary,
                                    View.OnClickListener listener) {
        LinearLayout parent = card.cardContent;
        if (!firstRowInCard) {
            divider(parent);
        }
        firstRowInCard = false;
        View view = inflater.inflate(R.layout.row_apps, parent, false);
        parent.addView(view);
        RowAppsBinding row = RowAppsBinding.bind(view);
        row.title.setText(title);
        row.summary.setText(summary);
        row.getRoot().setOnClickListener(listener);
        return row;
    }

    // ==================================================================================
    // 各分组
    // ==================================================================================

    private void buildLockScreen() {
        ViewSettingsCardBinding card = card();
        RowSwitchBinding gesture = addSwitch(card, Keys.GESTURE_LINE_LOCK,
                R.string.gesture_line_lock_title, R.string.gesture_line_lock_summary, false);
        // 手势提示线的触摸判定在桌面进程，桌面没进作用域时这个开关等于没开。
        gesture.switchView.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setBoolean(Keys.GESTURE_LINE_LOCK, checked);
            if (checked && !App.isInScope("com.miui.home")) {
                Toast.makeText(this, R.string.gesture_line_lock_scope_missing,
                        Toast.LENGTH_LONG).show();
            }
        });
        RowSwitchBinding keyguardNotify = addSwitch(card, Keys.KEYGUARD_NOTIFY_TARGETS_ENABLED,
                R.string.keyguard_notify_enabled_title, R.string.keyguard_notify_enabled_summary,
                false);
        keyguardNotify.switchView.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setBoolean(Keys.KEYGUARD_NOTIFY_TARGETS_ENABLED, checked);
            if (checked && !App.isInScope("com.android.systemui")) {
                Toast.makeText(this, R.string.keyguard_notify_scope_missing,
                        Toast.LENGTH_LONG).show();
            }
        });
        keyguardNotifyRow = addEntry(card, R.string.keyguard_notify_targets_title,
                summaryOfKeyguardNotifyTargets(), v -> {
                    Intent intent = new Intent(this, BlockedAppsActivity.class);
                    intent.putExtra(BlockedAppsActivity.EXTRA_MODE,
                            BlockedAppsActivity.MODE_KEYGUARD_NOTIFY_TARGETS);
                    startActivity(intent);
                });
        addSwitch(card, Keys.KEEP_NOTIFICATION,
                R.string.keep_notification_title, R.string.keep_notification_summary, false);
    }

    private RowAppsBinding keyguardNotifyRow;

    private void updateKeyguardNotifyRow() {
        if (keyguardNotifyRow != null) {
            keyguardNotifyRow.summary.setText(summaryOfKeyguardNotifyTargets());
        }
    }

    private String summaryOfKeyguardNotifyTargets() {
        Set<String> targets = Prefs.getStringSet(Keys.KEYGUARD_NOTIFY_TARGETS);
        if (targets.isEmpty()) {
            return getString(R.string.keyguard_notify_targets_summary_zero);
        }
        return getString(R.string.keyguard_notify_targets_summary, targets.size());
    }

    private void buildUpdate() {
        ViewSettingsCardBinding card = card();
        addSwitch(card, Keys.BLOCK_UPDATES_ENABLED,
                R.string.block_updates_title, R.string.block_updates_summary, false);
        addEntry(card, R.string.choose_apps_title, summaryOfBlockedApps(),
                v -> startActivity(new Intent(this, BlockedAppsActivity.class)));
    }

    private void buildTelephony() {
        ViewSettingsCardBinding card = card();
        addSwitch(card, Keys.TELEPHONY_ENABLED,
                R.string.telephony_enabled_title, R.string.telephony_enabled_summary, false);
        addEntry(card, R.string.telephony_targets_title, summaryOfTelephonyTargets(), v -> {
            Intent intent = new Intent(this, BlockedAppsActivity.class);
            intent.putExtra(BlockedAppsActivity.EXTRA_MODE,
                    BlockedAppsActivity.MODE_TELEPHONY_TARGETS);
            startActivity(intent);
        });
        addEntry(card, R.string.telephony_edit_title, getString(R.string.telephony_edit_summary),
                v -> startActivity(new Intent(this, TelephonySettingsActivity.class)));
    }

    private void buildFcm() {
        ViewSettingsCardBinding card = card();
        addSwitch(card, Keys.FCM_FIX_ENABLED,
                R.string.fcm_fix_title, R.string.fcm_fix_summary, false);
        addEntry(card, R.string.fcm_targets_title, summaryOfFcmTargets(), v -> {
            Intent intent = new Intent(this, BlockedAppsActivity.class);
            intent.putExtra(BlockedAppsActivity.EXTRA_MODE, BlockedAppsActivity.MODE_FCM_TARGETS);
            startActivity(intent);
        });
        addSwitch(card, Keys.FCM_KEEP_NOTIFICATION,
                R.string.fcm_keep_title, R.string.fcm_keep_summary, true);
    }

    private void buildFitness() {
        ViewSettingsCardBinding card = card();
        RowSwitchBinding restore = addSwitch(card, Keys.RESTORE_DND_SYNC,
                R.string.restore_dnd_title, R.string.restore_dnd_summary, false);
        restore.switchView.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setBoolean(Keys.RESTORE_DND_SYNC, checked);
            if (checked) {
                maybePromptDndAccess();
            }
        });
        fitnessRow = addEntry(card, R.string.dnd_permission_title, "", v -> {
        });
        fitnessRow.getRoot().setOnClickListener(v ->
                PermissionHelper.openDndAccessSettings(this));
        updateFitnessRow();
    }

    private RowAppsBinding fitnessRow;

    private void updateFitnessRow() {
        if (fitnessRow == null) {
            return;
        }
        boolean installed = PermissionHelper.isMiFitnessInstalled(this);
        boolean granted = installed && PermissionHelper.hasMiFitnessDndAccess(this);
        fitnessRow.getRoot().setEnabled(installed);
        fitnessRow.getRoot().setAlpha(installed ? 1f : 0.45f);
        if (!installed) {
            fitnessRow.summary.setText(R.string.dnd_permission_not_installed);
        } else if (granted) {
            fitnessRow.summary.setText(R.string.dnd_permission_granted);
        } else {
            fitnessRow.summary.setText(R.string.dnd_permission_missing);
        }
    }

    // ==================================================================================

    private RowAppsBinding privilegeTargetsRow;
    private RowAppsBinding privilegeHiddenAppsRow;
    private RowAppsBinding privilegePrefixRow;

    private void buildPrivilege() {
        ViewSettingsCardBinding card = card();
        RowSwitchBinding enabled = addSwitch(card, Keys.PRIVILEGE_ENABLED,
                R.string.privilege_enabled_title, R.string.privilege_enabled_summary, false);
        enabled.switchView.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setBoolean(Keys.PRIVILEGE_ENABLED, checked);
            if (checked && !App.isInScope("system")) {
                Toast.makeText(this, R.string.privilege_scope_missing, Toast.LENGTH_LONG).show();
            }
        });
        privilegeTargetsRow = addEntry(card, R.string.privilege_targets_title,
                summaryOfPrivilegeTargets(), v -> {
                    Intent intent = new Intent(this, BlockedAppsActivity.class);
                    intent.putExtra(BlockedAppsActivity.EXTRA_MODE,
                            BlockedAppsActivity.MODE_PRIVILEGE_TARGETS);
                    startActivity(intent);
                });
        privilegeHiddenAppsRow = addEntry(card, R.string.privilege_hidden_apps_title,
                summaryOfPrivilegeHiddenApps(), v -> {
                    Intent intent = new Intent(this, BlockedAppsActivity.class);
                    intent.putExtra(BlockedAppsActivity.EXTRA_MODE,
                            BlockedAppsActivity.MODE_PRIVILEGE_HIDDEN_APPS);
                    startActivity(intent);
                });
        addSwitch(card, Keys.PRIVILEGE_IFACE_RENAME,
                R.string.privilege_iface_rename_title,
                R.string.privilege_iface_rename_summary, true);
        privilegePrefixRow = addEntry(card, R.string.privilege_iface_prefix_title,
                prefixSummary(), v -> showPrefixDialog());

        TextView hint = new TextView(this);
        int padding = (int) (getResources().getDisplayMetrics().density * 16);
        hint.setPadding(padding, padding / 2, padding, padding / 2);
        hint.setText(R.string.privilege_hint);
        hint.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        TypedValue secondary = new TypedValue();
        if (getTheme().resolveAttribute(
                com.google.android.material.R.attr.colorOnSurfaceVariant, secondary, true)) {
            hint.setTextColor(secondary.data);
        }
        binding.container.addView(hint);
    }

    private void updatePrivilegeRows() {
        if (privilegeTargetsRow != null) {
            privilegeTargetsRow.summary.setText(summaryOfPrivilegeTargets());
        }
        if (privilegeHiddenAppsRow != null) {
            privilegeHiddenAppsRow.summary.setText(summaryOfPrivilegeHiddenApps());
        }
        if (privilegePrefixRow != null) {
            privilegePrefixRow.summary.setText(prefixSummary());
        }
    }

    private String summaryOfPrivilegeTargets() {
        Set<String> targets = Prefs.getStringSet(Keys.PRIVILEGE_TARGETS);
        return targets.isEmpty() ? getString(R.string.privilege_targets_summary_zero)
                : getString(R.string.privilege_targets_summary, targets.size());
    }

    private String summaryOfPrivilegeHiddenApps() {
        Set<String> hidden = Prefs.getStringSet(Keys.PRIVILEGE_HIDDEN_APPS);
        return hidden.isEmpty() ? getString(R.string.privilege_hidden_apps_summary_zero)
                : getString(R.string.privilege_hidden_apps_summary, hidden.size());
    }

    private String prefixSummary() {
        return getString(R.string.privilege_iface_prefix_value,
                Prefs.getString(Keys.PRIVILEGE_IFACE_PREFIX, "wlan"));
    }

    /** 前缀只允许字母、数字、下划线；非法字符直接过滤，空则回到默认值。 */
    private void showPrefixDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(Prefs.getString(Keys.PRIVILEGE_IFACE_PREFIX, "wlan"));
        input.setSelection(input.getText().length());
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.privilege_iface_prefix_dialog)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String raw = input.getText() == null ? "" : input.getText().toString();
                    String cleaned = raw.replaceAll("[^A-Za-z0-9_]", "");
                    if (cleaned.isEmpty()) {
                        cleaned = "wlan";
                    }
                    Prefs.setString(Keys.PRIVILEGE_IFACE_PREFIX, cleaned);
                    updatePrivilegeRows();
                })
                .show();
    }

    // ==================================================================================

    private String summaryOfBlockedApps() {
        Set<String> blocked = Prefs.getStringSet(Keys.BLOCKED_PACKAGES);
        return blocked.isEmpty() ? getString(R.string.choose_apps_summary_zero)
                : getString(R.string.choose_apps_summary, blocked.size());
    }

    private String summaryOfTelephonyTargets() {
        Set<String> targets = Prefs.getStringSet(Keys.TELEPHONY_TARGETS);
        return targets.isEmpty() ? getString(R.string.telephony_targets_summary_zero)
                : getString(R.string.telephony_targets_summary, targets.size());
    }

    private String summaryOfFcmTargets() {
        Set<String> targets = Prefs.getStringSet(Keys.FCM_TARGETS);
        return targets.isEmpty() ? getString(R.string.fcm_targets_summary_zero)
                : getString(R.string.fcm_targets_summary, targets.size());
    }

    private void maybePromptDndAccess() {
        if (dndPromptShown
                || !PermissionHelper.isMiFitnessInstalled(this)
                || PermissionHelper.hasMiFitnessDndAccess(this)) {
            return;
        }
        dndPromptShown = true;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dnd_permission_dialog_title)
                .setMessage(R.string.dnd_permission_dialog_message)
                .setNegativeButton(R.string.later, null)
                .setPositiveButton(R.string.grant_permission, (dialog, which) ->
                        PermissionHelper.openDndAccessSettings(this))
                .show();
    }
}
