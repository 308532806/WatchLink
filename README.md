# WatchLink

[![Release](https://img.shields.io/github/v/release/308532806/WatchLink?label=Release&color=10b981)](https://github.com/308532806/WatchLink/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Xposed API](https://img.shields.io/badge/LSPosed%20API-101%20%2F%20102-6366f1)](https://github.com/libxposed/api)
[![System](https://img.shields.io/badge/ColorOS-17%20(API%2037)-059669)](https://github.com/308532806/WatchLink)
[![Upstream](https://img.shields.io/badge/Upstream-maimaiguanfan%2FWatchLink-64748b)](https://github.com/maimaiguanfan/WatchLink)

面向 **ColorOS 17（OPPO / 一加 / realme）↔ 华为手表** 的轻量、零后台 LSPosed 联动模块。  
本仓库为 [maimaiguanfan/WatchLink](https://github.com/maimaiguanfan/WatchLink) 的长期维护增强分支，持续自动同步上游 `dev` 更新，并针对 **ColorOS 17** 与 **华为手表** 补齐通话音频切换、表盘试用保存与本地库、轻盈版界面及深度低功耗优化。

> **最新版本**：前往 [GitHub Releases](https://github.com/308532806/WatchLink/releases/latest) 下载 R8 精简签名正式版 APK（约 `2.2 MB`）。  
> **维护与调试文档**：开发架构、实机验证记录与调试规范见 [AGENTS.md](AGENTS.md)。

---

## 本分支核心增强

在上游完整联动能力的基础上，本分支新增并持续维护以下 5 项核心能力与工程优化：

1. **ColorOS 17 第三方手表通话音频切换**
   - 修复 ColorOS 17 系统通话界面仅允许 OPPO 自家手表切换通话音频的限制，恢复华为等第三方蓝牙手表的通话音频路由切换按钮。
   - 仅注入系统通话界面（`com.android.incallui`），拦截 `OplusPhoneUtils.isSupportWatchSwitch` 放行已连接的蓝牙免提手表；**不 Hook `system_server`、无需重启手机、零后台线程/定时任务**，并完整保留来电默认听筒接听逻辑。（自 v0.84.3 起，额外在华为运动健康 `:PhoneService` 中将 `incomingCallMessageExtendToHex` 附加的 HFP 连接设备数 TLV 归零，解决耳机+手表双连时无法切换通话音频的问题。）
   - **划卡保留手表连接**：拦截 ColorOS 划卡清理对华为运动健康 `:PhoneService` / `:DaemonService` 的强杀，需在 LSPosed 勾选「系统框架」并重启生效。
2. **表盘试用自动保存、本地表盘库与极速安装**
   - 点击表盘市场「试用」即自动转存解密后的完整 `.hwt` 文件，支持通过华为运动健康原生开发者通道自动安装为永久本地表盘，并提供**极速安装**模式。
   - 内置可视化**本地表盘库**，支持 64 项 LRU 缩略图缓存、高清预览弹窗、自定义保存目录与惰性 Hook 挂载（关闭开关时零注入开销）。
3. **「森屿翠绿 · 轻盈版」界面升级**
   - 在完整保留 Miuix / [COUI](https://github.com/suqi8/coui) 双风格、深色模式与预测性返回手势的基础上，统一重构卡片层级、首页状态 Hero 卡与语义化状态徽章，同时将 UI 改动收敛在主题层以最大化兼容上游同步。
4. **深度低功耗与系统负担优化**
   - 通知同步清理轮询升级为自适应降频（稳态 `5s → 120s`），稳态 `:PhoneService` 后台唤醒次数较上游固定轮询降低约 **96%**。
   - 实况窗空闲早退、桌面组件 `300s` 低频轮询、反射句柄缓存、启动日志合并精简；手动热重载自动跳过已最新且处于冻结态的 `com.android.incallui`，消除无谓等待超时。
5. **上游自动同步与 R8 精简签名发布**
   - `sync-upstream.yml` 每 6 小时自动拉取上游 `dev` 并在通过单元测试、构建与 Lint 检查后推送 `main`；核心状态管理尽量贴合上游结构，降低自动合并冲突概率。
   - `release-apk.yml` 在打 `v*` 标签或手动触发时自动产出 R8 混淆压缩的签名正式版 APK（约 `2.2 MB`，较 Debug 构建缩小约 **86%**，无调试服务与冗余日志负载）。

---

## 核心功能总览

### 1. 通话音频切换（ColorOS 17 增强）

- **解锁手表通话切换**：通话过程中点击系统通话界面的音频切换按钮，可在听筒、扬声器与华为手表蓝牙音频（HFP / mSBC）之间自由切换。
- **按需生效、零侵入**：仅作用于 `com.android.incallui`，不修改蓝牙协议栈与 `Telecom` 服务；首次勾选作用域并开启开关后，强行停止一次「通话界面」或等待系统自然重建进程即可生效。

### 2. 表盘试用、本地表盘库与极速安装

在 WatchLink 的「表盘试用与保存」页面开启 **「自动保存并本地安装试用表盘」** 后，在华为运动健康表盘市场对支持试用的表盘点击「试用」，模块会自动完成以下流程：

1. 在试用表盘下载完成、临时文件清理前，调用运动健康原生解密流程将 `.hwt` 转存至指定目录（默认 `Android/data/com.huawei.health/files/WatchLink/`，推荐改选 `Download/WatchLink`）。
2. 监听试用安装成功回调（`errorCode = 103`）后，自动调起运动健康原生开发者本地安装通道（固定本地槽位 `hiTopId = 000000001`），将表盘安装为手表上的永久本地表盘，不受原试用到期影响。
3. 支持在内置「本地表盘库」中浏览缩略图、点击查看大图预览，并一键复装已保存的 `.hwt` 表盘。

**使用条件与注意事项**
- 自动本地安装需当前登录的华为账号具备 **表盘设计师（开发者）资格**（「表盘市场 → 我的」可见「添加表盘」入口）；普通账号仍可自动保存 `.hwt`。
- 开发者通道为单一固定本地槽位，每次安装会替换上一个本地表盘；模块不篡改 `.hwt` 内容或伪造签名。
- 使用自动本地安装时，请保持 **「强制启用试用」关闭**（开启后部分表盘会因改写安装类型返回 `100014` 导致试用失败）。

### 3. 提醒同步

- **手机闹钟**：系统时钟响铃时通过华为运动健康原生强提醒协议推送至手表，支持表端停止或延后反控手机，手机端停止也会同步关闭表端提醒。
- **倒计时**：支持手表实况窗实时显示进度与预计结束时间，到期触发强提醒并支持双端停止，可将表端「延后」映射为按原时长「再次计时」。
- **日历强提醒**：同步系统日历开启「强提醒」的日程与待办，支持表端停止或延后 5 分钟（已适配 `17.9.0` 新布局并向下兼容 `17.6.x`）。

### 4. 实况窗与游戏闪回

- **流体云与实况通知**：将取餐码、外卖配送、打车、地图导航、航班/高铁、快递取件码、电影票与排号进度同步至支持实况窗的华为手表，静默更新并按需同步应用图标；优先保留 UMS 原始标题、正文与短窗字段。
- **游戏闪回**：独立同步游戏复活与起飞倒计时，支持自定义提前 `0–300` 秒震动提醒，游戏前台静默期间自动放行。

### 5. 通知管理

- **手表静默推送**：支持手机免打扰、手机静默通知、禅定空间/专注模式、游戏前台 4 项独立开关，命中规则时普通通知静默送达手表不震动。
- **连发防轰炸**：自定义冷却间隔（`1–300` 秒，默认 `10` 秒），窗口内同一应用仅首条震动，后续普通通知自动静默。
- **通知同步清理**：手机划掉、清空或应用撤回通知时，同步清理手表对应通知。
- **短时断连暂存**：手表短暂断连时在内存中暂存 1 分钟内最多 5 条去重通知，重连同一台手表后仅最新 1 条非静默通知震动，其余静默补发。

### 6. 入睡联动

- 联动手表实时入睡/醒来监测，提供 4 项独立开关：入睡自动开启手机免打扰、醒来自动退出免打扰、入睡暂停媒体播放、入睡停止短视频与直播（支持内置常见平台及自定义包名，停止后返回桌面并自动息屏）。

### 7. 充电与电量提醒

- **手机提醒手表**：支持 `100%` 充满及 ColorOS 自定义充电上限（`80% / 85% / 90% / 95%`，自动排除智能充电暂缓与游戏旁路供电），以及 `1%–80%` 低电量提醒（默认 `20%`）。
- **手表提醒手机**：支持 `60%–100%` 充电提醒（默认 `100%`）与 `1%–80%` 低电量提醒（默认 `20%`）。

### 8. 设备空间与 Wi-Fi 同步

- **ColorOS 设备空间**：将华为手表接入设备空间、桌面卡片与控制中心手表磁贴，展示同配色高清图标、连接状态、实时电量与充电样式；点击可打开原生面板并提供快捷入口。
- **Wi-Fi 同步**：支持手机连入新网络时免 Root 自动下发手表，以及按需通过临时 Root 在内存中批量导入已保存网络（不展示、不落盘明文密码）。

### 9. 运动健康后台净化

提供 4 项分组开关（默认关闭，支持一键全开），全开后不影响手表连接、通知与模块联动，可将运动健康后台内存压至约 `170–280 MB`：
- **释放闲置主进程**：主进程后台空闲且无活跃运动/服务时自动释放。
- **退后台彻底净化**：切后台、锁屏或划卡后仅保留 `:PhoneService` 与 `:DaemonService`（进行手机运动记录、固件升级或文件传输时请保持前台）。
- **关闭监控与启动冗余**：停用性能与 ANR 监控、诊断日志上传，跳过广告预加载、海外推送、WebView 预热及自动更新检查。
- **精简后台周期任务**：暂停手机计步、运动三环提醒与闲置小组件任务，支持自定义后台云同步（默认 `6` 小时）与账号刷新（默认 `1` 小时）间隔（`1–168` 小时）。

### 10. 实验性功能（可在「状态与诊断」按需开启）

- **微信静默推送**：解决手表登录微信后静默消息仍震动的问题，仅接管需静默消息，普通消息与来电沿用原通道。
- **健康数据同步（OPPO 健康）**：将华为运动健康中的日常活动、心率、血氧、压力、睡眠、HRV、运动轨迹、体重、皮温/体温与 ECG 波形同步至 OPPO 健康（适配基线 `6.11.11`），支持独立控制是否允许同步至 OPPO 云。

---

## 运行要求与实机适配

- **系统**：**ColorOS 17**（OPPO / 一加 / realme），ColorOS 16 请自行测试
- **框架**：支持 Modern Xposed **API 101 / 102** 的 LSPosed 框架
- **验证基准**：OPPO Find X10 Pro Max（`PMX110`，ColorOS 17 / Android 17）+ HUAWEI WATCH FIT 5 Pro（`Niki-B29F`，固件 `7.0.0.108`）

| 宿主应用 | 包名 | 实机适配版本 | 对应功能 |
| --- | --- | --- | --- |
| 华为运动健康 | `com.huawei.health` | `17.0.11.300` | 表端通信、通知、电量、入睡联动、后台净化、表盘试用保存与本地安装 |
| 通话界面 | `com.android.incallui` | `17.8.15` | ColorOS 17 第三方蓝牙手表通话音频切换（可选） |
| 系统时钟 | `com.coloros.alarmclock` | `17.9.2` | 手机闹钟、倒计时双向同步 |
| 系统日历 | `com.coloros.calendar` | `17.9.0` | 日程与待办强提醒同步 |
| 智慧服务 UMS | `com.oplus.pantanal.ums` | `17.26.6` | ColorOS 流体云与游戏闪回同步 |
| 设备空间 | `com.heytap.mydevices` | `17.25.30` | 设备空间卡片、桌面卡片与控制中心手表磁贴 |
| 无线设置 | `com.oplus.wirelesssettings` | `17.8.5` | 新连 Wi-Fi 免 Root 自动同步 |
| OPPO 健康 | `com.heytap.health` | `6.11.11` | 健康数据导入与原生页面展示（可选） |

---

## 快速开始

1. 从 [Releases](https://github.com/308532806/WatchLink/releases/latest) 下载并安装 WatchLink（包名 `io.github.maimaiguanfan.watchlink`）。
   - 覆盖升级请使用直接覆盖安装（如 `adb install -r` / `pm install -r`），**切勿先卸载**，以免丢失 LSPosed 作用域与模块配置。
2. 在 LSPosed 管理器中启用模块，勾选 **华为运动健康** 及按需勾选其他宿主作用域（亦可在应用内「状态与诊断」页一键申请）。
3. 首次勾选作用域后重启已勾选的宿主应用；后续版本更新支持 API 102 自动/手动热重载（闹钟响铃期间自动延后保护）。
4. 打开 WatchLink 按需开启功能；全部开关默认关闭，配置通过 `RemotePreferences` 持久化，设置完成后直接关闭应用即可，模块**零后台驻留**。

---

## 工作原理

```text
ColorOS 宿主（时钟 / 日历 / 智慧服务 / 无线设置 / 设备空间）
   ▲                                           │
   │  包名与 UID 校验点对点广播（无 WatchLink 后台） │
   │                                           ▼
华为运动健康（:DaemonService / :PhoneService）
   │  读取 LSPosed RemotePreferences 配置
   │  进程内直调原生协议（强提醒 · 实况窗 · 静默通知 · 电量 · Wi-Fi）
   ▼
华为手表 ◄── 双向实时联动（停止/延后 · 睡眠状态 · 实时电量）

独立通话音频通道（com.android.incallui）
   └─ 仅在点击通话音频切换时校验蓝牙 HFP 手表并放行路由按钮（零后台、零系统重启）

表盘试用与本地安装流程（com.huawei.health 主进程）
   点击试用 → 原生解密 .hwt → 自动转存至本地目录
                           → 试用安装成功(103) → 开发者通道本地安装(hiTopId 000000001)
                           → 手表 Apply watchFace success → 永久本地表盘
```

---

## 自动化工作流与本地构建

本仓库配置了三套 GitHub Actions 工作流：
- `sync-upstream.yml`：每 6 小时检查上游 `maimaiguanfan/WatchLink` `dev` 分支，自动合并并在测试、构建、Lint 全通过后推送 `main`；若存在冲突则在 Issues 中自动提醒。
- `android-checks.yml`：每次推送或 PR 自动执行单元测试、Debug APK 构建与 Android Lint。
- `release-apk.yml`：推送 `v*` 标签或手动触发时，构建 R8 混淆精简签名正式版 APK 并自动发布至 GitHub Releases。

### 本地构建命令

环境要求：JDK 17、Android SDK（`compileSdk = 37`、`minSdk = 26`、`targetSdk = 37`）。

```sh
# 运行全部 JVM 单元测试
./gradlew test

# 构建 Debug APK
./gradlew assembleDebug

# 使用现有签名配置构建 R8 精简 Release APK
./gradlew assembleRelease -PwatchlinkUseExistingSigner=true

# 运行 Android Lint 检查
./gradlew :app:lintDebug
```

---

## 鸣谢

排名不分先后，感谢以下项目与社区开发者提供的技术参考、工具支持与灵感：

- **上游项目**：[maimaiguanfan/WatchLink](https://github.com/maimaiguanfan/WatchLink)
- **开发规范参考**：[hujiayucc/LSPosed-Mod-Dev.skill](https://github.com/hujiayucc/LSPosed-Mod-Dev.skill)
- **酷安社区**：[@虫纸先生爱吃菜](https://www.coolapk.com/u/2513938)、[@Myfyfy](https://www.coolapk.com/u/501644)
- **HookUtils**（wwlwwlwwl）：强制启用试用与表盘保存功能参考
- **WristMirror**（Escosis）：本地 `.hwt` 安装协议与开发者通道行为参考

### 开源组件

- [libxposed/api](https://github.com/libxposed/api) & [libxposed/service](https://github.com/libxposed/service)（Modern Xposed API 102）
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）
- [suqi8/coui](https://github.com/suqi8/coui)
- [smali-dexlib2](https://github.com/google/smali)（BSD-3-Clause）

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。
