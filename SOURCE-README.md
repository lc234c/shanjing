# 闪净（Shanjing）· 源码说明

开屏广告跳过工具。基于 [gkd-kit/gkd](https://github.com/gkd-kit/gkd) 二次开发，
以 **GPL-3.0-only** 分发。

- 包名：`app.shanjing`（与官方 GKD 不同，可以共存）
- 当前版本：1.8.2i（versionCode 93）
- 签名证书 SHA-256：`9e019ec8e1d0ce2cc5b476feadc7e838c68a4e069447aed66d83b616a83db1f1`

面向用户的完整介绍见 [README.md](./README.md) 与 [docs/index.html](./docs/index.html)；
本文件只说明源码构成、与上游的差异和构建方式。

## 这是什么

一个只做一件事的工具：**跳过应用开屏广告**。不推送、不埋点、不上传数据，所有规则与记录只存在本机。

闪净自有三路识别引擎，加两条自有辅助模块，全部共用一个点击出口：

```
无障碍事件 ─┬─→ 闪净一词（词捕 KeywordSense · 词表 + 系统文本索引）
            ├─→ 闪净一指（明鉴 SjMatcher · 自有证据分级匹配 + 独立存储）
            │        └─→ 视觉证据（1.8.2 · 找图 / 找色 / OCR，节点树全未命中时兜底）
            └─→ GKD 引擎（订阅 / 本地手写规则）
                        │
                        ▼
              SkipDispatcher（唯一点击出口 · 跨通道去重）

旁路：手势连点（1.8.1i · 纯坐标回放，独立存储，不进三路统计）
```

第一条是闪净自有的**词捕引擎（KeywordSense）**：主体只读无障碍语义树，不联网，
认按钮上的字、也认倒计时秒数的递减（5→4，1.4.9 新增的强确认信号），
并按每个应用的开屏习惯自适应（无广告的降频省电，广告来得晚的延长等待）。
1.8.2d 起在事件链上并列挂一层**词捕 OCR 兜底**（`app/shanjing/keyword/SjKeywordOcrFallback.kt`），
不改词捕引擎内部：仅当语义树全未命中、处于开屏窗口、用户已开视觉识别总开关 +
闪净一词页「OCR 兜底」分闸（`keywordOcrEnabled`，默认开、旧配置零迁移）+ 单应用「视觉证据」且已导入模型时，
才懒抓一帧识别静态动作词（跳过 / 关闭广告 / skip），不做倒计时确认；视觉总闸默认关故整体**默认关闭**。
第二条是闪净自有的**明鉴引擎（SjMatcher）**：指法采集、存储、触发自成一套，不依赖 GKD 引擎与订阅体系；
1.8.2 起在明鉴下挂一条**视觉证据通道**（`app/shanjing/vision/`），
节点树全未命中时才抓一帧屏幕做像素比对，**默认关闭**；模板小块通过无障碍悬浮球
（`SjVisionPickerOverlay`）在目标 App 画面上框选，整屏底图只在内存处理。
1.8.2e 起全 App 授权入口统一为首页「连接 → 连接与授权」（`WorkModePage`）：
页内「点击方式（工作模式）」走上游特权服务、决定怎么点；「视觉取帧」（含跟随、手动通道与常驻 shell）
受视觉识别总开关门禁、仅在开启时显示，走闪净自有通道、决定怎么取画面；两组底层各管各的。
1.8.2f 起取帧默认「跟随点击方式」（`channelFollowMode = true`，旧配置零迁移即生效）：点击无障碍→无障碍取帧、
点击自动化→自有 `SjShizukuUserService` 取帧；手动指定 MediaProjection / Shizuku / Root / 强制无障碍即退出跟随，
可一键恢复；失效降级回无障碍时同步关闭跟随避免反复失败。Shizuku 授权只在这一页出现一次，取帧侧为只读共用状态。
原「视觉识别与特权通道」页拆为「视觉识别」（参数 / OCR 模型 / 诊断，只显示通道状态）。
1.8.2g 起统一术语：设置页总闸与参数页叫「视觉识别」，指法卡片、应用策略与诊断叫「视觉证据」
（覆盖找图 / 找色 / OCR 文字 / 词捕 OCR 兜底），应用策略的「视觉证据」明确为一指与词捕兜底共用的
应用级抓屏允许开关，状态行只回答应用级允许不允许，不再标注「明鉴子路」。
第三条复用上游 **GKD 引擎**——规则是数据（选择器表达式），引擎负责解析执行。

（1.4.8 移除了第三条「闪净一角 / 角探 CornerSense」：它靠角落几何认关闭图标，误点率高，得不偿失。）

## 与上游 GKD 的差异

本仓库共 47 个源文件带有「闪净 —— 基于 gkd-kit/gkd 修改」头注释，按功能归类如下。
路径相对 `gkd-app/src/`，`commonMain` / `androidMain` / `jvmMain` 按实际源集区分。

| 位置 | 改动 |
|---|---|
| `androidMain/.../keyword/KeywordSkipEngine.kt` | **新增**：词捕引擎核心。词捕用系统文本索引找「跳过」；含整页否决、倒计时递减确认（1.4.9）、时间闸、点后复查，以及按应用开屏习惯（SplashHabit）自适应的补探窗口。 |
| `commonMain/.../keyword/` | **新增**：词表与激活（`KeywordActivation` / `KeywordSubscription`）、诊断数据结构（`SkipDiag`），平台侧诊断落盘（`AndroidDiagStore`）。 |
| `androidMain/.../matching/SkipDispatcher.kt`、`CrossRuleDedup.kt` | **新增**：多通道唯一点击出口；跨通道去重（700ms / 90px / 同界面），同通道零等待。 |
| `commonMain/.../sjrule/` + 平台实现 | **新增**：自有明鉴匹配体系。`SjMatcher` 为证据分级匹配器（强/弱身份 + 几何），另有 `SjRuleSpec` / `SjRuleCodec` / `SjPickQuality` / `SjCapture` / `SjPickerLauncher` 等；1.8.0m 清理了早期「一指写进本地订阅」时期的 `SjRuleCompiler` / `SjRuleStore` / `SjSeedRules`，手写规则组读写改由 `commonMain/.../rule/LocalHandGroups.kt` 承担。 |
| `commonMain` + `androidMain` 下 `app/shanjing/finger/` | **新增**：明鉴运行时与存储（约 2140 行）——指法分组、任务组状态机、1.8.0o 性能三层（预分组 / 120ms 节流 / 同帧共享取树）、1.8.0r 息屏停机与手势在途等待、1.8.0p 未中合并节流、`SjGroupRunLog` 任务组执行历史落盘。 |
| `commonMain` + `androidMain` 下 `app/shanjing/gesture/` | **新增（1.8.1i）**：手势连点，纯坐标回放，约 3300 行。独立文件 `shanjing-gestures.json`，悬浮面板布点 / 录制回放，与三路识别完全隔离；不做随机漂移与隐藏 API 调用。 |
| `commonMain` + `androidMain` 下 `app/shanjing/vision/` | **新增（1.8.2a/b）**：视觉证据通道，约 3500 行（含 190 行 JVM 单测）。`SjPixelMatch` 纯 Kotlin 找图（两级 ZNCC + 积分图 + NMS + 九宫格锚点）与 HSV 找色（色相环绕）；`SjOcrPostProcess` 为 DBNet 后处理 / CTC 解码 / 透视裁剪 / 归一化；`SjOcrEngine` 走 Paddle-Lite det+rec（cls 可选）；`SjFrameProvider` / `SjMediaProjectionSession` 取帧，`SjPrivilegeChannel` / `SjShellSession` / `SjShizukuUserService` 为可选特权通道；`SjVisionStore` 独立存 `shanjing-vision.json`，默认全关。 |
| `commonMain/.../settings/SettingsStore.kt`、`AppPolicies.kt` | **扩展**：三路独立应用策略（词捕 / 明鉴 / GKD，底层兼容四态）、单应用词捕开关、明鉴三态名单、视觉证据三态名单（1.8.2b）、开屏习惯档案 `SplashHabit`。 |
| `commonMain/.../ui/home/` | 全新首页与通道页：`DashboardPage` / `HomePage` / `KeywordPage` / `PolicyPage` / `DiagPage`，一指规则页 `SjRuleListPage` / `SjRuleEditorPage` / `SjAppRulesPage`，手势连点页 `SjGesturePage`，视觉与特权通道页 `SjPrivilegePage`。 |
| `commonMain/.../ui/settings/AboutPage.kt`、`WorkModePage.kt` | 重写：关于页（注明上游参考与 GPL 许可）、工作模式页。 |
| `commonMain/.../ui/icon/ChannelIcons.kt`、`ui/component/SjChip.kt` | 新增：通道图标与词捕引擎组件。 |
| `androidMain/.../record/KeywordRecord.kt`、`data/NodeBounds.kt`、`permission/AppOpsCompat.kt` | 新增：触发记录、几何边界、权限兼容。 |
| `gkd-android/src/main/jniLibs/arm64-v8a/libpaddle_lite_jni.so`、`gkd-app/libs/PaddlePredictor.jar` | **新增（1.8.2b）**：Paddle-Lite 2.13-rc 运行时（Apache-2.0），许可证文本随包置于 `gkd-android/src/main/assets/licenses/`。仅 arm64-v8a。 |

上游的选择器引擎（`gkd-selector/`）、订阅体系、无障碍读取层、规则执行参数（`actionMaximum` /
`actionCd` / `actionDelay`）原样保留，闪净一指通道直接使用。

## 构建

环境：JDK 17、Android SDK（compileSdk 37）。

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew :gkd-android:assembleGkdRelease
```

产物：`gkd-android/build/outputs/apk/gkd/release/gkd-android-gkd-release.apk`

仓库提供 `build-release.sh`，一键完成编译、对齐与签名，产物即交付 APK。
签名配置见 `keystore.properties`（未随源码包分发）。

> 本仓库 APK 一直只打 `arm64-v8a`；1.8.2b 起新增 Paddle-Lite 原生库（约 4.97 MB，仅此一版），
> APK 体积由 1.8.1i 的约 3.8 MB 涨到约 8~9 MB。`useLegacyPackaging = false`，原生库不解压直载。
> 不需要 OCR 的场合可以继续留在 1.8.1i。

> 上游打包流程还会做 dex 隐藏 API 重映射（见上游 `docs/`）。本仓库交付的 APK 使用
> `gkd-a11y-fixture` 与常规 gradle 流程构建，未做额外 remap；如需与上游一致的隐藏 API
> 处理，请参考上游脚本。

## 许可

- 本仓库为 gkd-kit/gkd 的衍生作品，同样以 **GPL-3.0-only** 分发，见 [LICENSE](./LICENSE)。
- 再分发时须保留 `LICENSE`、上游版权声明，并提供本仓库源码。
- 上游名称「GKD」及其商标不属于本项目，不得用于宣传本衍生作品。
- 1.8.2b 起附带第三方组件 **Paddle-Lite 2.13-rc**（Apache-2.0，用于本机 OCR 推理）与
  PaddleOCR 官方移动模型权重（同样 Apache-2.0，**不随 APK 分发**，由用户自行导入）。
  许可证文本见 `gkd-android/src/main/assets/licenses/Paddle-Lite-LICENSE`。
- 仅供学习交流，禁止用于商业或非法用途。

## 隐私

- 不采集设备信息、不埋点、不上报任何数据。
- 唯一联网行为：你手动添加订阅并点「更新」时访问该订阅链接。
- 触发记录、诊断日志、规则、设置均保存在本机数据库与私有目录。
- 剪贴板**只写不读**（复制规则、导出日志时用），不读取剪贴板内容。
- 视觉证据（1.8.2）**默认关闭**：开启后截图只在内存中做一次像素比对，取完即 `recycle`，
  仅保留一帧软引用副本且超过 1.5 秒自动作废——不落盘、不上传、不做云端识别。
- OCR 模型 zip 由用户自行导入，解压在应用私有目录 `ocr_models/<lang>/`，删除模型即彻底清除。
- Shizuku / root shell 通道**默认关闭**（`shellEnabled = false`），每条命令带超时钳制（0.5~15 秒）
  与强制销毁，不主动开启就完全不碰。
