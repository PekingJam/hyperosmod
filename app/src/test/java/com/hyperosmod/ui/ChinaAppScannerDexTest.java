package com.hyperosmod.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;

/**
 * 用真实 APK 验证「大陆应用」的 dex 指纹扫描。
 *
 * <p>样本不进仓库：把 APK 放到 {@code app/build/test-apks/} 下，测试自动使用；没有样本时
 * 整个用例跳过（CI 上不会失败）。文件名对应关系见各用例。</p>
 */
public class ChinaAppScannerDexTest {

    private static final File DIR = new File("build/test-apks");

    private static File apk(String name) {
        File file = new File(DIR, name);
        Assume.assumeTrue("缺少样本 " + file.getPath(), file.isFile());
        return file;
    }

    @Test
    public void detectsChineseAppsByDexMarkers() {
        assertTrue("WPS 应命中手机厂商/SDK 指纹", ChinaAppScanner.dexContains(apk("wps.apk")));
        assertTrue("MT 管理器应命中加固/腾讯指纹", ChinaAppScanner.dexContains(apk("mt.apk")));
    }

    @Test
    public void doesNotFlagInternationalApps() {
        assertFalse("Acode 不应命中大陆指纹", ChinaAppScanner.dexContains(apk("foxdebug.apk")));
        assertFalse("Chrome 不应命中大陆指纹", ChinaAppScanner.dexContains(apk("android.apk")));
    }

    @Test
    public void packageNameRulesStillWork() {
        assertTrue(ChinaAppScanner.matchesName("com.tencent.mm"));
        assertTrue(ChinaAppScanner.matchesName("cmb.pb"));
        assertTrue(ChinaAppScanner.matchesName("cn.wps.moffice_eng"));
        assertFalse(ChinaAppScanner.matchesName("com.google.android.youtube"));
        assertFalse(ChinaAppScanner.matchesName("com.foxdebug.acode"));
    }
}
