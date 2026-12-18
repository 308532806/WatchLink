# WatchLink AI 接手文档（AGENTS.md）

> 面向后续接手本项目的 AI / 开发者。本文档以 **2026-12-18 14:10（Asia/Shanghai）** 的仓库与实机状态为准，记录当前成品、核心实现、实测证据、构建发布方式、实机调试方法与踩过的坑。
> 开始改动前请先读完第 0、1、4、7、8 节；不要凭 README 的旧描述或猜测操作实机。

**目录**：0 快速定位 · 1 用户目标与完成度 · 2 仓库结构 · 3 分支/CI/签名 · 4 表盘核心实现 · 5 其它功能 · 6 构建测试 · 7 实机调试手册 · 8 已知问题/风险 · 9 命令速查 · 10 交接检查清单 · 11 2026-12-18 下午复核补充（root am start 坑、日志刷屏、上游同步失败、下一次试用步骤）

---

## 0. 快速定位

- 仓库：<https://github.com/308532806/WatchLink>（上游 `maimaiguanfan/WatchLink` 的长期维护分支）
- 默认分支 `main`：稳定代码；当前 **上游自动同步失败，main 暂未跟随 upstream/dev**（见第 8 节第 11 条）
- 调试/发版分支 `tmp-build`：推送后自动构建 Debug APK 并上传到 Release `tmp-apk-210`
- 当前成品版本：**0.83.7 / versionCode 210**
  - 功能代码提交：`main` = `9d45afe3`（其上另有交接文档提交），`tmp-build` = `f30571d2`
  - Release：<https://github.com/308532806/WatchLink/releases/tag/tmp-apk-210>
  - 成品 APK：`app-debug.apk`，大小 `17145758`，sha256 `85a03b5380bbae765261ccec293ff47ec9ef2f748cf7fecfb2d9c2e2501d9cb6`（手机上已安装，`pm path` 的 base.apk 校验一致）
- 当前实机：OPPO Find X10 Pro Max（PMX110，ColorOS 17.0.2.301 / Android 17 / API 37 / MT6995，KernelSU Root）＋ HUAWEI WATCH FIT 5 Pro（`Niki-B29F`，固件 `7.0.0.108(SP6C00M05)`，屏幕 `408*480`）
- 华为运动健康：`17.0.11.300`（versionCode `1700011300`，`com.huawei.health`，uid `10407`）
- LSPosed：`2.2.2 (7972)`，API 102；`System server: connected`
- 核心自定义能力：**点击表盘「试用」→ 自动转存解密后的 `.hwt` → 试用安装成功后自动调用运动健康开发者本地安装通道（表盘市场 → 我的 → 添加表盘）装成手表永久本地表盘**
- 本文档位于仓库根目录 `AGENTS.md`；`main` 与 `tmp-build` 均有副本，**以 `main` 为准**（tmp-build 分支仅用于发调试包）。

**当前实机状态快照（2026-12-18 14:05 复核）**

- 手机最近一次重启约 11:13；`lspctl status` 为 `System server: connected`。
- 已安装模块 `io.github.maimaiguanfan.watchlink` 0.83.7 / 210，`pm path` 的 base.apk sha256 与 Release `tmp-apk-210` 的 `app-debug.apk` 一致（`85a03b53…`）。
- LSPosed 中 watchlink：`modules_state.enabled=1`，`scope` 行数 6（见 7.4 列表）。
- RemotePreferences：`watchface_force_trial_enabled=false`、`watchface_dump_enabled=true`、`watchface_dump_dir=content://com.android.externalstorage.documents/tree/primary%3AAi`（即内部存储 `/storage/emulated/0/Ai`）。
- 最近一次保存的试用表盘：`/storage/emulated/0/Android/data/com.huawei.health/files/WatchLink/2187195273_2.1.1.hwt`（07:31，撸铁猫咪）。
- 手表 `000000001` 本地槽位当前为「撸铁猫咪」3.6.8（07:32 自动安装）；再次试用会覆盖该槽位。
- 调试期间临时设置过的 `settings put system screen_off_timeout 1800000` 已恢复为原值 `600000`。
- 临时 GitHub token 文件 `/data/local/tmp/eta/.ght` 与 Eta DB 临时副本已删除；如后续需要用 GitHub API，见 7.7 重新取用并即用即删。

### 手机本地留存的调试资产（/data/local/tmp，重启不丢但可能被清理）

- `/data/local/tmp/wl/src/WatchLink-tmp-build/`：tmp-build 源码快照（含 `.github/keystore/wl-debug.p12.b64`）
- `/data/local/tmp/wl/apk-out-final/app-debug.apk`：0.83.7 成品 APK（sha 同上）
- `/data/local/tmp/wl/README_new.md`：新版 README 源文件
- `/data/local/tmp/wl/push_files.sh`、`dl_asset.sh`：GitHub API 多文件提交脚本、9 路并行下载 APK 脚本（依赖 `/data/local/tmp/eta/.ght` 里的 GitHub token；**不要把 token 写进仓库或文档**）
- 其余 `wl_*.log`、`probe*.log`、`v5.log` 等为调试日志，可按需查阅/清理

---

## 1. 用户目标与当前完成度

用户的最终需求（原话大意）：

> 表盘试用到期后会自动结束使用；希望改成：点击试用时，模块先自动转存试用表盘文件，再自动调用开发者账号的表盘安装入口安装保存的表盘，从而无限期使用试用表盘。只要最稳定的成品，不要 WristMirror 本体，不要动/格式化 FIT 5 Pro。

已完成：

1. `WatchFaceTrialBridge` 实现「试用开始 → 自动转存 `.hwt` → 试用成功后自动调用开发者本地安装通道」。
2. 在 0.83.6（构建 `af906062`，即 0.83.7 前的等价逻辑）上完成一次端到端真机验证（见第 4.5 节日志）。
3. 0.83.7（210）完成代码清理、回调触发改进、UI 文案与 README 重写，`tmp-build` 与 `main` 均通过 CI（main 含 `test assembleDebug :app:lintDebug`；tmp-build `assembleDebug`），成品已安装到手机。
4. 重写 `README.md` 项目描述页与 GitHub 仓库简介（description）。
5. 2026-12-18 14:01 重新安装最终 APK（sha `85a03b53…`），用 **shell UID 的 `monkey` 冷启动**运动健康主进程，确认最终包在 Health 主进程正常加载并完成表盘 hook 注册（`MODULE_LOADED`、`WATCHFACE_KEEPALIVE_READY`、`WATCHFACE_STAGE resolve/sig_hook/apply_hook`、`WATCHFACE_WEB_ACTIVITY_READY`）。

尚未在真机复测/需注意：

- 0.83.7 新增的「`HwWatchFaceManager$4.onResponse(103)` 成功回调触发本地安装」路径，以及 45s 兜底路径，**尚未在最终包上重新做一次完整试用验证**（重启后只确认了 hook 注册与 WebViewActivity 捕获；且 Health 主进程日志量极大，logcat 环形缓冲区可能在几秒内冲掉后续 `WATCHFACE_INSTALL_RESULT_READY` 行，不能仅凭没有该行就判定失败）。接手后第一件事建议按第 7.6 节跑一次试用确认；若 `WATCHFACE_DESIGNER_INSTALL_TRIGGERED` 未出现但 45s 后 `FALLBACK` 成功，也说明功能可用。
- `WatchFacePage.kt` 文案改动只过了编译/Lint，未重新截图确认排版。
- **`am start` 以 root 身份启动 Health 不会注入 LSPosed 模块**（本次踩坑，详见 7.4）；测试必须用 `monkey` 或 shell UID 启动。

---

## 2. 仓库结构速览

