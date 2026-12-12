package com.hyperosmod.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 「中国大陆应用」识别。
 *
 * <p>只看包名是不够的：国内应用经常用海外包名、马甲包，或者被加固后包名毫无特征；反过来
 * 一些国际应用也会内嵌腾讯/支付宝 SDK。这里按 sing-box-for-android 的套路做三级取证，
 * 但实现上不引入 dex 解析库——直接在 dex 字节流里找类描述符（{@code Lcom/tencent/} 这种），
 * 逐块扫描 + 重叠窗口，速度和内存都比完整解析好得多。</p>
 *
 * <ol>
 *   <li><b>包名</b>：固定的公司/产品前缀（腾讯、阿里、字节、各银行…）；</li>
 *   <li><b>APK 组件</b>：从 {@code getPackageArchiveInfo} 取 Service/Activity/Receiver/Provider
 *       的全类名，再跑同一套前缀——很多马甲包的应用类名是空的，但推送/统计组件带着 SDK 包名；</li>
 *   <li><b>dex 类名</b>：扫描 {@code classes*.dex}，找 {@code Lcom/tencent/}、{@code Lcom/bytedance/}、
 *       {@code Lcom/umeng/}、加固壳（梆梆 secneo、几维 kiwisec）等指纹。</li>
 * </ol>
 *
 * <p>结果按「包名 + versionCode」缓存在独立 SharedPreferences 里，装/更新应用后只重扫变化的
 * 那部分；扫描在线程池里并行，界面上有进度。</p>
 */
public final class ChinaAppScanner {

    /** 明确不是大陆应用的包：Google/Microsoft/Apple 系，以及被墙的 TikTok。 */
    private static final String[] SKIP_PACKAGES = {
            "com.google", "com.android.chrome", "com.android.vending", "com.microsoft",
            "com.apple", "com.zhiliaoapp.musically", "com.android.providers.downloads",
    };

    /** 一级指纹：包名、组件类名都用这一套。 */
    private static final String[] NAME_PREFIXES = {
            // 大厂
            "com.tencent", "com.qq.", "com.alibaba", "com.alipay", "com.taobao", "com.tmall",
            "com.aliyun", "com.amap", "com.autonavi", "com.bytedance", "com.ss.android",
            "com.baidu", "com.sina", "com.weibo", "com.netease", "com.meituan", "com.sankuai",
            "com.dianping", "com.jingdong", "com.jd.", "com.pinduoduo", "com.xunmeng",
            "com.zhihu", "com.xingin", "com.shizhuang", "com.bilibili", "tv.danmaku",
            "com.kuaishou", "com.smile.gifmaker", "com.qiyi", "com.youku", "com.hunantv",
            "com.sohu", "com.ximalaya", "com.douban", "com.hupu", "com.hexin", "com.iflytek",
            "com.sogou", "cn.wps", "com.qihoo", "com.umeng", "com.bugly",
            // 手机厂商（推送 SDK 也走这些前缀）
            "com.xiaomi", "com.huawei", "com.vivo", "com.oppo", "com.coloros", "com.oplus",
            "com.iqoo", "com.meizu", "com.gionee", "cn.nubia", "andes.oplus",
            // 加固壳 / 多渠道打包
            "com.secneo", "com.kiwisec", "cn.securitystack", "com.mogosec", "com.secshell",
            "com.stub", "s.h.e.l.l", "com.wrapper",
            // 支付与银行
            "com.unionpay", "com.icbc", "com.chinamworld", "com.bankcomm", "cmb.",
            "com.cmbchina", "com.ecitic", "com.spdb", "com.pingan", "com.cgbchina",
            "com.bankofbeijing", "com.abchina", "com.chinapay",
    };

