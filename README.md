# WatchLink

[![Release](https://img.shields.io/github/v/release/308532806/WatchLink?label=Release&color=10b981)](https://github.com/308532806/WatchLink/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Xposed API](https://img.shields.io/badge/LSPosed%20API-101%20%2F%20102-6366f1)](https://github.com/libxposed/api)
[![System](https://img.shields.io/badge/ColorOS-17%20(API%2037)-059669)](https://github.com/308532806/WatchLink)
[![Upstream](https://img.shields.io/badge/Upstream-maimaiguanfan%2FWatchLink-64748b)](https://github.com/maimaiguanfan/WatchLink)

面向 **ColorOS 17（OPPO / 一加 / realme）↔ 华为手表** 的轻量、零后台 LSPosed 联动模块。

> **项目来源说明**：本项目基于开源模块 [**maimaiguanfan/WatchLink**](https://github.com/maimaiguanfan/WatchLink)（GPL-3.0）二次开发与长期维护，保留上游全部核心联动能力，并通过 GitHub Actions 每 6 小时自动同步上游 `dev` 分支更新。  
> **最新版本**：前往 [GitHub Releases](https://github.com/308532806/WatchLink/releases/latest) 下载 R8 精简签名正式版 APK（约 `2.2 MB`）。  
> **维护与调试文档**：开发架构、实机验证记录与调试规范见 [AGENTS.md](AGENTS.md)。

## 与原项目（maimaiguanfan/WatchLink）的区别

在上游完整功能的基础上，本分支重点针对 **ColorOS 17 实机兼容性**、**华为手表高频痛点功能** 与 **待机省电表现** 做了增强与重构：

| 维度 | 原项目（`maimaiguanfan/WatchLink`） | 本分支（`308532806/WatchLink`） |
| --- | --- | --- |
| **ColorOS 17 宿主适配** | 面向常规版本基线 | 实机跟进 ColorOS 17 新版宿主：适配系统时钟 `17.14.0` 倒计时内联响铃（`timer-v3`）、加固智慧服务 `17.30.0` 流体云与外卖实况窗解析（`instanceId` 兜底与大载荷原生 `byte[]` 支持） |
| **通话音频切换** | 无 | 解锁 ColorOS 17 系统通话界面对华为等第三方蓝牙手表的音频切换按钮，并在运动健康侧修复「耳机 + 手表」双连时 HFP 切换受限问题 |
| **划卡保留手表连接** | 无 | 新增 `Athena` 划卡保活桥接，拦截 ColorOS 17 多任务划卡对运动健康 `:PhoneService` / `:DaemonService` 的强杀（零后台线程，挂载后自动卸载临时 Hook） |
| **表盘试用与本地库** | 无 | 点击「试用」自动解密转存 `.hwt`，支持通过华为原生开发者通道自动安装为永久本地表盘（含极速安装）与内置可视化本地表盘库 |
| **后台唤醒与省电优化** | 标准轮询与刷新策略 | 实况窗空闲免 5 分钟跨进程刷新与空快照写盘；通知移除稳态轮询降频至 `10 分钟` 并加 `5s→60s` 异常退避；净化小组件巡检降为 `30 分钟`；OPPO 健康 15 分钟同步定时器按需启停；启动/重连手表电量 BLE 查询去重 |
| **诊断导出与界面体验** | 常规分享导出与原版主题 | 改用 Android 原生 SAF 文件选择器导出脱敏诊断日志；新增「森屿翠绿 · 轻盈版」主题层级优化；热重载自动跳过冻结态通话界面 |
| **构建与分发** | 常规构建 | 自动化 R8 混淆精简签名 Release 发布（约 `2.2 MB`），并每 6 小时自动同步上游 `dev` 与 CI 校验 |

## 本分支新增能力详解

### 1. ColorOS 17 第三方手表通话音频切换
- 修复 ColorOS 17 系统通话界面仅允许 OPPO 自家手表切换通话音频的限制，恢复听筒、扬声器与华为手表蓝牙音频（HFP / mSBC）之间的自由切换。
- 仅注入系统通话界面（`com.android.incallui`），拦截 `OplusPhoneUtils.isSupportWatchSwitch` 放行已连接的蓝牙免提手表；**不修改 `system_server`、无需重启手机、零后台线程/定时任务**，完整保留来电默认听筒接听逻辑。
- 在华为运动健康 `:PhoneService` 中将 `incomingCallMessageExtendToHex` 附加的 HFP 连接设备数 TLV 归零，解决耳机与手表双连时无法切换通话音频的问题。

### 2. ColorOS 17 划卡保留手表连接
- 通过 `SystemAthenaSwipeKeepAliveBridge` 拦截 ColorOS 17 `Athena.apk` 划卡清理对华为运动健康 `:PhoneService` / `:DaemonService` 的强杀，避免划卡后手表断连。
- 仅需在 LSPosed 勾选「系统框架」并重启一次即可生效；初始化完成后自动卸载 7 个临时 ClassLoader Hook，运行期零定时任务、零额外唤醒。

### 3. 表盘试用自动保存、本地表盘库与极速安装
在 WatchLink 的「表盘试用与保存」页面开启 **「自动保存并本地安装试用表盘」** 后，在华为运动健康表盘市场对支持试用的表盘点击「试用」，模块会自动完成以下流程：
1. 在试用表盘下载完成、临时文件清理前，调用运动健康原生解密流程将 `.hwt` 转存至指定目录（默认 `Android/data/com.huawei.health/files/WatchLink/`，推荐改选 `Download/WatchLink`）。
2. 监听试用安装成功回调（`errorCode = 103`）后，自动调起运动健康原生开发者本地安装通道（固定本地槽位 `hiTopId = 000000001`），将表盘安装为永久本地表盘（支持**极速安装**模式）。
3. 内置可视化**本地表盘库**，支持 64 项 LRU 缩略图缓存、高清预览弹窗、自定义保存目录与一键复装；关闭功能开关时惰性挂载零注入开销。

**使用条件与注意事项**
- 自动本地安装需当前登录的华为账号具备 **表盘设计师（开发者）资格**（「表盘市场 → 我的」可见「添加表盘」入口）；普通账号仍可自动保存 `.hwt`。
- 开发者通道为单一固定本地槽位，每次安装会替换上一个本地表盘；模块不篡改 `.hwt` 内容或伪造签名。
- 使用自动本地安装时，请保持 **「强制启用试用」关闭**（开启后部分表盘会因改写安装类型返回 `100014` 导致试用失败）。

### 4. 深度省电与后台低唤醒优化
- **实况窗空闲免唤醒**：无活跃或待清理实况窗时跳过 5 分钟周期性跨进程刷新，不再唤醒 `:PhoneService` / `:DaemonService` / 智慧服务 UMS，也不再写空快照日志；开机、手表重连与实时推送保持完整。
- **通知移除降频与退避**：稳态轮询由 `2 分钟` 调至 `10 分钟`（目标有效期同步调至 `15 分钟`），并在目标目录短暂不可用时启用 `5s → 10s → 20s → 40s → 60s` 指数退避，同时保留 1 秒幂等补发以维持手表端删除成功率。
- **按需启停与低频巡检**：净化模式下的桌面小组件检查由 `5 分钟` 降为 `30 分钟`；OPPO 健康 15 分钟同步定时器改为仅在开启同步时启动、关闭即取消；启动与重连阶段的 BLE 手表电量查询增加防抖去重。

### 5. 诊断日志与界面体验
- **原生 SAF 日志导出**：使用 Android 原生系统目录选择器保存脱敏诊断日志（`.txt`），不再依赖第三方应用转发，并具备 Activity 生命周期与异常兜底。
- **「森屿翠绿 · 轻盈版」界面**：在保留 Miuix / [COUI](https://github.com/suqi8/coui) 双风格、深色模式与预测性返回手势的前提下，统一优化卡片层级、首页状态 Hero 卡与语义化状态徽章，改动收敛在主题层以兼容上游同步。

## 完整核心功能总览（继承自上游并持续适配）

- **提醒双向同步**：手机闹钟、倒计时（含实况窗进度、到期强提醒与双端停止/再计时）与系统日历强提醒双向联动。
- **实况窗与游戏闪回**：同步流体云与实况通知（取餐码、外卖配送、打车、地图导航、航班/高铁、快递取件码、电影票、排号进度等）至支持实况窗的华为手表；独立支持游戏复活/起飞倒计时提前 `0–300` 秒震动提醒。
- **通知管理**：手机免打扰 / 静默通知 / 专注模式 / 游戏前台 4 项独立静默规则；自定义 `1–300` 秒连发防轰炸；手机清除通知同步清理手表；短时断连内存暂存（1 分钟内最多 5 条去重通知）。
- **入睡联动**：联动手表实时入睡/醒来状态，支持自动开关免打扰、暂停媒体播放、停止短视频/直播并返回桌面息屏。
- **双向充电与电量提醒**：手机充满（含 ColorOS `80%–95%` 充电上限，自动排除智能充电暂缓与游戏旁路供电）及低电量提醒手表；手表充电与低电量提醒手机。
- **ColorOS 设备空间与 Wi-Fi 同步**：接入设备空间、桌面卡片与控制中心手表磁贴（同配色高清图标、实时电量与充电样式）；新连 Wi-Fi 免 Root 自动下发手表，支持按需临时 Root 内存批量导入（不明文落盘密码）。
- **运动健康后台净化**：4 项分组开关（释放闲置主进程、退后台彻底净化、关闭监控与启动冗余、精简后台周期任务），全开后可将运动健康后台内存压至约 `170–280 MB`。
- **实验性功能**：微信静默推送接管；华为运动健康数据同步至 OPPO 健康（日常活动、心率、血氧、压力、睡眠、HRV、运动轨迹、体重、皮温/体温、ECG 波形）。

## 运行要求与实机适配

- **系统**：**ColorOS 17**（OPPO / 一加 / realme），ColorOS 16 请自行测试
- **框架**：支持 Modern Xposed **API 101 / 102** 的 LSPosed 框架
- **验证基准**：OPPO Find X10 Pro Max（`PMX110`，ColorOS 17 / Android 17）+ HUAWEI WATCH FIT 5 Pro（`Niki-B29F`，固件 `7.0.0.108`）

| 宿主应用 | 包名 | 实机适配版本 | 对应功能 |
| --- | --- | --- | --- |
| 华为运动健康 | `com.huawei.health` | `17.0.11.300` | 表端通信、通知、电量、入睡联动、后台净化、表盘试用保存与本地安装 |
| 系统框架 | `android` | ColorOS 17 (API 37) | 划卡保留华为运动健康手表连接（可选，需重启） |
| 通话界面 | `com.android.incallui` | `17.8.15` | ColorOS 17 第三方蓝牙手表通话音频切换（可选） |
| 系统时钟 | `com.coloros.alarmclock` | `17.14.0` | 手机闹钟、倒计时双向同步（已适配倒计时内联响铃） |
| 系统日历 | `com.coloros.calendar` | `17.12.10` | 日程与待办强提醒同步 |
| 智慧服务 UMS | `com.oplus.pantanal.ums` | `17.30.0` | ColorOS 流体云、外卖实况窗与游戏闪回同步 |
| 设备空间 | `com.heytap.mydevices` | `17.25.30` | 设备空间卡片、桌面卡片与控制中心手表磁贴 |
| 无线设置 | `com.oplus.wirelesssettings` | `17.8.5` | 新连 Wi-Fi 免 Root 自动同步 |
| OPPO 健康 | `com.heytap.health` | `6.11.11` | 健康数据导入与原生页面展示（可选） |

## 快速开始

1. 从 [Releases](https://github.com/308532806/WatchLink/releases/latest) 下载并安装 WatchLink（包名 `io.github.maimaiguanfan.watchlink`）。
   - 升级时请直接覆盖安装（如 `adb install -r` / `pm install -r`），**切勿先卸载**，以免丢失 LSPosed 作用域与模块配置。
2. 在 LSPosed 管理器中启用模块，勾选 **华为运动健康** 及按需勾选其他宿主作用域（亦可在应用内「状态与诊断」页一键申请）。
3. 首次勾选作用域后重启已勾选的宿主应用（勾选「系统框架」时需重启手机）；后续版本更新支持 API 102 自动/手动热重载（闹钟响铃期间自动延后保护）。
4. 打开 WatchLink 按需开启功能；全部开关默认关闭，配置通过 `RemotePreferences` 持久化，设置完成后直接关闭应用即可，模块**零后台驻留**。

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

独立系统与通话增强
   ├─ 通话界面（com.android.incallui）：仅在点击音频切换时校验蓝牙 HFP 手表并放行路由按钮
   └─ 系统框架（Athena）：仅拦截多任务划卡对运动健康核心守护进程的强杀，零后台轮询

表盘试用与本地安装流程（com.huawei.health 主进程）
   点击试用 → 原生解密 .hwt → 自动转存至本地目录
                           → 试用安装成功(103) → 开发者通道本地安装(hiTopId 000000001)
                           → 手表 Apply watchFace success → 永久本地表盘
```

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

## 鸣谢

排名不分先后，感谢以下项目与社区开发者提供的技术参考、工具支持与灵感：

- **上游原项目**：[maimaiguanfan/WatchLink](https://github.com/maimaiguanfan/WatchLink)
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