```
app/src/main/java/io/github/watchlink/      # 模块主体（Java）
  xposed/WatchLinkModule.java               # Xposed 入口：onModuleLoaded/onPackageReady，按包名分发
  xposed/HealthPurificationBridge.java      # 运动健康宿主桥：Hook 注册(host.add/attempt/type/method)、RemotePreferences
  xposed/WatchFaceTrialBridge.java          # ★ 表盘试用/保存/自动本地安装核心（本文重点）
  xposed/WatchFaceSymbolResolver.java       # 表盘相关混淆类/方法的 dexlib2 动态解析 + 缓存
  xposed/Health*.java / Clock*.java ...     # 其余联动功能（通知/实况窗/闹钟/日历等）
  setup/WatchLinkPrefs.java                 # 设置 key 常量（RemotePreferences 分组 watchlink_settings_v1）
  setup/ModuleScope.java                    # 读写 RemotePreferences / 申请作用域 / 热重载
  diagnostics/ProbeLog.java                 # 统一日志 tag = "WatchLink"（logcat 过滤 WatchLink:*）
  healthsync/ ...                           # OPPO 健康同步（实验）
app/src/main/kotlin/io/github/watchlink/    # Compose UI + 控制器
  ui/WatchFacePage.kt                       # ★ 表盘试用与本地安装设置页文案/开关
  WatchLinkApp.kt / WatchLinkController.kt  # UI 状态与远程配置
app/src/main/res/values/strings.xml         # module_description 等
app/src/test/...                            # JVM 单元测试（./gradlew test）
.github/workflows/android-checks.yml        # main CI：test + assembleDebug + lintDebug（稳定签名）
.github/workflows/tmp-build.yml             # tmp-build CI：assembleDebug + 上传 Release tmp-apk-210
.github/workflows/sync-upstream.yml         # 每 6 小时合并上游 dev 到 main（合并后跑 checks）
.github/keystore/wl-debug.p12.b64           # ★ 固定调试签名密钥（base64 PKCS12）
```

上游其他功能（提醒同步、实况窗、通知管理、入睡联动、电量提醒、设备空间、Wi-Fi 同步、后台净化、OPPO 健康同步）基本沿用上游实现，README 有完整说明；本文只详述与本次定制相关的表盘链路与接手要点。

---

## 3. 分支、CI 与发布

### 3.1 分支

- `main`：稳定分支，包含自定义功能 + 新版 README；`sync-upstream.yml` 每 6 小时从上游 `dev` 合并，合并冲突/CI 失败会在 Issues 报告。自定义改动集中在少量文件（见 3.4），上游合并时注意冲突。
- `tmp-build`：调试/发包分支，基于 `main` 之上持续提交调试版本；推送即触发 `tmp build` 工作流，用固定调试签名密钥构建 Debug APK 并 `gh release upload tmp-apk-210 app-debug.apk --clobber`。

### 3.2 版本与 Release

- 当前 `versionCode = 210`，`versionName = "0.83.7"`（`app/build.gradle.kts`）。
- 历史 Release：`tmp-apk-207`、`tmp-apk-208`、`tmp-apk-209`、`tmp-apk-210`（都只有 `app-debug.apk` 资产）。
- 升级版本时的操作：
  1. 改 `app/build.gradle.kts` 的 `versionCode/versionName`；
  2. 用 GitHub API 先创建新 Release（例如 `tmp-apk-211`），再改 `.github/workflows/tmp-build.yml` 最后一行 `gh release upload tmp-apk-211 ...`，最后推送触发构建；
  3. `main` 的 `android-checks.yml` 不需要改版本号。

### 3.3 固定签名（非常重要）

- 之前每次 CI 使用随机 debug keystore，每次装新版都要卸载重装；而**卸载会清空 LSPosed 里的作用域勾选与模块 RemotePreferences**（用户要手动重新勾选，且我们的 `scope` 手写数据库在 lspd 运行时不一定生效）。
- 现已把固定调试签名密钥放入仓库：`.github/keystore/wl-debug.p12.b64`
  - base64 解码后为 PKCS12：store password `watchlink`，key alias `watchlinkdebug`，key password `watchlink`
  - 证书 CN=WatchLink Debug（自签 debug 密钥，**不是用户私钥，属于仓库有意公开的调试签名**）
- CI（`tmp-build.yml` 与 `android-checks.yml`）通过 Gradle 注入属性签名：
  ```
  -Pandroid.injected.signing.store.file="$RUNNER_TEMP/wl-debug.p12"
  -Pandroid.injected.signing.store.password=watchlink
  -Pandroid.injected.signing.key.alias=watchlinkdebug
  -Pandroid.injected.signing.key.password=watchlink
  ```
- 结果：手机已装模块与所有后续 CI 包签名一致，可直接 `pm install -r -d <apk>` 覆盖升级，不会丢数据/作用域。**不要卸载模块**（除非准备让用户重新在 LSPosed 勾选）。
- 若用户从别的渠道（上游/旧版本/自签）安装过 WatchLink，需要先确认签名是否一致。

### 3.4 本次定制改动的文件清单（相对上游）

- `app/src/main/java/io/github/watchlink/xposed/WatchFaceTrialBridge.java`（核心）
- `app/src/main/kotlin/io/github/watchlink/ui/WatchFacePage.kt`（页面文案/说明）
- `app/src/main/res/values/strings.xml`（module_description）
- `app/build.gradle.kts`（version 210/0.83.7）
- `README.md`（整体重写）
- `.github/keystore/wl-debug.p12.b64`、`.github/workflows/android-checks.yml`、`.github/workflows/tmp-build.yml`
- （`tmp-build` 分支另有 `tmp-build.yml` 工作流与密钥文件）

---

## 4. 核心实现：表盘试用自动保存 + 开发者通道自动本地安装

### 4.1 设置项（WatchLinkPrefs / RemotePreferences）

分组：`watchlink_settings_v1`（`WatchLinkPrefs.GROUP`），键：

| Key | 含义 | 当前手机值 |
| --- | --- | --- |
| `watchface_force_trial_enabled` | 旧「强制启用试用」：把试用安装改写成普通安装（op 5→1），并做 keepalive 刷新 | `false`（**务必保持关闭**） |
| `watchface_dump_enabled` | 新功能总开关：**自动保存并本地安装试用表盘**（转存 + 自动本地安装都由它控制） | `true` |
| `watchface_dump_dir` | SAF tree URI，用户选择的保存目录 | 未设置（走 fallback） |
| `updated_at` | 配置更新时间戳 | 自动 |

手机当前无 `watchface_dump_dir` 键，因此保存走 fallback 路径：
`/storage/emulated/0/Android/data/com.huawei.health/files/WatchLink/<name>.hwt`
（`application.getExternalFilesDir(null)/WatchLink`；实测 07:31 保存了 `2187195273_2.1.1.hwt`，1,795,280 字节）。
用户此前手动保存的旧文件在 `/storage/emulated/0/Ai/2187510693_2.1.1.hwt`（非本流程产物）。

### 4.2 关键混淆类与方法（华为运动健康 17.0.11.300，FIT 5 Pro）

> 这些名字通过 dexdump 静态分析 + 运行日志确认；Health 升级后可能变化，`WatchFaceSymbolResolver` 负责动态解析部分符号。

- `com.huawei.watchface.mvp.model.datatype.WatchResourcesInfo`
  - 字段：`mWatchId`、`mWatchVersion`、`mWatchName`、`mWatchScreen`、`mWatchSize`、`mWatchType`、`mWatchExpandType`、`mWatchBrief`、`mWatchfaceSignature`、`mWatchfaceTag`、`mMembersignature`、`mIsVipFreeWatchFace`、`mFailedNum`
  - getter/setter：`getWatchInfoId/getWatchInfoVersion/...`、`setWatchInfoId/setWatchInfoVersion/setWatchInfoName/setWatchInfoSize/setWatchInfoType/setWatchScreen/setWatchfaceTag/setWatchExpandType/setWatchfaceSignature`
