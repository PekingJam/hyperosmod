package com.hyperosmod.xposed;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.hyperosmod.Keys;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;

/**
 * 允许安装 / 应用第三方主题（没有小米官方授权的 .mtz）。
 *
 * <p>和 HyperCeiler 一样按进程分两层放行，但实现不写死混淆后的方法名与资源 ID：</p>
 * <ul>
 *   <li><b>system_server</b>：只在 {@code miui.drm.ThemeReceiver#validateTheme} 执行期间，
 *       让 {@code miui.drm.DrmManager#isLegal} 返回 {@code DRM_SUCCESS}。这样开机后的定期
 *       DRM 校验不会把第三方主题判为非法并恢复默认主题，其它内容的版权校验不受影响。</li>
 *   <li><b>com.android.thememanager</b>：该进程里的 DRM 只服务于主题素材，开启开关后所有
 *       {@code DrmManager#isLegal} 重载直接返回成功。主题详情的权限检查（DrmService）、
 *       应用前的安全校验（ApplyValidateThemeTask / ThemeApplyUtils）最终都走这里，一处覆盖
 *       全部路径。</li>
 * </ul>
 *
 * <p>另外，新版主题商店可能在本地主题页隐藏「导入本地主题」入口。这里 hook
 * {@code Fragment#onResume}，只对 {@code LocalThemeFragment} 做一次检查：原生按钮存在就
 * 不干预；不存在时用资源名 {@code me_theme_import_btn_layout} / {@code import_btn}
 * 还原底部导入栏，并复用 Fragment 自己的点击回调，文件选择与导入流程仍走官方实现。</p>
 *
 * <p>所有 hook 常驻安装，运行时读 {@link Keys#ALLOW_THIRD_THEME} 开关，改开关不用重启进程。</p>
 */
final class ThirdPartyThemeHooks {
    private static final String THEME_MANAGER = "com.android.thememanager";
    private static final String DRM_MANAGER = "miui.drm.DrmManager";
    private static final String DRM_RESULT = "miui.drm.DrmManager$DrmResult";
    private static final String THEME_RECEIVER = "miui.drm.ThemeReceiver";
    private static final String LOCAL_THEME_FRAGMENT =
            "com.android.thememanager.mine.local.view.fragment.LocalThemeFragment";
    private static final String IMPORT_LAYOUT = "me_theme_import_btn_layout";
    private static final String IMPORT_BUTTON = "import_btn";

    private static final String TAG_FOOTER = "hyperosmod_theme_import_footer";
    private static final String TAG_BUTTON = "hyperosmod_theme_import_button";

    /** 正在执行 validateTheme 的线程：只有这些线程上的 isLegal 被放行。 */
    private static final ThreadLocal<Boolean> IN_THEME_VALIDATION = new ThreadLocal<>();

    private static volatile boolean missingImportIdLogged;

    private final XposedInterface xposed;
    private final ClassLoader classLoader;

    ThirdPartyThemeHooks(XposedInterface xposed, ClassLoader classLoader) {
        this.xposed = xposed;
        this.classLoader = classLoader;
    }

    private static boolean enabled() {
        return HookPrefs.getBoolean(Keys.ALLOW_THIRD_THEME, false);
    }

    // ─────────────────────────── system_server ───────────────────────────

    /** 系统进程：只在 ThemeReceiver 校验主题的线程内放行 DRM，避免影响其它版权校验。 */
    void installSystemServer() {
        Class<?> drm = findClass(DRM_MANAGER);
        if (drm == null) {
            Logs.w("third-theme: system_server 找不到 " + DRM_MANAGER, null);
            return;
        }
        int legal = hookIsLegal(drm, true);
        int validate = hookValidateTheme();
        Logs.i("third-theme: system_server isLegal 重载=" + legal
                + "，validateTheme 重载=" + validate);
    }

    private int hookValidateTheme() {
        Class<?> receiver = findClass(THEME_RECEIVER);
        if (receiver == null) {
            Logs.w("third-theme: 找不到 " + THEME_RECEIVER, null);
            return 0;
        }
        int count = 0;
        for (Method method : receiver.getDeclaredMethods()) {
            if (!"validateTheme".equals(method.getName())) {
                continue;
            }
            try {
                method.setAccessible(true);
                xposed.hook(method).intercept(chain -> {
                    if (!enabled()) {
                        return chain.proceed();
                    }
                    IN_THEME_VALIDATION.set(Boolean.TRUE);
                    try {
                        return chain.proceed();
                    } finally {
                        IN_THEME_VALIDATION.remove();
                    }
                });
                count++;
            } catch (Throwable t) {
                Logs.w("third-theme: 挂钩 ThemeReceiver#validateTheme 失败", t);
            }
        }
        return count;
    }

    // ─────────────────────── com.android.thememanager ───────────────────────

