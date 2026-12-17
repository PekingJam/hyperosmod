# HyperOS Mod

一个面向 **HyperOS 3 / Android 16 (SDK 36)** 的 LSPosed 模块，使用 **libxposed API 102**（LSPosed API 102）。

功能来源：

- 锁屏通知、主题色与第三方主题：参考 [HyperCeiler](https://github.com/ReChronoRain/HyperCeiler)
- 小米运动健康勿扰同步：参考 [MiFitnessAdAway](https://github.com/hao1196561270/MiFitnessAdAway)
- HyperOS Passkey 修复：整合自 [HyperPasskey](https://github.com/Howard20181/HyperPasskey)
- FCM/GCM 推送修复：参考 [fcmfix](https://github.com/kooritea/fcmfix)
- 应用更新保护、电话/SIM 信息伪装、设置界面与权限检测：本项目新增

## 功能

### 系统界面 · 锁屏

| 功能 | 说明 |
| --- | --- |
| 解除通知限制 | 强制 `ExpandedNotification#canShowOnKeyguard()` 返回 `true`，所有通知都可以在锁屏显示。 |
| 解锁后保留通知 | 在 `KeyguardNotificationVisibilityProviderImpl#shouldHideNotification()` 执行前清除 `mHasShownAfterUnlock`，解锁后通知不会自动消失。 |

### 系统界面 · 主题

| 功能 | 说明 |
| --- | --- |
| 自定义主题色 | 拦截 `ThemeOverlayController#createOverlays(int)`，用所选颜色替换壁纸取色，生成 Monet 主题。 |
| 允许安装第三方主题 | 在主题商店进程里放行 `miui.drm.DrmManager#isLegal` 的 DRM 校验，并在 `system_server` 里只对主题校验流程放行；本地主题页没有导入入口时自动补回「从 SD 卡导入」按钮。可导入、应用没有小米官方授权的 `.mtz`。 |

> 主题色修改后，模块会通知 SystemUI 重新计算主题，通常立即生效；如果没有生效，可以点击应用内的“重启系统界面”按钮（需要 Root），或手动重启 SystemUI。
>
> 第三方主题：在 LSPosed 作用域里勾选 `com.android.thememanager` 与 `system`，打开开关后重新打开主题壁纸，进入「我的 → 主题 → 从 SD 卡导入」选择 `.mtz` 安装。导入后应用前会走 DRM 校验，模块已放行该路径；开关修改后重新打开主题商店即可生效，不用重启设备。

### 应用更新保护

在应用内选择需要保护的应用后，模块会在 `system_server` 的 `InstallPackageHelper` 准备安装阶段拒绝这些应用的**更新**：

- 所有安装器都走系统安装流程，因此 HyperOS 应用商店、Play 商店、APK 文件安装器都会被拦截；
- 只拦截“替换已安装应用”的安装，**首次安装不受影响**；
- 被拦截时安装器会收到 `INSTALL_FAILED_ABORTED`，应用商店通常会显示安装失败或中止；
- 再次进入选择页时，已选择的应用会置顶显示。

### 小米运动健康 · 勿扰同步

小米运动健康 3.59.x 在 Android 15+ 上把 `ZenUtils.isSupportZenMode()` 写死为 `false`，导致手环与手机的勿扰同步整体失效。本模块参考 MiFitnessAdAway 恢复这条链路：

1. 放行 `ZenUtils.isSupportZenMode()`，让官方同步逻辑重新工作；
2. 强制 `DeviceSettingsPreference.isZenModeOpen()` 读取为 `true`，并吞掉关闭写入；
3. 在 `FitnessApp.onCreate()` 后延时 10 秒重新注册 `zen_mode` 观察者；
4. 启动时主动调用一次 `getDeviceZenRules(Context)`，补齐“手环 → 手机”方向。

> 需要在系统设置中给「小米运动健康」授予**勿扰访问权限**。该权限由系统校验，模块无法代授；应用内提供了跳转入口。若小米运动健康已开启「通知访问权限」，系统会强制启用勿扰访问，模块也会将其识别为已授权。手环 → 手机方向在每次启动运动健康后同步一次，手机 → 手环是即时的。

### FCM / GCM 推送修复

HyperOS 会阻止 GCM/FCM 广播唤醒处于 stopped 状态的应用，日志中通常表现为
`Failed to broadcast to stopped app`。本模块参考 fcmfix 的逻辑，针对选定的应用：

- 在 `system_server` 的 `BroadcastController#broadcastIntentLocked` 中为 FCM 广播补上
  `FLAG_INCLUDE_STOPPED_PACKAGES`，并在 `appOp == -1` 时改为 `OP_WAKE_LOCK`；
- 绕过 HyperOS 的 `BroadcastQueueModernStubImpl.checkApplicationAutoStart` /
  `checkReceiverIfRestricted`、`AutoStartManagerServiceStubImpl.isAllowStartService`、
  `SmartPowerService.shouldInterceptBroadcast` 等自启动/智能省电拦截；
- 允许目标应用的本地通知通过 MIUI 通知限制；
- 可选：应用被系统停止时保留其通知；
- 在 `com.miui.powerkeeper` 中把 GMS 移出限制名单，并关闭 `gms_control`；
- 在 `system_server` 中检查并修复 `Settings.System.MILLET_NO_RESTRICT_APP`，确保
  `com.google.android.gms` 在 HyperOS 的免限制名单中，并在修复后发送 GCM/heartbeat
  重连广播。

> 需要在 LSPosed 中勾选 `system` 与 `com.miui.powerkeeper`，并在模块的“推送目标应用”里勾选需要接收推送的应用。修改目标后建议重启目标应用。
>
> 说明：fcmfix 的 GMS 心跳/重连定时器修复依赖具体 GMS 版本且需要额外配置，本模块未集成该部分，专注于 HyperOS 的广播、自启动和后台限制。
### HyperOS Passkey 修复

整合 HyperPasskey 的实现，修复 HyperOS 上 Passkey/凭据管理入口不显示、无法正常使用的问题：

- Hook `system_server` 的 `IntentFactory` / `RequestSession`；
- Hook `com.android.settings` 的凭据管理相关页面；
- Hook `com.miui.securitycenter` 与 `com.xiaomi.scanner` 的相关逻辑；
- 使用 DexKit 定位 HyperOS 混淆后的方法，需要设备为 **arm64-v8a**。

> 该功能没有开关，属于常驻 Hook：只要 LSPosed 作用域包含 `system`、`com.android.settings`、`com.miui.securitycenter`、`com.xiaomi.scanner` 就会自动生效。应用「系统」页底部会显示它的状态：运行中 / 未生效（列出缺少的作用域）/ 未激活（LSPosed 未连接）。
>
> 该功能通常还需要开启基础 Google 服务（GMS）。

### 电话 / SIM 信息伪装

为开发和测试需要读取设备信息的应用提供可配置的伪装值，支持按 SIM 卡分别设置：

| 字段 | 对应 API |
| --- | --- |
| 电话号码 | `getPhoneNumber()` / `getLine1Number()` |
| SIM 序列号 | `getSimSerialNumber()` |
| 网络国家码 | `getNetworkCountryIso()` |
| 网络运营商 | `getNetworkOperator()` |
| 网络运营商名称 | `getNetworkOperatorName()` |
| SIM 国家码 | `getSimCountryIso()` |
| SIM 运营商 | `getSimOperator()` |
| SIM 运营商名称 | `getSimOperatorName()` |

同时处理：

- 带 `subId` 的重载，通过 `SubscriptionManager.getSlotIndex()` 映射到 SIM 1 / SIM 2；
- `SubscriptionInfo#getNumber/getIccId/getCountryIso/getMcc/getMnc/getCarrierName` 等对象 getter；
- `getPhoneCount()` / `getActiveModemCount()` 返回 2，`getSimState()` 返回 READY，便于目标应用枚举双卡。

内置地区模板：

- 美国 / United States
- 新加坡 / Singapore
- 中国香港 / Hong Kong
- 中国台湾 / Taiwan
- 日本 / Japan

选择一个模板会同时填充 SIM 1 / SIM 2，可继续手动修改；也可以把 SIM 1 复制到 SIM 2。只对“目标应用”中勾选的应用生效。

### 特权增强（隐藏 VPN / 代理痕迹）

在 `system_server` 里对**选定的应用**隐藏「手机正在走 VPN / 代理」这件事。思路参考
[sing-box-for-android](https://github.com/SagerNet/sing-box-for-android) 的 Privileged
Enhancement，但实现选的是两个更稳定的出口，不绑定 `ConnectivityService` 的内部方法：

| 出口 | 处理内容 |
| --- | --- |
| `NetworkCapabilities#writeToParcel` | 去掉 `TRANSPORT_VPN`、补上 `NOT_VPN`、清空 `VpnTransportInfo` / underlying networks / ownerUid |
| `LinkProperties#writeToParcel` | `tun0` → `wlan1`（前缀可改）这类接口名替换，路由里的网卡名一起改，去掉指向本机的代理 |
| `NetworkInfo#writeToParcel` | `TYPE_VPN` 改报成 `TYPE_WIFI` |
| `AppsFilterBase#shouldFilterApplication` | 让选中的代理客户端（sing-box / Clash 等）从目标应用的应用列表里消失 |

因为都在 binder 出口上判定 `Binder.getCallingUid()`，所以只影响被勾选的目标应用，系统自己和其它
应用看到的网络信息不变；设置走本模块既有的远程 SharedPreferences，开关与名单改动即时生效，
不用重启系统。

「应用自己枚举网卡」（`NetworkInterface.getNetworkInterfaces()`）读的是内核，system_server 管
不到：要挡住这一类检测，需要把目标应用也在 LSPosed 里勾进作用域，模块会在该进程里改名
`tun*` 接口。开关在「特权增强 → 伪装隧道网卡名」。

#### 选择页的「智能选择大陆应用」

不是只看包名。参照 sing-box-for-android 的识别方式做了三级取证，包名只是最容易命中的一级：

1. **包名**：公司/产品前缀（腾讯、阿里、字节、美团、各家银行…）；
2. **APK 组件**：用 `getPackageArchiveInfo` 读 Service/Activity/Receiver/Provider 的全类名再跑一遍前缀——马甲包的应用类名可能没特征，但推送/统计组件带着 SDK 包名；
3. **dex 类名**：直接扫描 `classes*.dex` 的字节流，找 `Lcom/tencent/`、`Lcom/bytedance/`、`Lcom/umeng/`、
   `Lcom/xiaomi/`（推送）、`Lcom/secneo/`（梆梆壳）、`Lcom/kiwisec/`（几维壳）这类指纹。
   不引入 dex 解析库：分块读 + 重叠窗口做字节匹配，速度和内存都远好于完整解析。

带 `firebase-` 条目的应用按 sing-box 的规则跳过（通常是国际版，内嵌大陆 SDK 只是统计插件）；
Google / Microsoft / Apple / TikTok 在跳过名单里。扫描结果按「包名 + versionCode」缓存，装或更新
应用后只重扫变化的部分；扫描在线程池里跑，按钮上显示进度。

#### 配套的检测应用

仓库里的 `:detector` 模块（包名 `com.hyperosmod.detector`）是一个独立的极简应用，只从第三方
应用的视角报告能看到什么：VPN 传输、NetworkInfo 类型、LinkProperties 网卡名、网络接口枚举、
系统代理、指定包名是否可见。

检测逻辑刻意不放进本模块的管理界面：那里跑着 LSPosed 连接与 root 检测，容易把「界面看起来
正常」误当成「钩子生效」。验证顺序是：开着代理 → 检测应用显示「检测到」→ 把检测应用加入
「特权增强 → 目标应用」并打开开关 → 回检测应用点「重新检测」，相关项变成「未检测到」即生效。

### 界面适配

- 应用使用透明状态栏/导航栏，并根据浅色/深色主题自动切换状态栏图标颜色；
- 启动时检测应用列表权限，缺失时弹窗并提供系统设置跳转；
- 开启勿扰同步时检测小米运动健康的勿扰访问权限，并提供授权入口。

## 作用域（重要）

从 1.2.0 开始模块**不再使用静态作用域**，需要在 LSPosed 中手动勾选。`scope.list` 仍然提供推荐列表：

```text
system
com.android.systemui
com.android.thememanager
com.mi.health
com.xiaomi.wearable
com.android.settings
com.miui.securitycenter
com.xiaomi.scanner
com.miui.powerkeeper
```

建议按需勾选：

- 使用锁屏/主题色：勾选 `com.android.systemui`；
- 使用第三方主题：勾选 `system` 与 `com.android.thememanager`；
- 使用应用更新保护：勾选 `system`；
- 使用运动健康勿扰同步：勾选 `com.mi.health`（旧版另加 `com.xiaomi.wearable`）；
- 使用 Passkey 修复：勾选 `system`、`com.android.settings`、`com.miui.securitycenter`、`com.xiaomi.scanner`；
- 使用电话/SIM 伪装：**必须额外勾选你要测试的目标应用**（例如你自己的 APK 或其包名），否则模块不会加载到该应用进程；
- 使用 FCM 修复：勾选 `system`、`com.miui.powerkeeper`，并在“推送目标应用”里选择应用。
- 使用特权增强：勾选 `system`；若还要挡住「应用自己枚举网卡」，把目标应用也一起勾选。

## 环境要求

- HyperOS 3 / Android 16（SDK 36）；
- 支持 **libxposed API 102** 的 LSPosed；
- **arm64-v8a** 设备（Passkey 修复依赖 DexKit 原生库）；
- Root（仅“重启系统界面”按钮需要）。

## 使用

1. 安装 APK；
2. 在 LSPosed 中启用 **HyperOS Mod**；
3. **手动勾选**需要的应用（见上方作用域说明）；
4. 重启设备（首次启用必须重启，让 system_server、SystemUI、运动健康等进程加载模块）；
5. 打开应用，按需开启功能；
6. 电话/SIM 伪装：先选择“目标应用”，再编辑 SIM 1 / SIM 2 信息并保存；
7. FCM 修复：选择“推送目标应用”，并在 LSPosed 作用域勾选 `system`、`com.miui.powerkeeper`；
8. 开启“恢复勿扰模式同步”后，按提示给小米运动健康授予勿扰访问权限；
9. 主题色修改后，点“重启系统界面”或手动重启 SystemUI（通常无需）。
10. 第三方主题：在 LSPosed 勾选 `system` 与 `com.android.thememanager`，打开“允许安装第三方主题”，重新打开主题壁纸，在「我的 → 主题」里导入 `.mtz` 即可。

## 构建

### 本地构建

需要 JDK 21、Android SDK Platform 37.0、Build-Tools 37.0.0（libxposed service 102 要求 compileSdk 37）：

```bash
./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`。

如果没有 `keystore.jks`，Release 会自动使用 debug 签名，方便直接安装测试。

如果根目录存在 `keystore.jks`，Release 会使用正式签名。密码和别名优先从环境变量读取，也可以写在根目录的 `signing.properties` 中（已被 `.gitignore` 忽略，不会提交）：

```properties
storeFile=keystore.jks
storePassword=你的Store密码
keyAlias=release
keyPassword=你的Key密码
```

环境变量 `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` 的优先级高于 `signing.properties`：

```powershell
$env:KEYSTORE_PASSWORD="你的Store密码"
$env:KEY_ALIAS="release"
$env:KEY_PASSWORD="你的Key密码"
.\gradlew.bat assembleRelease
```

### GitHub Actions

推送代码或手动触发 `Build` workflow 即可。CI 会：

1. 安装 JDK 21 与 Android SDK Platform 37.0 / Build-Tools 37.0.0；
2. 从 Secrets 读取签名密钥（未配置时回退 debug 签名）；
3. 构建 Release APK 并上传为 artifact；
4. 运行 Robolectric 布局冒烟测试；
5. **Push 到 `main` / `master` 时，根据模块 `versionName` 创建或更新对应的 `v<versionName>` Release**；
6. 推送 `v*` tag 时发布/更新同一个版本 Release。

一个 `versionName` 对应一个 Release：

- 版本号不变时，重复 Push 会更新该 Release 的 APK；
- 修改 `versionName` 后 Push，会创建新的 Release；
- Release 资产名固定为 `HyperOSMod-<versionName>.apk`，例如 `HyperOSMod-1.3.0.apk`。

> 旧的 `main-latest` 滚动 Release 不再生成，可以手动删除。

可选 Secrets（不配置则使用 debug 签名）：

| Secret | 说明 |
| --- | --- |
| `KEYSTORE_BASE64` | keystore 文件的 Base64 内容 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 密钥别名 |
| `KEY_PASSWORD` | 密钥密码 |

> 不配置签名 Secrets 时，CI 会使用 debug 签名，并缓存 `~/.android/debug.keystore` 以尽量保持多次构建的签名一致。若缓存被清除，新 APK 的签名会变化，覆盖安装会失败；长期使用建议配置上面的 Secrets。

## 代码结构

```text
app/src/main/
├── java/com/hyperosmod/
│   ├── App.java                     # 绑定 LSPosed service，同步远程配置
│   ├── Keys.java                    # 配置键（App 与 Hook 共用）
│   ├── data/Prefs.java              # 本地配置 + 远程配置镜像
│   ├── ui/
│   │   ├── MainActivity.java        # 设置主页 + 权限检测
│   │   ├── BlockedAppsActivity.java # 应用选择（更新保护 / 伪装目标，已选置顶）
│   │   ├── TelephonySettingsActivity.java # SIM 1/2 信息与地区模板
│   │   ├── TelephonyPreset.java     # 美国/新加坡/香港/台湾/日本模板
│   │   ├── ColorPickerDialog.java   # HSV 取色器
│   │   ├── PermissionHelper.java    # 应用列表 / 勿扰权限检查与跳转
│   │   └── UiUtils.java             # 透明状态栏与图标明暗
│   └── xposed/
│       ├── ModuleEntry.java         # libxposed API 102 入口
│       ├── HookPrefs.java           # Hook 进程读取远程配置
│       ├── SystemUiHooks.java       # 锁屏通知 + 主题色
│       ├── ThirdPartyThemeHooks.java # 第三方主题：DRM 放行 + 本地导入入口恢复
│       ├── UpdateGuard.java         # 应用更新保护
│       ├── MiFitnessHooks.java      # 小米运动健康勿扰同步
│       ├── TelephonyHooks.java      # 电话 / SIM 信息伪装
│       ├── FcmSystemHooks.java      # FCM 广播 / 自启动 / 通知限制
│       ├── FcmPowerkeeperHooks.java # 电源管理中的 GMS 限制
│       ├── PrivilegeHooks.java      # 特权增强：隐藏 VPN / 代理痕迹
│       ├── PrivilegeState.java      # 目标 uid / 隐藏包 / 假网卡名判定
│       └── NetworkInterfaceHooks.java # 目标应用进程内的网卡名伪装
├── java/io/github/howard20181/hyperpasskey/ # Passkey 修复（来自 HyperPasskey）
└── resources/META-INF/xposed/
    ├── module.prop                  # API 102 / 手动作用域
    ├── java_init.list               # 两个入口：ModuleEntry + PasskeyHook
    └── scope.list                   # 推荐作用域
hiddenapi-stubs/                     # HyperPasskey 使用的隐藏 API 编译桩
detector/                            # 独立的 VPN / 代理痕迹检测应用（com.hyperosmod.detector）
```

## 实现说明

### 配置同步

LSPosed API 102 提供远程 SharedPreferences。应用进程把配置写入自己的私有 SharedPreferences，并在 LSPosed service 连接后镜像到 `hyperosmod_prefs` 组；Hook 进程通过 `XposedInterface#getRemotePreferences()` 读取。

### 第三方主题是怎么放行的

参考 HyperCeiler 新版「允许使用第三方主题 + 恢复本地主题导入」的思路，但实现上不写死混淆方法名和资源 ID：

- **主题商店进程**（`com.android.thememanager`）：`DrmManager.isLegal` 的所有重载在开关打开时直接返回 `DRM_SUCCESS`。主题详情的权限检查（`DrmService#q`）、应用前校验（`ApplyValidateThemeTask`、`ThemeApplyUtils`）、大图标和 MAML 校验最终都走 `isLegal`，一处覆盖全部路径；该进程中的 DRM 只用于主题素材，影响范围可控。
- **系统进程**（`system_server`）：只 Hook `miui.drm.ThemeReceiver#validateTheme`，进入方法时在线程内置位，之后的 `isLegal` 才放行；退出方法立刻清掉。这样开机后的定期主题校验不会把第三方主题判为非法并恢复默认主题，也不会影响其它内容的 DRM 判断。
- **本地导入入口**：Hook `androidx.fragment.app.Fragment#onResume`，只处理 `LocalThemeFragment`。原生「从 SD 卡导入」按钮存在就不干预；如果某个版本把它隐藏了，就按资源名 `me_theme_import_btn_layout` / `import_btn` 还原底部导入栏，并挂上 Fragment 自己的 `OnClickListener`，文件选择、导入、应用流程仍然走官方代码。
- 两个进程里的 Hook 常驻安装，运行时读取 `allow_third_theme`，修改开关不用重启进程；作用域没有勾选 `com.android.thememanager` 时，模块会提示前往 LSPosed 勾选。

### 更新保护为什么放在 `InstallPackageHelper`

`PackageInstallerService#createSession()` 阶段通常还拿不到 APK 的真实包名。`InstallPackageHelper#preparePackage()` 位于 APK 解析之后、真正写入系统之前，此时 `InstallRequest#getName()` 已经是 APK 内的包名，可以准确判断是否是受保护应用的更新，并抛出 Android 原生的 `PrepareFailure` 中止安装。

### 勿扰同步为什么要重新注册观察者

Android 15+ 上官方在 `isSupportZenMode()` 处直接返回 `false`，而 `FitnessApp.onCreate()` 中的 `registerZenListener()` 在模块放行之前就已经被挡掉。因此只 Hook 判断还不够，必须在启动后重新注册一次 `zen_mode` ContentObserver，并主动拉取一次手环规则。

### 电话/SIM 伪装如何覆盖所有卡

- 无参 getter 使用设置中的“默认卡”；
- 带 `subId` 的 getter 通过 `SubscriptionManager.getSlotIndex(subId)` 映射到 SIM 1 / SIM 2；
- `SubscriptionInfo` 对象 getter 通过 `getSimSlotIndex()` 选择对应配置；
- `getPhoneCount()` / `getActiveModemCount()` 返回 2，让目标应用按双卡枚举。

## 已知限制

- 仅针对 HyperOS 3 / Android 16 的类名和方法签名；其他版本未做适配。
- Passkey 修复依赖 DexKit 原生库，当前只打包 **arm64-v8a**。
- 电话/SIM 伪装只能 Hook 常见 `TelephonyManager` / `SubscriptionInfo` API；如果目标应用使用更底层的 Binder/订阅数据库接口，可能读不到伪装值。
- 目标应用必须同时在 LSPosed 作用域和模块的“目标应用”列表中，二者缺一不可。
- 被保护应用仍可通过“先卸载再安装”的方式绕过更新保护（这属于全新安装）。
- 主题色使用 SystemUI 的私有方法；如果 HyperOS 后续修改该方法签名，需要同步调整。
- 更新保护通过系统安装器实现，不会阻止应用商店下载 APK，只会在安装阶段拒绝。
- 勿扰同步依赖小米运动健康自身的类；运动健康版本变化后可能需要更新 Hook。
- 勿扰访问权限由系统校验，模块只能提示和跳转，不能代授。
- FCM 修复依赖 HyperOS 的系统类名和广播参数布局；系统升级后可能需要调整。未集成依赖 GMS 版本的定时器重连修复。
- FCM 目标应用必须同时在 LSPosed 作用域和模块目标列表中。
- 如果 FCM 诊断正常但个别应用仍收不到，需将该应用的电池策略设为“无限制”，必要时开启自启动；模块无法代替这些系统设置。

## 致谢与许可

- 锁屏通知限制、解锁后保留通知、自定义主题色：参考 [HyperCeiler](https://github.com/ReChronoRain/HyperCeiler)（AGPL-3.0）
- 勿扰同步：参考 [MiFitnessAdAway](https://github.com/hao1196561270/MiFitnessAdAway)（AGPL-3.0）
- Passkey 修复与 hiddenapi stubs：来自 [HyperPasskey](https://github.com/Howard20181/HyperPasskey)（GPL-3.0，AGPL-3.0 项目可兼容整合）
- FCM 修复：参考 [fcmfix](https://github.com/kooritea/fcmfix)（GPL-3.0）与 [FCMGuard-HyperOS](https://github.com/ReedGAOOO/FCMGuard-HyperOS)（MIT）

本仓库以 **AGPL-3.0** 发布，详见 [LICENSE](LICENSE) 与 [NOTICE.md](NOTICE.md)。

本项目与小米、HyperOS、LSPosed 官方无隶属关系。使用风险自负。