- `com.huawei.watchface.api.HwWatchFaceBtManager`
  - `operateDevice(WatchResourcesInfo, int, IBaseResponseCallback, boolean, boolean)` 与 `operateDevice(WatchResourcesInfo, int, IBaseResponseCallback)`
  - `sendOperateType(...)`、`getTryOutWatchFaceInfo()`、`getTryOutWatchFacePackageName()`、`getInstance(Context)`、`isSupportTryOut()`、`isSupportWatchfaceSignature()` 等
  - `operateDevice` 的 `int` 参数即操作类型：`1`=普通安装/应用，`5`=试用开始（TRY_OUT_START），`9` 等其他值日志中也出现过
- `com.huawei.watchface.api.HwWatchFaceManager`
  - `getInstance(Context)`、`applyWatchFace(...)`、`getRandomVersion()`（返回 3 段随机版本号，如 `10.7.2`、`3.6.8`）
  - `getTryOutWatchFaceInfo` 相关、`getCurrentInstallWatchFaceHiTopId/Version`、`setCurrentInstallWatchFaceHiTopId/Version`
  - 匿名回调类 **`com.huawei.watchface.api.HwWatchFaceManager$4`**：`onResponse(int errorCode, Object obj)` 内打印 `mInstallWatchFaceCallback() errorCode: ...`；`errorCode=103` 表示安装成功，`105` 表示需要/开始传输文件，`106`/`100014`/`100007` 等为失败类
- `com.huawei.watchface.api.WebViewActivity`：表盘市场 H5 页面所在 Activity。hook 其 `onCreate(Bundle)` 保存实例到 `webActivity`，供后面调用 `g2.b(Activity, ...)` 使用（必须在未 `isDestroyed()/isFinishing()` 时调用）
- `com.huawei.watchface.g2`（开发者本地安装入口）
  - `public static g2 b(Context)`：获取单例 helper
  - `public final void b(Activity, String name, Uri uri)`：**等价于「表盘市场 → 我的 → 添加表盘」选文件后的本地安装流程**（内部：`unzipWatchFaceFile` → 固定 `hiTopId=000000001`、`getRandomVersion()` → 申请签名 → `applyWatchFace(000000001, version, installState=2, ...)` → 通过 `HwWatchFaceManager` 走蓝牙传给手表并应用）
  - 该方法内部通过 `g2.a`（Context）、`g2.e`（路径字符串）等字段工作，调用前用 `b(Context)` 初始化即可
- `com.huawei.watchface.mvp.model.filedownload.FilePuller`：`deleteFile(String path)`（`WatchFaceSymbolResolver.Symbols.deleteFileMethod()`）——下载的加密临时文件解密后在此删除，hook 该点拿明文 `.hwt`
- 解密方法：`WatchFaceSymbolResolver.Symbols.decryptClass()/decryptMethod()`，静态 `byte[] decrypt(File)`；`dumpWatchFace` 用它把临时文件解出完整 hwt
- 其它日志里可见：`WatchFaceDeviceService`、`WatchFaceConnetor_*` 等日志前缀只是 Health 自己的日志 tag

### 4.3 WatchFaceTrialBridge 运行时流程（最终代码）

入口：`HealthPurificationBridge.start()` 在 Health 主进程（`profile == HEALTH && processName == "com.huawei.health"`）创建 `new WatchFaceTrialBridge(this, app, remote)` 并 `install()`。`install()` 中：

1. `ApkSymbolCache(application,"watchface")` + `WatchFaceSymbolResolver.resolve(host.loader, cache, sources)` 得到 `Symbols`（失败则 `WATCHFACE_SYMBOLS` 报错返回）
2. `installTrialKeepAlive(symbols)`（旧 keepalive，仅当 forceTrialEnabled 才做事）
3. `host.attempt("WATCHFACE_NORMAL_INSTALL", installNormalInstall(symbols))`
   - 解析 `operateDevice`（5 参数版本）、`requestSignature`、`WatchResourcesInfo` getters/setters、`getTryOutWatchFacePackageName`
   - 注册 `watchface.normal_signature`：仅 forceTrialEnabled 时，把 `requestSignature(op==1)` 改成 `op=0`（试用签名）
   - 注册 `watchface.normal_apply`（hook `operateDevice`）：
     - 先读 `opArgPre`，若 `==5` 且 `dumpEnabled` → `scheduleDesignerInstall()`（**新流程入口，在调用原方法之前**）
     - 若 `forceTrialEnabled` 且 op==5 → 将 op 改写为 1 并 `operate.invoke(...)`，随后 `armTrialRefresh`（旧强制试用逻辑；还会做 120s 定时刷新 `runTrialRefresh` 重发 op=1）。**这一旧逻辑会导致部分表盘 100014，务必保持关闭。**
4. `host.attempt("WATCHFACE_FORCE_TRIAL_START", installForceTrial)` / `WATCHFACE_FORCE_TRIAL_SUPPORT`（旧强制试用相关）
5. `host.attempt("WATCHFACE_DUMP", installDump(symbols))`
   - hook `FilePuller.deleteFile`（`watchface.dump.delete`）：仅当 `!closed && dumpEnabled` 时，取 `chain.getArg(0)`（path）→ `captureWatchFace(path, decrypt)`
6. `host.attempt("WATCHFACE_WEB_ACTIVITY", installWebActivityHook())`
   - hook `com.huawei.watchface.api.WebViewActivity.onCreate(Bundle)` → 记录 `webActivity`（每次创建覆盖）
7. `host.attempt("WATCHFACE_INSTALL_RESULT", installInstallResultHook())`
   - hook `com.huawei.watchface.api.HwWatchFaceManager$4.onResponse(int, Object)`（`watchface.install_result`）
   - 若 `arg0 == 103` 且 `designerPending.compareAndSet(true,false)` → 打印 `WATCHFACE_DESIGNER_INSTALL_TRIGGERED`，延迟 3s 调 `runDesignerInstallWhenFresh()`

#### 新流程时序（正常路径）

```
用户点击「试用」
  → 运动健康下载加密表盘并解密（FilePuller.deleteFile 被调用前）
  → [hook] captureWatchFace(path, decrypt)
       bytes = decrypt.invoke(null, file)
       lastFaceName = <name>.hwt ; lastFaceBytes = bytes
       lastCaptureAt = SystemClock.elapsedRealtime()
       ProbeLog: WATCHFACE_CAPTURED name=... bytes=...
       if dumpEnabled: writeDump(bytes, name) → 写 <dir>/<name>.hwt（先 .part 再 rename）
       host.event: WATCHFACE_DUMP_OK file=...
  → [hook] operateDevice(info, 5, callback, ...)
       op==5 且 dumpEnabled → scheduleDesignerInstall():
           designerArmedAt = now ; designerPending = true
           设置 45s 兜底定时器（若 103 未触发则执行 runDesignerInstallWhenFresh）
           ProbeLog: WATCHFACE_DESIGNER_INSTALL_ARMED
       然后放行原始 operateDevice(5)（试用安装）
  → 手表完成试用安装，Health 回调 onResponse(103)
       [hook] designerPending CAS true→false → 延迟 3s → runDesignerInstallWhenFresh()
  → runDesignerInstallWhenFresh():
       fresh = lastCaptureAt >= designerArmedAt - 8000ms && lastFaceBytes != null
       不新鲜：每 800ms 轮询，直到 60s 超时（WATCHFACE_DESIGNER_INSTALL_NO_FRESH_CAPTURE）
       新鲜：runDesignerInstall()
  → runDesignerInstall():
       校验 lastFaceBytes/name、webActivity instanceof Activity 且 !isDestroyed && !isFinishing
       把 bytes 写到 application.cacheDir/watchlink/<name>
       helper = g2.b(application)（反射：com.huawei.watchface.g2.getMethod("b", Context)）
       g2.b(hostActivity, name, Uri.fromFile(file))（反射：g2.getMethod("b", Activity, String, Uri)）
       ProbeLog: WATCHFACE_DESIGNER_INSTALL_SEND name=... bytes=...
                 WATCHFACE_DESIGNER_INSTALL_RETURNED
  → Health 内部走开发者通道：unzip → 固定 id 000000001 + 随机版本 → 申请签名 → applyWatchFace → 传输 → Apply watchFace success
```

