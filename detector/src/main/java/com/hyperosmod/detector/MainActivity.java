package com.hyperosmod.detector;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.ProxyInfo;
import android.os.Bundle;
import android.os.Process;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * 独立的 VPN / 代理痕迹检测器。
 *
 * <p>「特权增强」的检测逻辑不放在模块自己的应用里：那里跑的是模块的管理界面，
 * 自带 LSPosed 连接、root 检测这些噪声，而且用户很容易把「测试通过」当成「钩子生效」。
 * 这里是一个什么都不改的普通应用，只从被检测方的视角如实报告：能看到什么，就是什么。</p>
 *
 * <p>验证顺序：先把代理跑起来 → 本应用显示「检测到」→ 把本应用加入「目标应用」并打开开关
 * → 回到本页点「重新检测」→ 相关项变成「未检测到」即为生效。</p>
 */
public final class MainActivity extends Activity {

    private EditText probeInput;
    private TextView reportView;
    private String lastReport = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        runChecks();
    }

    private android.view.View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.detector_title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setGravity(Gravity.START);
        root.addView(title, matchWrap());

        TextView intro = new TextView(this);
        intro.setText(R.string.detector_intro);
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        intro.setPadding(0, dp(6), 0, dp(10));
        root.addView(intro, matchWrap());

        probeInput = new EditText(this);
        probeInput.setHint(R.string.detector_probe_hint);
        probeInput.setSingleLine(true);
        probeInput.setInputType(InputType.TYPE_CLASS_TEXT);
        probeInput.setText("com.github.metacubex.clash.alpha");
        root.addView(probeInput, matchWrap());

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(8), 0, dp(8));

        Button run = new Button(this);
        run.setText(R.string.detector_run);
        run.setOnClickListener(v -> runChecks());
        LinearLayout.LayoutParams runParams =
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        runParams.setMarginEnd(dp(8));
        buttons.addView(run, runParams);

        Button copy = new Button(this);
        copy.setText(R.string.detector_copy);
        copy.setOnClickListener(v -> copyReport());
        buttons.addView(copy, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(buttons, matchWrap());

        ScrollView scroll = new ScrollView(this);
        reportView = new TextView(this);
        reportView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        reportView.setTextIsSelectable(true);
        reportView.setTypeface(android.graphics.Typeface.MONOSPACE);
        scroll.addView(reportView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }

    private void runChecks() {
        reportView.setText("正在检测…");
        final String probe = probeInput.getText() == null
                ? "" : probeInput.getText().toString().trim();
        new Thread(() -> {
            final String text = buildReport(probe);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                lastReport = text;
                reportView.setText(text);
            });
        }, "vpn-detector").start();
    }

    private void copyReport() {
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || lastReport.isEmpty()) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("vpn-report", lastReport));
        Toast.makeText(this, R.string.detector_copied, Toast.LENGTH_SHORT).show();
    }

    // ─────────────────────────── 检测 ───────────────────────────

    private String buildReport(String probe) {
        StringBuilder out = new StringBuilder();
        ConnectivityManager cm =
                (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        int leaks = 0;

        out.append("检测时间  ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new Date()))
                .append('\n');
        out.append("本应用    ").append(getPackageName())
                .append("  uid=").append(Process.myUid()).append('\n');
        out.append("检测目标  ").append(probe.isEmpty() ? "（未填写）" : probe).append("\n\n");

        if (cm == null) {
            return out.append("拿不到 ConnectivityManager，无法检测。").toString();
        }

        // 1. 活动网络的 NetworkCapabilities
        Network active = cm.getActiveNetwork();
        NetworkCapabilities activeCaps = active == null ? null : cm.getNetworkCapabilities(active);
        boolean activeVpn = activeCaps != null
                && activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        out.append("[1] 活动网络 Capabilities\n")
                .append("    传输方式  ").append(transportsOf(activeCaps)).append('\n')
                .append("    VPN 传输  ").append(flag(activeVpn)).append('\n');
        if (activeVpn) {
            leaks++;
        }
        Object transportInfo = activeCaps == null ? null : activeCaps.getTransportInfo();
        if (transportInfo != null) {
            String type = transportInfo.getClass().getName();
            boolean vpnInfo = type.contains("VpnTransportInfo");
            out.append("    TransportInfo  ").append(type).append(' ')
                    .append(vpnInfo ? "（VPN 类型）" : "").append('\n');
            if (vpnInfo) {
                leaks++;
            }
        }
        out.append('\n');

        // 2. 所有网络里的 VPN 网络
        List<String> vpnNetworks = new ArrayList<>();
        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                vpnNetworks.add(String.valueOf(network));
            }
        }
        out.append("[2] getAllNetworks() 里的 VPN 网络\n")
                .append("    数量      ").append(vpnNetworks.size()).append('\n');
        if (!vpnNetworks.isEmpty()) {
            out.append("    列表      ").append(String.join(", ", vpnNetworks)).append('\n');
            leaks++;
        }
        out.append('\n');

        // 3. 活动网络的 NetworkInfo 类型
        NetworkInfo activeInfo = cm.getActiveNetworkInfo();
        int type = activeInfo == null ? -1 : activeInfo.getType();
        boolean typeVpn = type == ConnectivityManager.TYPE_VPN;
        out.append("[3] getActiveNetworkInfo() 类型\n")
                .append("    type      ").append(type < 0 ? "无" : String.valueOf(type))
                .append("  ").append(typeName(type)).append('\n')
                .append("    是否 VPN  ").append(flag(typeVpn)).append('\n');
        if (typeVpn) {
            leaks++;
        }
        out.append('\n');

        // 4. LinkProperties 的网卡名 / 路由
        out.append("[4] LinkProperties 网卡名\n");
        if (active == null) {
            out.append("    无线程活动网络\n");
        } else {
            out.append("    接口名    ").append(linkInterface(cm, active)).append('\n');
            String routeIface = firstRouteInterface(cm, active);
            out.append("    路由接口  ").append(routeIface).append('\n');
            if (looksTunnel(linkInterface(cm, active)) || looksTunnel(routeIface)) {
                leaks++;
            }
        }
        out.append('\n');

        // 5. NetworkInterface 枚举
        List<String> tunnelNics = new ArrayList<>();
        List<String> allNics = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> enumeration = NetworkInterface.getNetworkInterfaces();
            while (enumeration != null && enumeration.hasMoreElements()) {
                NetworkInterface nic = enumeration.nextElement();
                if (nic == null) {
                    break;
                }
                String name = nic.getName();
                allNics.add(name);
                if (looksTunnel(name)) {
                    tunnelNics.add(name);
                }
            }
        } catch (Throwable t) {
            out.append("    枚举失败  ").append(t).append('\n');
        }
        out.append("[5] NetworkInterface 枚举\n")
                .append("    网卡      ").append(allNics.isEmpty() ? "无" : String.join(", ", allNics))
                .append('\n')
                .append("    隧道网卡  ")
                .append(tunnelNics.isEmpty() ? "未发现" : String.join(", ", tunnelNics))
                .append('\n');
        if (!tunnelNics.isEmpty()) {
            leaks++;
        }
        out.append('\n');

        // 6. 代理设置
        ProxyInfo proxy = cm.getDefaultProxy();
        String proxyHost = proxy == null ? null : proxy.getHost();
        String sysProxy = System.getProperty("http.proxyHost");
        out.append("[6] 代理设置\n")
                .append("    默认代理  ")
                .append(proxy == null ? "无" : proxy.toString()).append('\n')
                .append("    http.proxyHost  ")
                .append(sysProxy == null ? "未设置" : sysProxy).append('\n');
        if (proxyHost != null && isLoopback(proxyHost)) {
            leaks++;
        }
        out.append('\n');

        // 7. 目标包名对本应用是否可见
        out.append("[7] 目标包名可见性\n");
        if (probe.isEmpty()) {
            out.append("    跳过（未填写包名）\n");
        } else {
            boolean visible = isPackageVisible(probe);
            out.append("    ").append(probe).append(' ')
                    .append(visible ? "可见 ❌" : "不可见 ✅").append('\n');
            if (visible) {
                leaks++;
            }
            Integer count = installedCount();
            if (count != null) {
                out.append("    可见应用总数  ").append(count).append('\n');
            }
        }

        out.append("\n── 结论 ──\n");
        if (leaks == 0) {
            out.append("没有发现 VPN / 代理痕迹 ✅\n")
                    .append("（若此时代理并未运行，这个结果没有意义——先确认代理是通的。）\n");
        } else {
            out.append("检测到 ").append(leaks).append(" 项 VPN / 代理痕迹 ❌\n")
                    .append("隐藏未生效或未覆盖：确认「特权增强」已开启、本应用在目标应用列表里、"
                            + "system 作用域已勾选。\n");
        }
        return out.toString();
    }

    // ─────────────────────────── 小工具 ───────────────────────────

    private static String flag(boolean detected) {
        return detected ? "检测到 ❌" : "未检测到 ✅";
    }

    private static String transportsOf(NetworkCapabilities caps) {
        if (caps == null) {
            return "无活动网络";
        }
        StringBuilder builder = new StringBuilder();
        appendTransport(builder, caps, NetworkCapabilities.TRANSPORT_WIFI, "WIFI");
        appendTransport(builder, caps, NetworkCapabilities.TRANSPORT_CELLULAR, "CELLULAR");
        appendTransport(builder, caps, NetworkCapabilities.TRANSPORT_ETHERNET, "ETHERNET");
        appendTransport(builder, caps, NetworkCapabilities.TRANSPORT_VPN, "VPN");
        appendTransport(builder, caps, NetworkCapabilities.TRANSPORT_BLUETOOTH, "BLUETOOTH");
        appendTransport(builder, caps, NetworkCapabilities.TRANSPORT_USB, "USB");
        return builder.length() == 0 ? "未知" : builder.toString();
    }

    private static void appendTransport(StringBuilder builder, NetworkCapabilities caps,
                                        int transport, String name) {
        if (caps.hasTransport(transport)) {
            if (builder.length() > 0) {
                builder.append('|');
            }
            builder.append(name);
        }
    }

    private static String typeName(int type) {
        switch (type) {
            case ConnectivityManager.TYPE_WIFI:
                return "(WIFI)";
            case ConnectivityManager.TYPE_MOBILE:
            case ConnectivityManager.TYPE_MOBILE_DUN:
                return "(MOBILE)";
            case ConnectivityManager.TYPE_ETHERNET:
                return "(ETHERNET)";
            case ConnectivityManager.TYPE_VPN:
                return "(VPN)";
            case -1:
                return "";
            default:
                return "(其它)";
        }
    }

    private String linkInterface(ConnectivityManager cm, Network network) {
        try {
            LinkProperties lp = cm.getLinkProperties(network);
            String name = lp == null ? null : lp.getInterfaceName();
            return name == null ? "null" : name;
        } catch (Throwable t) {
            return "读取失败：" + t;
        }
    }

    private String firstRouteInterface(ConnectivityManager cm, Network network) {
        try {
            LinkProperties lp = cm.getLinkProperties(network);
            if (lp == null) {
                return "无";
            }
            for (android.net.RouteInfo route : lp.getRoutes()) {
                String iface = route.getInterface();
                if (iface != null && !iface.isEmpty()) {
                    return iface;
                }
            }
        } catch (Throwable ignored) {
            // 读不到就当没有
        }
        return "无";
    }

    private static boolean looksTunnel(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.startsWith("tun") || lower.startsWith("utun")
                || lower.startsWith("ppp") || lower.startsWith("wg")
                || lower.startsWith("ipsec") || lower.startsWith("tap");
    }

    private static boolean isLoopback(String host) {
        String lower = host.toLowerCase(Locale.US);
        return lower.equals("127.0.0.1") || lower.equals("localhost") || lower.equals("::1");
    }

    private boolean isPackageVisible(String packageName) {
        try {
            getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    private Integer installedCount() {
        try {
            List<PackageInfo> packages =
                    getPackageManager().getInstalledPackages(PackageManager.MATCH_ALL);
            return packages == null ? null : packages.size();
        } catch (Throwable t) {
            return null;
        }
    }
}