    /**
     * dex 里的类描述符。类名以 {@code L} 开头、{@code /} 分隔，所以单独用一套前缀，
     * 避免和包名前缀互相将就。
     */
    private static final String[] CLASS_MARKERS = {
            "Lcom/tencent/", "Lcom/qq/", "Lcom/alibaba/", "Lcom/alipay/", "Lcom/taobao/",
            "Lcom/amap/", "Lcom/autonavi/", "Lcom/bytedance/", "Lcom/ss/android/",
            "Lcom/baidu/", "Lcom/sina/", "Lcom/weibo/", "Lcom/netease/", "Lcom/meituan/",
            "Lcom/sankuai/", "Lcom/dianping/", "Lcom/jingdong/", "Lcom/pinduoduo/",
            "Lcom/zhihu/", "Lcom/xingin/", "Lcom/shizhuang/", "Lcom/bilibili/", "Ltv/danmaku/",
            "Lcom/kuaishou/", "Lcom/qiyi/", "Lcom/youku/", "Lcom/ximalaya/",
            "Lcom/hexin/", "Lcom/iflytek/", "Lcom/sogou/", "Lcom/qihoo/", "Lcom/umeng/",
            "Lcom/bugly/", "Lcom/qq/e/", "Lcn/wps/",
            "Lcom/xiaomi/", "Lcom/huawei/", "Lcom/vivo/", "Lcom/oppo/", "Lcom/heytap/",
            "Lcom/coloros/", "Lcom/oplus/", "Lcom/meizu/", "Lcom/gionee/", "Lcn/nubia/",
            "Lcom/secneo/", "Lcom/kiwisec/", "Lcn/securitystack/", "Lcom/mogosec/",
            "Lcom/secshell/", "Ls/h/e/l/l/", "Lcom/stub/",
            "Lcom/unionpay/", "Lcom/icbc/", "Lcom/chinaunionpay/",
    };

    private static final String CACHE_PREFS = "china_app_scan_cache";
    private static final int THREADS = 4;
    private static final long APP_BUDGET_MS = 12_000L;
    private static final int CHUNK = 256 * 1024;

    /** 进度回调，在后台线程里触发。 */
    public interface Progress {
        void onProgress(int done, int total);
    }

    private ChinaAppScanner() {
    }

    /**
     * 扫描已安装应用，返回疑似大陆应用的包名集合。
     *
     * <p>会跳过 {@code exclude} 里的包（通常是系统应用，由调用方决定），但缓存仍然写全量，
     * 这样下次「不排除系统应用」时不用重扫。</p>
     */
    public static Set<String> scan(Context context, Set<String> exclude, Progress progress) {
        PackageManager pm = context.getPackageManager();
        List<PackageInfo> installed;
        try {
            installed = pm.getInstalledPackages(0);
        } catch (Throwable t) {
            return Collections.emptySet();
        }
        SharedPreferences cache = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE);
        Map<String, String> cacheSnapshot = new HashMap<>(cache.getAll().size());
        for (Map.Entry<String, ?> entry : cache.getAll().entrySet()) {
            if (entry.getValue() instanceof String) {
                cacheSnapshot.put(entry.getKey(), (String) entry.getValue());
            }
        }