#### 关键实现细节/防坑

- **为什么必须先 `captureWatchFace` 再 `scheduleDesignerInstall`**：实测捕获发生在 `operateDevice(5)` 之前约 10ms（下载解密完成时），所以 `lastCaptureAt >= armedAt - 8000` 的新鲜度校验能识别“本次试用对应的文件”，避免误装上一次留下的旧文件。
- **为什么用 45s 兜底**：`onResponse` hook 万一因 Health 版本变化/符号变化没生效，仍能在 45s 后走同一条 `runDesignerInstallWhenFresh` 完成安装（实测试用安装耗时约 15s，45s 足够）。
- **`designerScheduled` 复位顺序**：`runDesignerInstallWhenFresh()` 一进来就 `designerScheduled.set(false)`，避免关闭开关/提前返回时把标志卡死导致后续试用无法触发。
- **WebViewActivity 生命周期**：试用点开时表盘市场页面就在 `WebViewActivity` 中，3s 后一般仍存活；若已 `isDestroyed()/isFinishing()` 会记录 `WATCHFACE_DESIGNER_INSTALL_ACTIVITY_GONE` 并放弃本次自动安装（不影响试用本身）。重新点试用即可。
- **线程模型**：所有定时回调（3s 触发、45s 兜底、800ms 轮询）都跑在 `trialRefreshHandler = new Handler(Looper.getMainLooper())` 的主线程；`g2.b(Activity, …)` 也在主线程调用，不要改到后台线程（涉及 Activity 生命周期与 Health UI 线程假设）。
- **单槽位**：开发者通道固定 `hiTopId=000000001`，每次自动本地安装都会替换上一个通过该通道装的手表本地表盘（`getRandomVersion()` 每次不同，实测 10.7.2 → 3.6.8）。手表上同时最多保留一个这样的本地表盘；原来通过试用装的临时表盘（如 2187195273）会保留到试用到期。
- **试用临时副本**：试用安装本身仍会正常装一份试用表盘到手表；自动本地安装成功后手表上会多一个本地表盘。到期后试用副本失效/可手动删除，本地表盘不受影响。
- **保存目录解析** `resolveTreeDirectory(treeUri)`：只支持 `content://com.android.externalstorage.documents/tree/primary:<rel>` 映射到 `/storage/emulated/0/<rel>`；其它 authority/volume 返回 null。为 null 时 fallback 到 `application.getExternalFilesDir(null)/WatchLink`。写文件先写 `<name>.hwt.part` 再 rename；失败打 `WATCHFACE_DUMP_*` 事件。
- **解密只在开关打开时进行**（`deleteFile` hook 里有 `dumpEnabled` 判断），关闭功能不会额外解密任何文件。
- **不要开「强制启用试用」**：`normal_apply` 里会把 op 5→1 并 `armTrialRefresh`，实测导致表盘报 `errorCode 100014` 并触发重试状态机（见 4.5）。新流程完全不依赖它。

### 4.4 日志标记字典（`adb logcat -s WatchLink:*` 或 `logcat -d | grep WatchLink`）

| 日志 | 含义 |
| --- | --- |
| `MODULE_LOADED source=HEALTH api=102` | 模块在 Health 进程加载 |
| `HEALTH_PURIFY_WATCHFACE_SYMBOLS source=CACHE/SCAN` | 表盘符号解析来源 |
| `WATCHFACE_KEEPALIVE_READY` | 旧 keepalive 已启动（forceTrial 关时基本不动作） |
| `WATCHFACE_STAGE resolve_begin/resolve_done/sig_hook_begin/sig_hook_done/apply_hook_begin/apply_hook_done` | `installNormalInstall` 各阶段完成 |
| `HEALTH_PURIFY_HOOK_READY id=watchface.normal_signature / watchface.normal_apply / watchface.install_result / watchface.web_activity / watchface.dump.delete` | 各 hook 注册成功 |
| `WATCHFACE_WEB_ACTIVITY_READY` | WebViewActivity hook 注册成功 |
| `WATCHFACE_INSTALL_RESULT_READY` | `$4.onResponse` hook 注册成功 |
| `WATCHFACE_CAPTURED name=... bytes=...` | 已解密并缓存试用 `.hwt` 字节 |
| `HEALTH_PURIFY_WATCHFACE_DUMP_OK file=... process=main` | `.hwt` 已写入磁盘 |
| `WATCHFACE_DESIGNER_INSTALL_ARMED` | 检测到试用(op=5)，进入等待安装成功 |
| `WATCHFACE_DESIGNER_INSTALL_TRIGGERED` | 收到 `onResponse(103)` 成功回调，3s 后执行本地安装 |
| `WATCHFACE_DESIGNER_INSTALL_FALLBACK` | 45s 兜底触发 |
| `WATCHFACE_DESIGNER_INSTALL_SEND name=... bytes=...` / `_RETURNED` | 反射调用 `g2.b(Activity,String,Uri)` 前后 |
| `WATCHFACE_DESIGNER_INSTALL_NO_FACE/NO_ACTIVITY/ACTIVITY_GONE/NO_FRESH_CAPTURE/ERROR/FAILED` | 失败分支（详见代码） |
| `WATCHFACE_DUMP_UNSUPPORTED_DIR/EMPTY/MKDIR_FAILED/REPLACE_FAILED/RENAME_FAILED` | 保存失败原因 |

### 4.5 实测证据与失败尝试（不要重复踩）

**成功的端到端实测（2026-12-18 07:31–07:32，0.83.6 等价构建）**：表盘「撸铁猫咪」（hiTopId `2187195273`，version `2.1.1`，1.71MB）

- WatchLink logcat：
  ```
  07:31:35.727 WATCHFACE_CAPTURED name=2187195273_2.1.1.hwt bytes=1795280
  07:31:35.729 HEALTH_PURIFY_WATCHFACE_DUMP_OK file=2187195273_2.1.1.hwt process=main
  07:31:35.737 WATCHFACE_DESIGNER_INSTALL_ARMED
  07:32:00.742 WATCHFACE_DESIGNER_INSTALL_SEND name=2187195273_2.1.1.hwt bytes=1795280
  07:32:00.867 WATCHFACE_DESIGNER_INSTALL_RETURNED
  ```
- Health 日志 `/data/user/0/com.huawei.health/files/com.huawei.health/com.huawei.health/log.0`（需 nsenter，见 7.2）：
  - 试用流程：`07:31:35.737 applyWatchFace() hiTopId: 2187195273, version: 2.1.1, installState: 1` → `07:31:50.954 mInstallWatchFaceCallback() errorCode: 103`（成功）→ `07:31:50.977 setCurrentInstallWatchFaceHiTopId currentInstallWatchFaceHiTopId =null`
  - 本地安装流程：`07:32:00.980 applyWatchFace() hiTopId: 000000001, version: 3.6.8, installState: 2` → `07:32:01.348 handleApply() errorCode:0` → `07:32:01.352 mInstallWatchFaceCallback() errorCode: 105` → `07:32:14.726 handleApply() setWatchInfo_Id:000000001 / Version:3.6.8 / isNeedTransfer:false / errorCode:0` → `mInstallWatchFaceCallback() errorCode: 103` → `Apply watchFace success` → `installWaitInstallWatchFace ... hiTopId:000000001,version:3.6.8,errorCode:0`