    /** 主题商店进程：放行全部主题 DRM 校验，并在需要时恢复本地导入入口。 */
    void installThemeManager() {
        Class<?> drm = findClass(DRM_MANAGER);
        if (drm == null) {
            Logs.w("third-theme: 主题商店找不到 " + DRM_MANAGER + "，无法放行 DRM", null);
        } else {
            int legal = hookIsLegal(drm, false);
            Logs.i("third-theme: 主题商店 isLegal 重载=" + legal
                    + (legal == 0 ? "（没有可挂钩的方法）" : ""));
        }
        installImportEntryRestorer();
    }

    /**
     * 挂钩 DrmManager 里所有 isLegal 重载。
     *
     * @param validationOnly true = 只在 validateTheme 线程内放行（system_server）；
     *                       false = 开关打开时一律返回成功（主题商店）。
     */
    private int hookIsLegal(Class<?> drm, boolean validationOnly) {
        Object success = successValue(drm);
        if (success == null) {
            Logs.w("third-theme: 读取 DRM_SUCCESS 失败", null);
            return 0;
        }
        int count = 0;
        for (Method method : drm.getDeclaredMethods()) {
            if (!"isLegal".equals(method.getName()) || method.getReturnType() == void.class) {
                continue;
            }
            final Object result = coerce(success, method.getReturnType());
            if (result == null) {
                continue;
            }
            try {
                method.setAccessible(true);
                xposed.hook(method).intercept(chain -> {
                    if (!enabled()) {
                        return chain.proceed();
                    }
                    if (validationOnly && !Boolean.TRUE.equals(IN_THEME_VALIDATION.get())) {
                        return chain.proceed();
                    }
                    return result;
                });
                count++;
            } catch (Throwable t) {
                Logs.w("third-theme: 挂钩 DrmManager#" + method.getName()
                        + "(" + method.getParameterCount() + ") 失败", t);
            }
        }
        return count;
    }

    /** {@code DrmManager.DrmResult.DRM_SUCCESS}。 */
    private Object successValue(Class<?> drm) {
        Class<?> resultType = findClass(DRM_RESULT);
        for (Class<?> owner : new Class<?>[]{resultType, drm}) {
            if (owner == null) {
                continue;
            }
            Field field = Reflect.findField(owner, "DRM_SUCCESS");
            if (field == null) {
                continue;
            }
            try {
                return field.get(null);
            } catch (Throwable ignored) {
                // 换个持有类再试
            }
        }
        return null;
    }

    static Object coerce(Object success, Class<?> returnType) {
        if (returnType == boolean.class || returnType == Boolean.class) {
            return Boolean.TRUE;
        }
        if (success == null) {
            return null;
        }
        if (returnType.isInstance(success)) {
            return success;
        }
        if (returnType.isPrimitive() || returnType == Integer.class || returnType == Long.class) {
            if (success instanceof Number number) {
                if (returnType == int.class || returnType == Integer.class) {
                    return number.intValue();
                }
                if (returnType == long.class || returnType == Long.class) {
                    return number.longValue();
                }
            }
            return null;
        }
        return null;
    }

    private Class<?> findClass(String name) {
        Class<?> type = Reflect.findClass(classLoader, name);
        if (type == null) {
            type = Reflect.findClass(ClassLoader.getSystemClassLoader(), name);
        }
        return type;
    }

    // ─────────────────────── 本地主题导入入口恢复 ───────────────────────

