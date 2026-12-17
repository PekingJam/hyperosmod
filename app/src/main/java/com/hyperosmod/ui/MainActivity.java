package com.hyperosmod.ui;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.hyperosmod.App;
import com.hyperosmod.BuildConfig;
import com.hyperosmod.Keys;
import com.hyperosmod.R;
import com.hyperosmod.RootShell;
import com.hyperosmod.data.Prefs;
import com.hyperosmod.databinding.ActivityMainBinding;
import com.hyperosmod.databinding.RowStatusBinding;
import com.hyperosmod.databinding.RowSwitchBinding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends AppCompatActivity {
    private ActivityMainBinding binding;
    private final Runnable serviceListener = () -> runOnUiThread(() -> {
        if (!isFinishing() && !isDestroyed()) {
            refreshAll();
        }
    });
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean appListPromptShown;
    private boolean dndPromptShown;

    /** Root 授权状态：起 su 有成本，查一次缓存一分钟。 */
    private static final long ROOT_CACHE_MS = 60_000L;
    private final java.util.concurrent.atomic.AtomicBoolean rootChecking =
            new java.util.concurrent.atomic.AtomicBoolean();
    private volatile boolean rootKnown;
    private volatile boolean rootGranted;
    private volatile long rootCheckedAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applySystemBars(this);
        setSupportActionBar(binding.toolbar);

        bindThemeRows();
        bindGroupRows();

        installSwipeNavigation();

        binding.bottomNav.setOnItemSelectedListener(item -> {
            showPage(item.getItemId());
            return true;
        });

        binding.footer.setText(getString(R.string.footer, BuildConfig.VERSION_NAME));
        binding.footerStatusbar.setText(getString(R.string.footer, BuildConfig.VERSION_NAME));
        binding.btnRestartSystemui.setOnClickListener(v -> restartSystemUi());
        binding.btnRestartSystem.setOnClickListener(v -> confirmReboot());
        binding.btnOpenLsposed.setOnClickListener(v -> LsposedLauncher.open(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        Prefs.addServiceListener(serviceListener);
        refreshAll();
    }

    @Override
    protected void onStop() {
        Prefs.removeServiceListener(serviceListener);
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        UiUtils.applySystemBars(this);
        refreshAll();
        checkPermissions();
    }

    /** 重启系统不可撤销，先确认一次。 */
    private void confirmReboot() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reboot_confirm_title)
                .setMessage(R.string.reboot_confirm_message)
                .setNegativeButton(R.string.later, null)
                .setPositiveButton(R.string.reboot_confirm_ok, (dialog, which) -> rebootSystem())
                .show();
    }

    private void rebootSystem() {
        binding.btnRestartSystem.setEnabled(false);
        executor.execute(() -> {
            final boolean ok = runRoot("reboot");
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                binding.btnRestartSystem.setEnabled(true);
                Toast.makeText(this, ok ? R.string.reboot_sent : R.string.reboot_failed,
                        Toast.LENGTH_LONG).show();
            });
        });
    }

    /** 以 root 执行一条命令，返回退出码是否为 0。 */
    private static boolean runRoot(String command) {
        return RootShell.exec(command, 15).ok();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    /** 底部导航：状态栏 / 系统 共用同一个滚动区，只切换内容容器。 */
    private void showPage(int itemId) {
        binding.pageStatusbar.setVisibility(
                itemId == R.id.tab_statusbar ? View.VISIBLE : View.GONE);
        binding.pageSystem.setVisibility(itemId == R.id.tab_system ? View.VISIBLE : View.GONE);
        binding.scrollContent.scrollTo(0, 0);
    }

    // ───────────────────────── 左右滑动切 tab ─────────────────────────

    /** 一级 tab 的顺序，横滑时按这个数组前后走。 */
    private static final int[] TAB_ORDER = {R.id.tab_system, R.id.tab_statusbar};
    private static final float SWIPE_MIN_VELOCITY = 900f;      // px/s，太慢当成拖拽
    private GestureDetector swipeDetector;

    /**
     * 在 Activity 的 dispatch 层识别横滑，不拦截事件（照常下发给子 View），
     * 所以列表照样能上下滚。
     */
    private void installSwipeNavigation() {
        final float density = getResources().getDisplayMetrics().density;
        final int minDistance = (int) (density * 72);       // 72dp
        swipeDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent down, MotionEvent up, float velocityX, float velocityY) {
                if (down == null || up == null) {
                    return false;
                }
                float dx = up.getX() - down.getX();
                float dy = up.getY() - down.getY();
                if (Math.abs(dx) < minDistance) {
                    return false;
                }
                // 竖直分量大于横向的三分之二，说明是在滚页面，不是切 tab
                if (Math.abs(dx) < Math.abs(dy) * 1.5f) {
                    return false;
                }
                if (Math.abs(velocityX) < SWIPE_MIN_VELOCITY) {
                    return false;
                }
                if (dx < 0) {
                    goNextPage();
                } else {
                    goPreviousPage();
                }
                return true;
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (swipeDetector != null) {
            swipeDetector.onTouchEvent(event);
        }
        return super.dispatchTouchEvent(event);
    }

    private int currentTabIndex() {
        int id = binding.bottomNav.getSelectedItemId();
        for (int i = 0; i < TAB_ORDER.length; i++) {
            if (TAB_ORDER[i] == id) {
                return i;
            }
        }
        return 0;
    }

    /** 往左滑：下一个。 */
    private void goNextPage() {
        int next = currentTabIndex() + 1;
        if (next < TAB_ORDER.length) {
            binding.bottomNav.setSelectedItemId(TAB_ORDER[next]);
            slideIn(1);
        }
    }

    /** 往右滑：上一个。 */
    private void goPreviousPage() {
        int previous = currentTabIndex() - 1;
        if (previous >= 0) {
            binding.bottomNav.setSelectedItemId(TAB_ORDER[previous]);
            slideIn(-1);
        }
    }

    /** 轻微的横向滑入动画：direction 1 = 从右边进来，-1 = 从左边进来。 */
    private void slideIn(int direction) {
        View page = binding.scrollContent;
        float offset = getResources().getDisplayMetrics().density * 36 * direction;
        page.animate().cancel();
        page.setTranslationX(offset);
        page.setAlpha(0.35f);
        page.animate().translationX(0f).alpha(1f).setDuration(170).start();
    }

    /** 「系统」一级页只放入口，具体开关都在分组页里。 */
    private void bindGroupRows() {
        bindGroup(binding.rowGroupLock, R.string.section_lockscreen,
                R.string.group_lock_summary, GroupSettingsActivity.GROUP_LOCK);
        bindGroup(binding.rowGroupFitness, R.string.section_mifitness,
                R.string.group_fitness_summary, GroupSettingsActivity.GROUP_FITNESS);
        bindGroup(binding.rowGroupUpdate, R.string.section_updates,
                R.string.group_update_summary, GroupSettingsActivity.GROUP_UPDATE);
        bindGroup(binding.rowGroupTelephony, R.string.section_telephony,
                R.string.group_telephony_summary, GroupSettingsActivity.GROUP_TELEPHONY);
        bindGroup(binding.rowGroupFcm, R.string.section_fcm,
                R.string.group_fcm_summary, GroupSettingsActivity.GROUP_FCM);
        bindGroup(binding.rowGroupPrivilege, R.string.section_privilege,
                R.string.group_privilege_summary, GroupSettingsActivity.GROUP_PRIVILEGE);
    }

    private void bindGroup(com.hyperosmod.databinding.RowAppsBinding row, int title,
                           int summary, String group) {
        row.title.setText(title);
        row.summary.setText(summary);
        row.getRoot().setOnClickListener(v -> {
            Intent intent = new Intent(this, GroupSettingsActivity.class);
            intent.putExtra(GroupSettingsActivity.EXTRA_GROUP, group);
            startActivity(intent);
        });
    }

    private void bindThemeRows() {
        bindSwitch(binding.rowAllowThirdTheme, Keys.ALLOW_THIRD_THEME,
                R.string.allow_third_theme_title, R.string.allow_third_theme_summary);
        binding.rowAllowThirdTheme.switchView.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setBoolean(Keys.ALLOW_THIRD_THEME, checked);
            updateThirdThemeHint();
            if (checked && !App.isInScope("com.android.thememanager")) {
                Toast.makeText(this, R.string.allow_third_theme_scope_missing,
                        Toast.LENGTH_LONG).show();
            }
        });

        bindSwitch(binding.rowCustomTheme, Keys.CUSTOM_THEME_ENABLED,
                R.string.custom_theme_title, R.string.custom_theme_summary);
        binding.rowCustomTheme.switchView.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setBoolean(Keys.CUSTOM_THEME_ENABLED, checked);
            updateThemeRow();
        });

        binding.rowThemeColor.title.setText(R.string.theme_color_title);
        binding.rowThemeColor.getRoot().setOnClickListener(v -> {
            if (!Prefs.getBoolean(Keys.CUSTOM_THEME_ENABLED, false)) {
                return;
            }
            int current = Prefs.getInt(Keys.CUSTOM_THEME_COLOR, Keys.DEFAULT_THEME_COLOR);
            ColorPickerDialog.show(this, current, color -> {
                Prefs.setInt(Keys.CUSTOM_THEME_COLOR, color);
                updateThemeRow();
            });
        });
    }

    private void checkPermissions() {
        if (!PermissionHelper.hasAppListAccess(this)) {
            if (!appListPromptShown) {
                appListPromptShown = true;
                showAppListPermissionDialog();
            }
            return;
        }
        appListPromptShown = false;

        if (Prefs.getBoolean(Keys.RESTORE_DND_SYNC, false)) {
            maybePromptDndAccess();
        }
    }

    private void showAppListPermissionDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.app_list_permission_title)
                .setMessage(R.string.app_list_permission_message)
                .setNegativeButton(R.string.later, null)
                .setPositiveButton(R.string.grant_permission, (dialog, which) ->
                        PermissionHelper.openAppListSettings(this))
                .show();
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

    private void bindSwitch(RowSwitchBinding row, String key, int title, int summary) {
        bindSwitch(row, key, title, summary, false);
    }

    private void bindSwitch(RowSwitchBinding row, String key, int title, int summary,
                            boolean defaultValue) {
        row.title.setText(title);
        row.summary.setText(summary);
        row.switchView.setChecked(Prefs.getBoolean(key, defaultValue));
        row.switchView.setOnCheckedChangeListener((button, checked) ->
                Prefs.setBoolean(key, checked));
    }

    private void refreshAll() {
        binding.rowAllowThirdTheme.switchView.setChecked(
                Prefs.getBoolean(Keys.ALLOW_THIRD_THEME, false));
        binding.rowCustomTheme.switchView.setChecked(
                Prefs.getBoolean(Keys.CUSTOM_THEME_ENABLED, false));

        updateThirdThemeHint();
        updateThemeRow();
        updatePasskeyStatus();
        pruneUninstalledTargets();
        refreshStatus();
    }

    /**
     * Passkey 修复是常驻 Hook：没有开关，作用域齐全即随进程加载。
     * 这里只报告 LSPosed 的连接状态与作用域是否齐全，不另外跑探测。
     */
    private void updatePasskeyStatus() {
        RowStatusBinding row = binding.rowPasskeyStatus;
        row.title.setText(R.string.passkey_status_title);
        if (!App.isActivated()) {
            applyPasskeyStatus(row, R.string.passkey_status_inactive,
                    getString(R.string.passkey_status_inactive_summary), R.color.accent_red);
            return;
        }
        List<String> scope = App.currentScope();
        List<String> missing = new ArrayList<>();
        addMissingScope(scope, missing, "system", "系统框架");
        addMissingScope(scope, missing, "com.android.settings", "设置");
        addMissingScope(scope, missing, "com.miui.securitycenter", "安全中心");
        addMissingScope(scope, missing, "com.xiaomi.scanner", "扫一扫");
        if (missing.isEmpty()) {
            applyPasskeyStatus(row, R.string.passkey_status_running,
                    getString(R.string.passkey_status_summary), R.color.accent_green);
        } else {
            applyPasskeyStatus(row, R.string.passkey_status_missing,
                    getString(R.string.passkey_status_missing_scope,
                            TextUtils.join("、", missing)),
                    R.color.accent_amber);
        }
    }

    private static void addMissingScope(List<String> scope, List<String> missing,
                                        String packageName, String label) {
        if (!scope.contains(packageName)) {
            missing.add(label);
        }
    }

    private void applyPasskeyStatus(RowStatusBinding row, int state, String summary,
                                    int colorRes) {
        int color = ContextCompat.getColor(this, colorRes);
        row.statusText.setText(state);
        row.statusText.setTextColor(color);
        row.statusDot.setBackgroundTintList(ColorStateList.valueOf(color));
        row.summary.setText(summary);
    }

    private void updateThirdThemeHint() {
        boolean enabled = Prefs.getBoolean(Keys.ALLOW_THIRD_THEME, false);
        binding.thirdThemeHint.setVisibility(enabled ? View.VISIBLE : View.GONE);
    }

    private void updateThemeRow() {
        boolean enabled = Prefs.getBoolean(Keys.CUSTOM_THEME_ENABLED, false);
        int color = Prefs.getInt(Keys.CUSTOM_THEME_COLOR, Keys.DEFAULT_THEME_COLOR);

        binding.themeHint.setVisibility(enabled ? View.VISIBLE : View.GONE);
        binding.rowThemeColor.getRoot().setEnabled(enabled);
        binding.rowThemeColor.getRoot().setAlpha(enabled ? 1f : 0.45f);
        binding.rowThemeColor.colorDot.setBackgroundTintList(ColorStateList.valueOf(color));
        binding.rowThemeColor.summary.setText(
                String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF));
    }

    /**
     * 三个「按包名勾选」的名单（阻止更新、伪装目标、FCM 目标）都要清理已卸载应用的残留
     * 包名：不然主界面一直显示「已选 N 个」，进列表却只能看到 N-1 个勾，用户既取消不了
     * 也解释不了。
     */
    private void pruneUninstalledTargets() {
        pruneOne(Keys.BLOCKED_PACKAGES);
        pruneOne(Keys.TELEPHONY_TARGETS);
        pruneOne(Keys.FCM_TARGETS);
        pruneOne(Keys.PRIVILEGE_TARGETS);
        pruneOne(Keys.PRIVILEGE_HIDDEN_APPS);
    }

    private void pruneOne(String key) {
        Set<String> current = Prefs.getStringSet(key);
        Set<String> pruned = PackagePruner.prune(getPackageManager(), current);
        // prune() 在没有任何条目被移除时会原样返回入参，用引用相等判断就不必多写一次盘。
        if (pruned != current) {
            Prefs.setStringSet(key, pruned);
        }
    }

    private void refreshStatus() {
        boolean active = App.isActivated();
        binding.statusState.setTextColor(ContextCompat.getColor(this,
                active ? R.color.accent_green : R.color.accent_red));
        binding.statusState.setText(active
                ? R.string.state_connected : R.string.state_disconnected);
        binding.statusDot.setBackgroundTintList(ColorStateList.valueOf(
                ContextCompat.getColor(this, active ? R.color.accent_green : R.color.accent_red)));

        // Root 授权要起 su 进程，不能每次都同步查：缓存一分钟，结果回来再刷一次。
        if (!rootKnown || SystemClock.uptimeMillis() - rootCheckedAt > ROOT_CACHE_MS) {
            checkRootAsync();
        }
        applyRootState(rootKnown ? Boolean.valueOf(rootGranted) : null);
    }

    private void checkRootAsync() {
        if (!rootChecking.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            final boolean granted = RootShell.hasRoot();
            runOnUiThread(() -> {
                rootChecking.set(false);
                rootGranted = granted;
                rootKnown = true;
                rootCheckedAt = SystemClock.uptimeMillis();
                if (!isFinishing() && !isDestroyed()) {
                    applyRootState(granted);
                }
            });
        });
    }

    private void applyRootState(Boolean granted) {
        int state;
        int color;
        if (granted == null) {
            state = R.string.state_checking;
            color = R.color.accent_amber;
        } else if (granted) {
            state = R.string.state_root_granted;
            color = R.color.accent_green;
        } else {
            state = R.string.state_root_denied;
            color = R.color.accent_red;
        }
        binding.rootState.setText(state);
        binding.rootState.setTextColor(ContextCompat.getColor(this, color));
        binding.rootDot.setBackgroundTintList(ColorStateList.valueOf(
                ContextCompat.getColor(this, color)));
    }

    private void restartSystemUi() {
        binding.btnRestartSystemui.setEnabled(false);
        executor.execute(() -> {
            boolean ok = runRoot("killall com.android.systemui") || runRoot("pkill -f com.android.systemui");
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                binding.btnRestartSystemui.setEnabled(true);
                Toast.makeText(this,
                        ok ? R.string.restart_success : R.string.restart_failed,
                        Toast.LENGTH_LONG).show();
            });
        });
    }
}