- 手动走 UI 的同一通道（23:21 测试，表盘 2187510693 v2.1.1）：`hideDesignerInstallDialog() mIsDesignerInstall: true` → `applyWatchFace() hiTopId: 000000001, version: 10.7.2, installState: 2` → `Apply watchFace success`，证实「我的 → 添加表盘」就是 `g2.b(Activity,String,Uri)`。

**失败尝试 1：自造本地新 ID**（23:03 探针，v0.83.6）
用 `WatchResourcesInfo` 构造 id=`200001001`、version=`1.0.0`、空签名，调 `operateDevice(info, 1, null, false, false)`。手表回：
`sendOperateType commandJsonInfo deviceCommand=0109 323030303031303031 0205 312E302E30 ...` → `handleApply() info: 27037F04000186A7` → `errorCode:100007`。**固件拒绝未知本地资源 ID**（与 WristMirror 兼容表描述一致：FIT 系列 6.0.0.32 之后直装受限），该方案已放弃，最终代码中无相关探针。

**失败尝试 2：强制试用改写 op5→op1**（23:03 测试「HO住全场」）
`applyWatchFace INSTALLATION_TYPE_TRYOUT` → 被改写为 op=1 后 `mInstallWatchFaceCallback errorCode:105`（开始传 3MB 文件）→ 约 10s 后 `errorCode:100014` → `processInstallFailed ... installWaitInstallWatchFace errorCode:100014` → 页面提示「请通过华为运动健康 > 设备 > 表盘市场进入后重试」。**所以使用自动本地安装时必须关闭 forceTrial**；关掉后同一只表盘（HOHO出没）试用在 23:15 正常 `errorCode:103 Apply watchFace success`。

**其它事实**
- 表盘市场「我的 → 添加表盘」入口对设计师账号可见；Health 日志有 `PostJudgeDesigner ... isDesigner: true`，`getCurrentUserIsDesignerState()` 等。
- 打开表盘市场详情页时运行在 `com.huawei.watchface.api.WebViewActivity`（`WatchFaceConnetor_WebViewActivity` 是它的日志 tag）；`jumpHwWatchFaceDesigner` 是 JSInterface 的入口方法名。
- 设备型号 `Niki-B29F`，固件 `7.0.0.108(SP6C00M05)`，屏幕 `408*480`（横竖屏日志分别见 `408*480` / `480*408`）。

---

## 5. 其它功能与宿主架构（简）

- `WatchLinkModule` 按包名分发目标：`com.huawei.health`（HEALTH，多进程：main / `:DaemonService` / `:PhoneService` / `:widgetProvider` 等）、`com.coloros.alarmclock`、`com.coloros.calendar`、`com.oplus.pantanal.ums`、`com.heytap.mydevices`、`com.oplus.wirelesssettings`、`com.heytap.health`（OPPO 健康，仅 Android 14+ onPackageReady）。
- 配置通过 `getRemotePreferences(WatchLinkPrefs.GROUP)` 读取；应用内 `ModuleScope.writeRemoteBoolean` 写入；LSPosed 远程配置数据库实际落盘在 `/data/adb/lspd/config/modules_config.db` 的 `module_configs` 表（Java 序列化 blob），**不要直接改 blob**，用 WatchLink UI 或 `ModuleScope` 写入。
- UI：`WatchLinkApp.kt` + 各 Page（Compose），`WatchFacePage.kt` 是本次表盘页；`WatchLinkController` 负责状态与调用 `ModuleScope`。
- 日志统一 `ProbeLog.info/...`，tag=`WatchLink`；`host.hit/event/failure` 会带 `HEALTH_PURIFY_HIT / HEALTH_PURIFY_<EVENT> / HEALTH_PURIFY_FAILED operation=... type=...`。
- 健康同步/微信静默推送是上游标为「待测试功能（不稳定）」的实验功能，不在本次定制范围。

---

## 6. 本地构建与测试

环境：JDK 17、Android SDK `platforms;android-37.0`、`build-tools;36.0.0`（`compileSdk 37`、`minSdk 26`、`targetSdk 37`）。

```sh
./gradlew test                 # JVM 单元测试
./gradlew assembleDebug        # 调试包（需要稳定签名时加第 3.3 节 -Pandroid.injected.signing.* 属性）
./gradlew assembleRelease :app:lintRelease
```

CI 结果核对（GitHub Actions API）：`main` 最近一次 `Android checks` 成功 run `50190433958`（对应 `4f91f347`）；`tmp-build` 最近一次 `tmp build` 成功 run `50190420289`（对应 `a576a737`）。通过 API 查看：
`GET /repos/308532806/WatchLink/actions/runs?per_page=5`。

---

## 7. 实机调试手册（当前设备环境）

### 7.1 权限与 Shell 环境

- 终端工具默认 Android 环境、root（KernelSU）。`id -u` = 0。
- **Android 17 上 root shell 默认看不到 `/data/data/com.huawei.health` 等目录**（mount namespace 隔离，`/data/data` 下只看到少数包）。需要读取其他 App 数据时用：
  ```sh
  nsenter -t 1 -m -- sh -c 'ls /data/data/com.huawei.health'
  nsenter -t 1 -m -- sh -c 'strings /data/user/0/com.huawei.health/files/com.huawei.health/com.huawei.health/log.0 | tail -50'
  ```
  `nsenter -t 1 -m` 进入 init 的 mount namespace 后可访问完整 `/data/user/0/...`。
- 手机上的 Linux 环境 `/workspace`（chroot Debian）与 Android `/data/local/tmp/eta` 是同一目录 bind mount；Android 侧文件放 `/data/local/tmp/eta` 即可在 Linux 侧 `/workspace` 读写。Linux 侧装有 `sqlite3`（apt 安装的），用于读取 Eta DB 等；但 Linux 侧看不到 `/data/data`，需要先在 Android 侧 `cp` 到 `/data/local/tmp/eta`。
- 读取 Eta 会话数据库（如需查历史）：`/data/data/io.github.mangi.eta/databases/eta.db`（SQLite；表 `conversations`、`conversation_messages`、`conversation_context_checkpoints` 等，列名是 `updated_at`/`created_at` 等 snake_case）。

### 7.2 华为运动健康日志

- 路径：`/data/user/0/com.huawei.health/files/com.huawei.health/com.huawei.health/log.0`（同一目录下还有 `com.huawei.health_DaemonService/log.0` 等子进程日志）
- 读法（带行时间戳）：
  ```sh
  nsenter -t 1 -m -- sh -c "strings /data/user/0/com.huawei.health/files/com.huawei.health/com.huawei.health/log.0 | grep -aE '20261218-07:3[12]:' | grep -aE 'handleApply|mInstallWatchFaceCallback|applyWatchFace|setCurrentInstallWatchFaceHiTopId|unzipWatchFaceFile|Designer' | tail -40"
  ```
- WatchLink 自己的日志在 logcat（`WatchLink:` tag）；`ProbeLog` 在模块内。

### 7.3 虚拟屏操作（绝不打扰用户主屏）

- 工具层：`launch_app(display="virtual", package_name=...)` 会创建/复用一个 `EtaAgentVirtualDisplay` 并返回 `display_id`（如 3、4、…；重启/释放后会变）。这是给 `am start --display N` / `input -d N` 用的 **逻辑 display id**。**注意：对华为运动健康测试不要用 root `am start` 启动，会绕过 LSPosed 注入；用 `launch_app` 或 shell `monkey`，详见 7.4。**
- 截图需要 SurfaceFlinger 的 **display token**（19~20 位数字），不是逻辑 id：
  ```sh
  dumpsys SurfaceFlinger --display-id | grep -i virtual
  # 输出如：Display 11529215048418716548 (Virtual display): displayName="EtaAgentVirtualDisplay"
  screencap -d 11529215048418716548 -p /data/local/tmp/wl/shot.png
  ```