    private void installImportEntryRestorer() {
        Class<?> fragment = findClass("androidx.fragment.app.Fragment");
        Method onResume = Reflect.findMethod(fragment, "onResume");
        if (onResume == null) {
            Logs.w("third-theme: 找不到 Fragment#onResume，跳过导入入口恢复", null);
            return;
        }
        try {
            xposed.hook(onResume).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object self = chain.getThisObject();
                    if (isLocalThemeFragment(self) && enabled()) {
                        scheduleImportEntryRestore(self);
                    }
                } catch (Throwable t) {
                    Logs.w("third-theme: 安排导入入口恢复失败", t);
                }
                return result;
            });
            Logs.i("third-theme: 已挂钩 Fragment#onResume（仅处理 LocalThemeFragment）");
        } catch (Throwable t) {
            Logs.w("third-theme: 挂钩 Fragment#onResume 失败", t);
        }
    }

    private static boolean isLocalThemeFragment(Object self) {
        if (self == null) {
            return false;
        }
        for (Class<?> c = self.getClass(); c != null; c = c.getSuperclass()) {
            if (LOCAL_THEME_FRAGMENT.equals(c.getName())) {
                return true;
            }
        }
        return false;
    }

    private void scheduleImportEntryRestore(Object fragment) {
        View root = fragmentView(fragment);
        if (root == null) {
            return;
        }
        // 原生导入栏是异步挂到列表上的；稍微等一下再判断，并在稍后再复查一次，
        // 原生入口出现时把我们的临时栏撤掉。
        root.postDelayed(() -> restoreImportEntryIfNeeded(fragment, root), 700L);
        root.postDelayed(() -> restoreImportEntryIfNeeded(fragment, root), 1800L);
    }

    private static View fragmentView(Object fragment) {
        Object value;
        try {
            Method method = fragment.getClass().getMethod("getView");
            value = method.invoke(fragment);
        } catch (Throwable t) {
            return null;
        }
        return value instanceof View view ? view : null;
    }

    private static Context fragmentContext(Object fragment) {
        Object value;
        try {
            Method method = fragment.getClass().getMethod("getActivity");
            value = method.invoke(fragment);
        } catch (Throwable t) {
            return null;
        }
        return value instanceof Context context ? context : null;
    }

    private static void restoreImportEntryIfNeeded(Object fragment, View root) {
        try {
            if (!(root instanceof ViewGroup group)) {
                return;
            }
            View existing = group.findViewWithTag(TAG_FOOTER);
            if (!enabled()) {
                removeFooter(existing);
                return;
            }
            Context context = fragmentContext(fragment);
            if (context == null) {
                return;
            }
            Resources res = context.getResources();
            int buttonId = res.getIdentifier(IMPORT_BUTTON, "id", THEME_MANAGER);
            if (buttonId == 0) {
                if (!missingImportIdLogged) {
                    missingImportIdLogged = true;
                    Logs.w("third-theme: 主题商店没有 import_btn 资源，无法恢复导入入口", null);
                }
                return;
            }
            if (hasNativeImportButton(group, buttonId)) {
                removeFooter(existing);
                return;
            }
            if (existing != null) {
                existing.setVisibility(View.VISIBLE);
                return;
            }
            if (!(fragment instanceof View.OnClickListener listener)) {
                Logs.w("third-theme: LocalThemeFragment 未实现 OnClickListener，跳过恢复", null);
                return;
            }
            View footer = buildImportFooter(context, group, buttonId, listener);
            if (footer == null) {
                return;
            }
            footer.setTag(TAG_FOOTER);
            addFooter(group, footer);
            Logs.i("third-theme: 已恢复本地主题导入入口");
        } catch (Throwable t) {
            Logs.w("third-theme: 恢复本地主题导入入口失败", t);
        }
    }

    /** 视图树里是否已有主题商店自己的导入按钮（带我们标记的按钮不算）。 */
    private static boolean hasNativeImportButton(View view, int buttonId) {
        if (view.getId() == buttonId && !TAG_BUTTON.equals(view.getTag())) {
            return true;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasNativeImportButton(group.getChildAt(i), buttonId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void removeFooter(View footer) {
        if (footer != null && footer.getParent() instanceof ViewGroup parent) {
            parent.removeView(footer);
        }
    }

    private static View buildImportFooter(Context context, ViewGroup root, int buttonId,
                                          View.OnClickListener listener) {
        FrameLayout container = new FrameLayout(context);
        int padding = dp(context, 12);
        container.setPadding(padding, padding, padding, padding);

        View content = null;
        int layoutId = context.getResources()
                .getIdentifier(IMPORT_LAYOUT, "layout", THEME_MANAGER);
        if (layoutId != 0) {
            try {
                View inflated = LayoutInflater.from(context).inflate(layoutId, root, false);
                View button = inflated == null ? null : inflated.findViewById(buttonId);
                if (button != null) {
                    button.setTag(TAG_BUTTON);
                    button.setOnClickListener(listener);
                    content = inflated;
                }
            } catch (Throwable t) {
                Logs.w("third-theme: 解析主题商店导入栏布局失败，使用兜底按钮", t);
            }
        }
        if (content == null) {
            content = buildFallbackButton(context, buttonId, listener);
        }
        if (content == null) {
            return null;
        }
        container.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return container;
    }

    private static View buildFallbackButton(Context context, int buttonId,
                                            View.OnClickListener listener) {
        TextView button = new TextView(context);
        button.setId(buttonId);
        button.setTag(TAG_BUTTON);
        button.setText("导入本地主题");
        button.setGravity(Gravity.CENTER);
        button.setTextColor(Color.WHITE);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        int padH = dp(context, 20);
        int padV = dp(context, 12);
        button.setPadding(padH, padV, padH, padV);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(context, 24));
        background.setColor(0xFF6750A4);
        button.setBackground(background);
        button.setOnClickListener(listener);
        return button;
    }

    private static void addFooter(ViewGroup root, View footer) {
        if (root instanceof FrameLayout) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.gravity = Gravity.BOTTOM;
            root.addView(footer, params);
        } else if (root instanceof LinearLayout linear
                && linear.getOrientation() == LinearLayout.VERTICAL) {
            root.addView(footer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            root.addView(footer, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
