package com.hyperosmod.ui;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 「中国大陆应用」的启发式判定，供应用选择页的「智能选择」使用。
 *
 * <p>判断依据只有包名：一套是公司/产品前缀（腾讯、阿里、字节这类旗下包名都以固定前缀开头），
 * 一套是常见的独立包名（银行、支付、出行、视频、电商）。它不需要联网，也不会误伤系统组件，
 * 但也不可能覆盖全部——用户勾完之后仍然可以手动增删，这里只负责把「一眼能认出来的」先选上。</p>
 *
 * <p>为什么不按「安装来源是小米商店/应用宝」判断：这些商店在海外机型上一样会装非大陆应用，
 * 而银行、支付类应用的包名反而是最稳定的信号。</p>
 */
public final class MainlandApps {

    /** 公司级前缀：命中即认为是大陆应用。 */
    private static final String[] PREFIXES = {
            "com.tencent.",      // 微信 / QQ / 腾讯视频 / 腾讯系游戏
            "com.taobao.",       // 淘宝
            "com.tmall.",        // 天猫
            "com.alibaba.",      // 阿里系
            "com.alipay.",       // 支付宝
            "com.aliyun.",       // 阿里云
            "com.jingdong.",     // 京东
            "com.pinduoduo.",    // 拼多多
            "com.xunmeng.",      // 拼多多（新包名）
            "com.meituan.",      // 美团
            "com.sankuai.",      // 美团系
            "com.dianping.",     // 大众点评
            "com.sina.",         // 微博 / 新浪
            "com.baidu.",        // 百度系
            "com.netease.",      // 网易系
            "com.youku.",        // 优酷
            "com.qiyi.",         // 爱奇艺
            "com.ss.android.",   // 抖音 / 今日头条 / 西瓜
            "com.kuaishou.",     // 快手
            "com.zhihu.",        // 知乎
            "com.xingin.",       // 小红书
            "com.ctrip.",        // 携程
            "com.qunar.",        // 去哪儿
            "com.didiglobal.",   // 滴滴
            "com.sdu.didi.",     // 滴滴出行
            "com.autonavi.",     // 高德
            "com.ximalaya.",     // 喜马拉雅
            "com.douban.",       // 豆瓣
            "com.hupu.",         // 虎扑
            "com.shizhuang.",    // 得物
            "com.hunantv.",      // 芒果 TV
            "com.sohu.",         // 搜狐
            "com.hexin.",        // 同花顺
            "com.icbc.",         // 工商银行
            "com.chinamworld.",  // 中国银行 / 建设银行
            "com.bankcomm.",     // 交通银行
            "cmb.",              // 招商银行
            "com.cmbchina.",     // 招商银行信用卡
            "com.ecitic.",       // 中信银行
            "com.spdb.",         // 浦发银行
            "com.pingan.",       // 平安系
            "com.cgbchina.",     // 广发银行
            "com.bankofbeijing.",// 北京银行
            "com.unionpay.",     // 云闪付
    };

    /** 不以公司前缀出现、但很常见的独立包名。 */
    private static final Set<String> EXACT = new HashSet<>();

    static {
        // 即时通讯 / 社交 / 内容
        String[] exact = {
                "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim",
                "com.smile.gifmaker", "com.gifmaker.gifmaker",
                "tv.danmaku.bili", "com.bilibili.app.in",
                "com.eg.android.AlipayGphone",
                "com.MobileTicket", "com.chinarailway.12306",
                "me.ele", "com.meituan.retail.v.android",
                "com.achievo.vipshop", "com.kaola",
                "com.jd.jrapp", "com.cainiao.wireless",
                "com.taobao.idlefish", "com.taobao.trip",
                "com.youdao.dict", "com.youdao.note",
                "com.qihoo.browser", "com.UCMobile",
                "com.iflytek.inputmethod", "com.sohu.inputmethod.sogou",
                "com.sogou.activityptr", "com.baidu.input",
                "com.wps.office", "cn.wps.moffice_eng",
                "com.seeyon.mobile", "com.alibaba.android.rimet",
                "com.tencent.wework", "com.tencent.wecom",
                "com.ximalaya.ting.android", "com.luna.music",
                "com.tencent.qqmusic", "com.netease.cloudmusic",
                "com.kugou.android", "com.ting.mp3.android",
                "com.duowan.kiwi", "com.huya.huyu",
                "com.dianping.v1", "com.taobao.movie.android",
                "com.moji.mjweather", "com.qweather.app",
                "com.sankuai.meishi", "com.sankuai.meituan",
                "com.jingyao.easybike", "com.hellobike.app",
                "com.delicloud.app.smartwork", "com.tencent.androidqqmail",
        };
        java.util.Collections.addAll(EXACT, exact);
    }

    private MainlandApps() {
    }

    public static boolean isMainland(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return false;
        }
        if (EXACT.contains(packageName)) {
            return true;
        }
        String lower = packageName.toLowerCase(Locale.ROOT);
        for (String prefix : PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