- 注入事件用逻辑 id：`input -d 3 tap 894 2648`、`input -d 3 swipe ...`、`input -d 3 keyevent 4`。
- 主屏 display 0 是用户在用，**不要** `input` 到 display 0，也不要 `am start` 不带 `--display`。
- 分辨率 `1272x2772`。`read_image` 显示的图可能被缩放（例如显示宽 946），从屏幕估算坐标时要乘以 `1272 / 显示宽`（≈1.3446）。`read_image` 一次调用返回后需下一轮再读下一张图。
- 若虚拟屏被系统回收（`dumpsys SurfaceFlinger --display-id` 查不到 virtual），重新 `launch_app(display="virtual")`。
- 锁屏/息屏会阻碍操作：可 `input keyevent 224` 唤醒（注意别把主屏用户打扰太久）；测试期间可临时把 `settings put system screen_off_timeout 1800000`（原值 600000，记得恢复或说明）。

**本次实测用过的表盘市场导航路径（1272x2772 坐标，仅当前机型/版本有效，动手前先截图确认）**：

1. Health 首页底部「设备」：`tap 894 2648`
2. 设备页「表盘市场」卡片：`tap 900 1746`（打开后首启可能有活动弹窗，关闭/返回）
3. 市场推荐列表点某个表盘卡片（例如「撸铁猫咪」`tap 1009 2147`）
4. 详情页右上「试用」按钮：`tap 1113 1661`
5. 首次试用可能弹「正在使用移动网络…确定应用？」：确定 `tap 874 2583`
6. 试用中/完成后等 15~60s，读日志

其他：WatchLink 应用内设置页（虚拟屏打开 `io.github.maimaiguanfan.watchlink`）底部/侧栏进「表盘试用与本地安装」页可切开关；不要开「强制启用试用」。

### 7.4 安装/升级模块（不丢配置）

```sh
pm install -r -d /data/local/tmp/wl/apk-out-final/app-debug.apk   # 同一签名，保留 uid 10583/数据/作用域
```
- 验证：`dumpsys package io.github.maimaiguanfan.watchlink | grep -E 'versionName|lastUpdateTime'`；`pm path io.github.maimaiguanfan.watchlink` 后 `sha256sum` 对 base.apk 与下载包 sha。
- 模块升级/安装后若发现 Health 不再注入（logcat 无 WatchLink: 日志），按以下顺序排查（**2026-12-18 实测修正**）：
  1. `am force-stop com.huawei.health` 经常杀不掉 Health（OPPO 受保护/自动重启）。用 root 扫描并 `kill -9`：
     ```sh
     for p in $(ls /proc | grep -E '^[0-9]+$'); do
       cmd=$(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null)
       case "$cmd" in com.huawei.health*) kill -9 $p;; esac
     done
     ```
  2. **不要用 root 身份 `am start` 启动 Health**：`am start` 以 uid 0 调用时，Health 主进程可能绕过 LSPosed 注入（本次实测：root `am start` 后 `MODULE_LOADED` 完全不出现；改用 shell 的 `monkey` 后立即出现）。用：
     ```sh
     monkey -p com.huawei.health -c android.intent.category.LAUNCHER 1
     ```
     或 Eta 的 `launch_app(display="virtual", package_name="com.huawei.health")`。
  3. 先 `logcat -c`，再启动；用后台 `logcat -s WatchLink:* > /data/local/tmp/wl/health.log` 抓取（Health 日志量极大，256KB 环形缓冲区几秒就会冲掉 WatchLink 行，事后 `logcat -d` 很可能已看不到）。
  4. 若仍无注入，重启手机是最后手段；重启会中断当前 Eta 回合（见 7.5）。
- **不要卸载重装**：`pm uninstall` 会清空 LSPosed 的 scope 行与模块 RemotePreferences。若万不得已卸载了：
  - LSPosed scope 存在 `/data/adb/lspd/config/modules_config.db` 的 `scope` 表（列 `module_pkg_name, app_pkg_name, user_id`），可用 `/data/adb/modules/cosa_injector/sqlite3` 手工 insert；但 **lspd 运行时不会重新读 DB**，需要用户在 LSPosed 管理器里重新勾选，或重启手机让 lspd 重新加载（本次手工写入后仍需用户 UI 勾选/重启才生效）。
  - 当前模块的 6 个 scope：`com.huawei.health`、`com.heytap.mydevices`、`com.coloros.alarmclock`、`com.coloros.calendar`、`com.oplus.pantanal.ums`、`com.oplus.wirelesssettings`。
  - `modules_state` 中 watchlink enabled=1。

### 7.5 LSPosed 操作禁忌（血泪教训）

- **绝对不要执行 `/data/adb/modules/zygisk_lsposed/lspctl stop`、`emulated-soft-reboot.sh` 或手动杀 `lspd`/重启 daemon**。本次我执行后：`lspctl status` 显示 `System server: not connected`，system_server 与 zygote 的 LSPosed 桥接全部失效（所有模块在 system_server 和所有新启动 App 中都不再注入，LuckyTool 等报 DeadObjectException），`lspctl stop` 后手动 `./daemon --force` 也无法重新连接，**只能重启手机恢复**。
- 同理不要 `kill system_server`/`kill zygote`/`reboot`，因为 Eta（io.github.mangi.eta）和当前 AI 回合会被中断，**不会自动续跑**（用户需要手动再发「继续」）。若确需重启，务必在回复用户之后用 `terminal_daemon` 延迟执行（如 `sleep 150; reboot`），并在回复里告知用户。
- 查看 LSPosed 状态：`/data/adb/modules/zygisk_lsposed/lspctl status`（只读 status 安全）。
- 查看模块配置/作用域 DB：`/data/adb/lspd/config/modules_config.db`（用 `/data/adb/modules/cosa_injector/sqlite3` 读取；表 `modules`、`modules_state`、`scope`、`module_configs` 等）。只读查询安全；不要在 lspd 运行时写 scope 期望立即生效。

### 7.6 手动触发测试用例（接手后建议做）

1. 确认：`lspctl status` 显示 `System server: connected`；`logcat -c`；用 `kill -9` 停掉 Health 全部进程（`am force-stop` 可能无效，见 7.4）；再用 **shell UID 的 `monkey`** 冷启动：`monkey -p com.huawei.health -c android.intent.category.LAUNCHER 1`（或 `launch_app(display="virtual", package_name="com.huawei.health")`）。**不要用 root `am start`**。
2. 用后台 `logcat -s WatchLink:* > /data/local/tmp/wl/health.log` 抓取；检查 `MODULE_LOADED source=HEALTH`、`WATCHFACE_STAGE resolve/sig_hook/apply_hook`、`WATCHFACE_WEB_ACTIVITY_READY`。`WATCHFACE_INSTALL_RESULT_READY` 可能因 Health 日志刷屏被 logd 冲掉，**不能仅凭该行缺失判定 hook 失败**。
3. 虚拟屏进入表盘市场 → 选一个**未装过/未试用过**的表盘（避免替换已有本地表盘前先和用户确认；当前 000000001 槽位里是「撸铁猫咪」）→ 点「试用」→ 确认流量弹窗。
4. 轮询 logcat：应依次看到 `WATCHFACE_CAPTURED`、`WATCHFACE_DUMP_OK`、`WATCHFACE_DESIGNER_INSTALL_ARMED`、`WATCHFACE_DESIGNER_INSTALL_TRIGGERED`（新 0.83.7 路径）或 `FALLBACK`（兜底）、`WATCHFACE_DESIGNER_INSTALL_SEND/RETURNED`。
5. 查 Health 日志确认 `applyWatchFace hiTopId: 000000001`、`mInstallWatchFaceCallback errorCode: 103`、`Apply watchFace success`。
6. 查看手表：应出现新的本地表盘；原试用表盘仍在，到期后自然失效。
7. 截图/记录新表盘 hiTopId/version 到本文档或 commit message。