        String self = context.getPackageName();
        AtomicInteger done = new AtomicInteger();
        int total = installed.size();
        Set<String> result = Collections.synchronizedSet(new HashSet<>());
        Map<String, String> cacheUpdates = Collections.synchronizedMap(new HashMap<>());

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<>(installed.size());
        for (PackageInfo info : installed) {
            futures.add(pool.submit(() -> {
                String pkg = info.packageName;
                try {
                    if (pkg == null || pkg.equals(self) || isSkipped(pkg)) {
                        return;
                    }
                    String stamp = String.valueOf(info.getLongVersionCode());
                    String cached = cacheSnapshot.get(pkg);
                    boolean china;
                    if (cached != null && cached.endsWith("|" + stamp)) {
                        china = cached.startsWith("1|");
                    } else {
                        china = inspect(pm, info);
                        cacheUpdates.put(pkg, (china ? "1|" : "0|") + stamp);
                    }
                    if (china) {
                        result.add(pkg);
                    }
                } catch (Throwable ignored) {
                    // 单个应用读失败不影响整体扫描
                } finally {
                    int current = done.incrementAndGet();
                    if (progress != null) {
                        progress.onProgress(current, total);
                    }
                }
            }));
        }
        pool.shutdown();
        try {
            pool.awaitTermination(4, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (Future<?> future : futures) {
            future.cancel(true);
        }
        if (!cacheUpdates.isEmpty()) {
            SharedPreferences.Editor editor = cache.edit();
            for (Map.Entry<String, String> entry : cacheUpdates.entrySet()) {
                editor.putString(entry.getKey(), entry.getValue());
            }
            editor.apply();
        }
        Set<String> selected = new HashSet<>(result);
        if (exclude != null && !exclude.isEmpty()) {
            selected.removeAll(exclude);
        }
        return selected;
    }

    private static boolean isSkipped(String packageName) {
        for (String skip : SKIP_PACKAGES) {
            if (packageName.equals(skip) || packageName.startsWith(skip + ".")) {
                return true;
            }
        }
        return false;
    }

    /** 三级取证：包名 → 组件类名 → dex 类名。 */
    private static boolean inspect(PackageManager pm, PackageInfo info) {
        String pkg = info.packageName;
        if (matchesName(pkg)) {
            return true;
        }
        ApplicationInfo app = info.applicationInfo;
        String apk = app == null ? null : app.publicSourceDir;
        if (apk == null) {
            return false;
        }
        if (matchesComponents(pm, apk)) {
            return true;
        }
        return dexContains(new File(apk));
    }

    static boolean matchesName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String prefix : NAME_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesComponents(PackageManager pm, String apkPath) {
        try {
            int flags = PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                    | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS;
            PackageInfo archive = pm.getPackageArchiveInfo(apkPath, flags);
            if (archive == null) {
                return false;
            }
            return anyComponent(archive.activities) || anyComponent(archive.services)
                    || anyComponent(archive.receivers) || anyComponent(archive.providers);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean anyComponent(Object[] components) {
        if (components == null) {
            return false;
        }
        for (Object component : components) {
            if (component instanceof android.content.pm.ComponentInfo) {
                if (matchesName(((android.content.pm.ComponentInfo) component).name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 逐块扫描 {@code classes*.dex} 里的类描述符。
     *
     * <p>只做字节匹配、不解析 dex：块之间保留一段重叠，避免指纹正好被切在块边界上。
     * 带 {@code firebase-} 条目的应用按 sing-box 的规则排除——这类应用通常是国际版，
     * 内嵌大陆 SDK 只是统计插件。</p>
     */
    static boolean dexContains(File apk) {
        long start = System.currentTimeMillis();
        try (ZipFile zip = new ZipFile(apk)) {
            boolean firebase = false;
            List<ZipEntry> dexEntries = new ArrayList<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith("firebase-")) {
                    firebase = true;
                }
                if (name.startsWith("classes") && name.endsWith(".dex")) {
                    dexEntries.add(entry);
                }
            }
            if (firebase) {
                return false;
            }
            int overlap = maxMarkerLength() - 1;
            for (ZipEntry entry : dexEntries) {
                if (System.currentTimeMillis() - start > APP_BUDGET_MS) {
                    return false;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    if (streamContains(in, overlap)) {
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    private static int maxMarkerLength() {
        int max = 0;
        for (String marker : CLASS_MARKERS) {
            max = Math.max(max, marker.length());
        }
        return max;
    }

    private static boolean streamContains(InputStream in, int overlap) throws Exception {
        byte[] buffer = new byte[CHUNK + overlap];
        int carried = 0;
        while (true) {
            int read = in.read(buffer, carried, CHUNK);
            if (read <= 0) {
                return carried > 0 && chunkContains(buffer, carried);
            }
            int length = carried + read;
            if (chunkContains(buffer, length)) {
                return true;
            }
            // 把尾部可能不完整的指纹留到下一块开头。
            carried = Math.min(overlap, length);
            System.arraycopy(buffer, length - carried, buffer, 0, carried);
        }
    }

    private static boolean chunkContains(byte[] buffer, int length) {
        String chunk = new String(buffer, 0, length, StandardCharsets.ISO_8859_1);
        for (String marker : CLASS_MARKERS) {
            if (chunk.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