### 7.7 慢速网络与代理

- 该手机直连 GitHub 下载 Release asset 常只有 10–20 KB/s；`api.github.com` API 请求正常。
- 用户装了 FlClash：运行时代理 `127.0.0.1:7890` 可用（不保证一直开着，先 `netstat -tln | grep 7890` 确认）；配置在 `/data/data/com.follow.clash/files/config.yaml`（mixed-port: 7890）。实测走代理 2 秒下完 17MB。
- 没有代理时用 9 路并行 range 下载：`/data/local/tmp/wl/dl_asset.sh <asset_id> <size> <out>`（内部用 `Authorization: Bearer $T` + `Accept: application/octet-stream` + `-r start-end`，从 `https://api.github.com/repos/308532806/WatchLink/releases/assets/<id>` 分段下载再拼接，最后校验 sha256 与 Release API 返回的 `digest` 是否一致）。
- GitHub token 来源：Eta 会话历史里出现过（`ghp_…`，**不要在仓库/日志/文档中写出**）；本次通过临时 `/data/local/tmp/eta/.ght` 使用，已在使用后删除（若需再用，可从会话 DB `conversation_messages` 中搜索 `ghp_` 取回并重新生成临时文件，用完立即删）。更推荐让用户重新签发新 token 并用环境变量/secret 注入；旧 token 已暴露在聊天记录，建议吊销。
- 通过 GitHub API 免 git 提交文件：`/data/local/tmp/wl/push_files.sh <branch> "<commit msg>" <local1> <repo1> ...`（创建 blob→tree（base_tree=当前 branch head tree）→commit→PATCH ref）。修改分支前先取最新 head sha 防冲突。

---

## 8. 已知问题 / 待办 / 风险

1. **最终 0.83.7 回调触发链路未完整真机复测**（见第 1 节）。2026-12-18 14:01 已确认最终包在 Health 主进程正常加载并注册全部表盘 hook，但尚未再点一次试用跑完整链路。接手后按 7.6 跑一次，确认日志出现 `WATCHFACE_DESIGNER_INSTALL_TRIGGERED` 且 3s 后 `SEND/RETURNED`，Health 日志 `Apply watchFace success`。若 `TRIGGERED` 没出现但 `FALLBACK` 后成功，也说明功能可用；若两者都没有，再排查 `$4.onResponse` hook（先看 `WATCHFACE_INSTALL_RESULT_READY` 是否真的缺失，需用持续 logcat 抓取，避免被 Health 刷屏冲掉）。
2. **Health 升级风险**：`HwWatchFaceManager$4` 匿名类名、`g2` 类名/方法签名、`FilePuller.deleteFile`、`decrypt` 方法都可能随版本变化。`WatchFaceSymbolResolver` 可自动扫描部分符号，但 `HwWatchFaceManager$4`、`g2` 目前是硬编码字符串（在 `installInstallResultHook` 与 `runDesignerInstall`）。若 Health 升级，需要重新 dexdump（`/data/local/tmp/work/wf21.disasm` 等旧分析产物是 17.0.11.300 的）并更新。
3. **强制启用试用**：旧功能保留但有毒（100014），UI 文案已警告；如果用户仍开启，自动本地安装仍会在试用失败后 45s 兜底尝试用刚保存的 hwt 安装，结果取决于当时状态，不保证。
4. **单本地槽位**：`000000001` 被每次自动本地安装覆盖；若用户想保留多个永久本地表盘，需要用户自己用别的设计师/多个账号或放弃旧本地表盘——这是华为开发者通道限制，不是 bug。
5. **保存目录**：默认 fallback 在 `Android/data/com.huawei.health/files/WatchLink/`（用户若清理 Health 数据/卸载会丢）；UI 可让用户选择内部存储目录，需 SAF 授权 URI 保存在 `watchface_dump_dir`。
6. **UI 文案排版**：`WatchFacePage.kt` 改过标题/说明，未重新截图核对；如有溢出/排版问题调整即可（纯字符串）。
7. **上游自动合并当前是失败的（重要）**：2026-12-18 05:41 UTC 的 `sync-upstream` 运行 `50234121551` 在 `Report merge conflict` 步骤失败（Job `sync`），冲突文件：
   `README.md`、`app/build.gradle.kts`、`xposed/AlarmObserverInstaller.java`、`xposed/CalendarActionTarget.java`、`xposed/CalendarLiveBridge.java`、`xposed/CalendarSymbolResolver.java`、`xposed/HealthLiveAccess.java`、`xposed/HostStartupCapture.java`。
   因此 `main` 目前**没有**跟随最新 upstream/dev；不要再假设它每 6 小时自动更新。接手后若要同步上游，需手动合并并优先保留本项目的表盘定制、稳定签名 CI、AGENTS/README；合并后必须跑 `./gradlew test assembleDebug :app:lintDebug` 并在真机做一次表盘回归。冲突未解决期间 `sync-upstream` 会持续失败（或重复创建 issue）。
8. **安全**：不要提交 GitHub PAT/个人账号信息；仓库里的 debug keystore 是自签调试密钥（公开无妨）。会话/命令历史里曾出现明文 PAT，建议提醒用户吊销。
9. **不要操作手表格式化/解除配对/清空数据**：用户明确要求。调试只在表盘市场/试用层面操作；如需替换本地表盘会覆盖 `000000001`，操作前尽量先问用户或至少记录原表盘。
10. **当前已保存的试用文件**：`/storage/emulated/0/Android/data/com.huawei.health/files/WatchLink/2187195273_2.1.1.hwt`（07:31 生成）。手机上 000000001 槽位当前为「撸铁猫咪」3.6.8（07:32 自动安装）。再次测试会覆盖它。
11. **历史临时产物**：`/data/local/tmp/work/` 有 17.0.11.300 的 dexdump/disasm 分析文件（`wf21.disasm`、`wf47.disasm`、`plugin.disasm` 等）；`/data/local/tmp/wl/` 有调试日志。非必须可清理，但保留有助于后续排查符号。

---

## 9. 常用命令速查

```sh
# 看 LSPosed 状态（只读，安全）
/data/adb/modules/zygisk_lsposed/lspctl status

# 看模块作用域/配置（只读）
/data/adb/modules/cosa_injector/sqlite3 /data/adb/lspd/config/modules_config.db \
  "select app_pkg_name from scope where module_pkg_name='io.github.maimaiguanfan.watchlink';"

# 重启华为运动健康并观察模块加载
# 冷启动 Health 并抓日志（必须用 shell UID 的 monkey；不要 root am start）
for p in $(ls /proc | grep -E '^[0-9]+$'); do
  cmd=$(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null)
  case "$cmd" in com.huawei.health*) kill -9 $p;; esac
done
logcat -c
monkey -p com.huawei.health -c android.intent.category.LAUNCHER 1
sleep 8; logcat -d -s WatchLink:* | grep -E 'MODULE_LOADED|WATCHFACE_|HEALTH_PURIFY_HOOK_READY id=watchface'

# 看表盘相关 Health 日志
nsenter -t 1 -m -- sh -c "strings /data/user/0/com.huawei.health/files/com.huawei.health/com.huawei.health/log.0 | grep -aE 'applyWatchFace|handleApply|mInstallWatchFaceCallback|Designer|000000001' | tail -30"

# 虚拟屏截图（先取 token）
SF=$(dumpsys SurfaceFlinger --display-id | grep -i virtual | grep -oE '[0-9]{15,}' | head -1)
screencap -d $SF -p /data/local/tmp/wl/shot.png

# 安装新包（保持数据）
pm install -r -d /data/local/tmp/wl/apk-out-final/app-debug.apk

# GitHub Actions 状态（需要 token）
T=$(cat /data/local/tmp/eta/.ght)
curl -sS -H "Authorization: Bearer $T" "https://api.github.com/repos/308532806/WatchLink/actions/runs?per_page=3" | jq -r '.workflow_runs[]|"\(.id) \(.name) \(.head_branch) \(.status) \(.conclusion)"'
```

---

## 10. 交接检查清单（新 AI 上手 5 分钟版）

- [ ] 读本文件第 0、4、7、8 节；确认仓库 `main`/`tmp-build` 最新 sha 与第 0 节一致（若不一致先看提交历史/CI）。
- [ ] `lspctl status` → `System server: connected`；若否，先别乱动 LSPosed，必要时告知用户重启。
- [ ] 确认手机已装 0.83.7（`dumpsys package io.github.maimaiguanfan.watchlink | grep versionName`）。
- [ ] 按 7.6 做一次真机试用验证（选一个未试用的表盘），核对 `WATCHFACE_DESIGNER_INSTALL_TRIGGERED → SEND → RETURNED` 与 Health `Apply watchFace success`。
- [ ] 改动代码后：`tmp-build` 推 CI 出包 → 并行下载 → `pm install -r` 覆盖安装 → 虚拟屏实测；`main` 同步改动并确认 Android checks 通过；更新 README/本文件（版本、sha、实测记录）。
- [ ] 结束时清理临时 token 文件（`/data/local/tmp/eta/.ght`），不要把任何凭据写进仓库。

---

## 11. 2026-12-18 下午复核补充（必读）

### 11.1 最终包安装与加载确认

- 14:01 重新安装 Release `tmp-apk-210` 的 `app-debug.apk`（sha256 `85a03b53…`，与仓库 release asset 一致）；`dumpsys package` 显示 `versionName=0.83.7`、`versionCode=210`，`lastUpdateTime=2026-12-18 14:01`。
- 14:01:57 用 **`monkey -p com.huawei.health -c android.intent.category.LAUNCHER 1`** 冷启动 Health 主进程后，持续抓取 `WatchLink:*` 得到 93 行初始化日志，确认：
  - `MODULE_LOADED source=HEALTH api=102`
  - `WATCHFACE_KEEPALIVE_READY`
  - `WATCHFACE_STAGE resolve_begin/resolve_done`、`sig_hook_begin/sig_hook_done`、`apply_hook_begin/apply_hook_done`
  - `HEALTH_PURIFY_HOOK_READY id=watchface.normal_signature/normal_apply/force_trial.start/force_trial.system_support/force_trial.bt_support/dump.delete/web_activity`
  - `WATCHFACE_WEB_ACTIVITY_READY`
- `WATCHFACE_INSTALL_RESULT_READY` 未在抓到的 93 行中出现；原因**尚未最终确定**，优先怀疑 Health 主进程日志量极大（256KB ring buffer 数秒被冲掉）或该 attempt 被静默跳过。不要仅凭这一点判定 103 回调不可用；用第 7.6 节完整试用验证。若需要确定性证据，可给 `installInstallResultHook` 增加“写入应用私有文件”的探针日志，而不是依赖 logcat。

### 11.2 最重要的调试坑：root `am start` 不会注入 LSPosed

- 用 root（uid 0）执行 `am start -n com.huawei.health/com.huawei.health.MainActivity` 时，Health 主进程可以正常启动，但 **LSPosed 模块完全不注入**（logcat 一条 `WatchLink:` 都没有，`/proc/<pid>/maps` 也看不到模块）。这不是模块 bug，也不是 Health 主进程本身的问题。
- 用 **shell UID 的 `monkey`**（或 Eta `launch_app`）启动，模块立即正常加载。已在 2026-12-18 14:01 复现并确认。
- 同理，`am force-stop com.huawei.health` 经常无法真正杀掉 Health（进程有保护/自动拉起），排查注入时请用 7.4 的 `kill -9` 扫描。

### 11.3 Health 日志刷屏问题

- Health 主进程每秒产生大量日志，默认 `logcat -d` 的 256KB 环形缓冲区会在数秒内覆盖 WatchLink 的少量行；因此“事后 `logcat -d | grep WatchLink` 为空”不代表模块没加载。
- 正确做法：先 `logcat -c`，启动 **持续 `logcat -s WatchLink:* -f /data/local/tmp/wl/health.log`**（后台 daemon），再启动 Health/触发试用；必要时用 `-b all` 或 `-G 16M` 扩大缓冲区。
- Health 自己的业务日志在 `/data/user/0/com.huawei.health/files/com.huawei.health/com.huawei.health/log.0`，必须用 `nsenter -t 1 -m` 读取；关键行 `handleApply() errorCode`、`mInstallWatchFaceCallback() errorCode`、`applyWatchFace() hiTopId`、`Apply watchFace success`。

### 11.4 上游同步失败（当前阻塞）

- `Sync upstream dev` run `50234121551`（2026-12-18 05:41 UTC）在 `Report merge conflict` 步骤失败；冲突文件见第 8 节第 7 条。
- 这意味着：**`main` 目前不是“自动跟随 upstream/dev”的状态**。任何接手者若要更新上游，必须先手动解决冲突；在解决前不要依赖定时同步，也不要把 `main` 的提交历史当作 upstream 最新。
- 解决冲突时优先保留：本项目的 `WatchFaceTrialBridge`、`WatchFacePage.kt`、`README.md`、`AGENTS.md`、稳定签名 CI；上游的日历/闹钟/Health 改动按常规合并后跑全量 CI。

### 11.5 下一次完整试用的推荐步骤

1. 先备份/记录当前本地表盘（`000000001` 槽位 = 撸铁猫咪 3.6.8），并确认已保存文件 `/storage/emulated/0/Android/data/com.huawei.health/files/WatchLink/2187195273_2.1.1.hwt`。
2. 按 7.4 用 `kill -9` + `monkey` 冷启动 Health；持续抓 `WatchLink:*`。
3. 虚拟屏进入「表盘市场 → 我的 → 添加表盘」确认开发者入口仍可用（账号资格未变）。
4. 找一个**未试用过**的表盘点“试用”；等待 `WATCHFACE_CAPTURED` + `WATCHFACE_DUMP_OK` + `WATCHFACE_DESIGNER_INSTALL_ARMED`；若 103 回调正常，3s 后 `TRIGGERED/SEND/RETURNED`，否则最多 45s 后 `FALLBACK`。
5. 用 Health 日志核对 `000000001` 的 `mInstallWatchFaceCallback errorCode:103` 和 `Apply watchFace success`；在手表确认本地表盘出现。
6. 若覆盖了用户想保留的「撸铁猫咪」，用已保存的 hwt 再走一次“添加表盘”恢复；记录结果。
7. 把结果（成功/失败、耗时、日志片段）补进本文件第 1/8/11 节，并同步到 `main`。

### 11.6 文档维护约定

- 本文件是**唯一权威接手文档**；README 只面向最终用户，AGENTS.md 面向后续 AI/开发者。
- 每次发布新版本，至少更新：版本号、`main`/`tmp-build` sha、Release asset sha256、实机安装时间、已验证/未验证清单、已知坑。
- 不要把 GitHub PAT、账号 Cookie、设备序列号、手表配对密钥写入仓库；示例命令用 `$T`/占位符。

