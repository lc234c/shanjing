# 闪净（Shanjing）· 源码说明

开屏广告跳过工具。基于 [gkd-kit/gkd](https://github.com/gkd-kit/gkd) 二次开发，
以 **GPL-3.0-only** 分发。

- 包名：`app.shanjing`（与官方 GKD 不同，可以共存）
- 当前版本：1.6.0（versionCode 41）
- 签名证书 SHA-256：`9e019ec8e1d0ce2cc5b476feadc7e838c68a4e069447aed66d83b616a83db1f1`

面向用户的完整介绍见 [README.md](./README.md) 与 [docs/index.html](./docs/index.html)；
本文件只说明源码构成、与上游的差异和构建方式。

## 这是什么

一个只做一件事的工具：**跳过应用开屏广告**。不推送、不埋点、不上传数据，所有规则与记录只存在本机。

两条通道并行工作，共用一个匹配/点击骨架：

```
无障碍事件 ─┬─→ 闪净一词（词捕 KeywordSense · 词表 + 系统文本索引）
            └─→ 闪净一指（GKD 引擎 · 订阅 / 本地规则）
                        │
                        ▼
              SkipDispatcher（唯一点击出口 · 跨通道去重）
```

第一条是闪净自有的**词捕引擎（KeywordSense）**：只读无障碍语义树，不截图、不 OCR、不联网，
认按钮上的字、也认倒计时秒数的递减（5→4，1.4.9 新增的强确认信号），
并按每个应用的开屏习惯自适应（无广告的降频省电，广告来得晚的延长等待）。
第二条复用上游 **GKD 引擎**——规则是数据（选择器表达式），引擎负责解析执行。

（1.4.8 移除了第三条「闪净一角 / 角探 CornerSense」：它靠角落几何认关闭图标，误点率高，得不偿失。）

## 与上游 GKD 的差异

本仓库共 41 个源文件带有「闪净 —— 基于 gkd-kit/gkd 修改」头注释，按功能归类如下。
路径相对 `gkd-app/src/`，`commonMain` / `androidMain` / `jvmMain` 按实际源集区分。

| 位置 | 改动 |
|---|---|
| `androidMain/.../keyword/KeywordSkipEngine.kt` | **新增**：词捕引擎核心。词捕用系统文本索引找「跳过」；含整页否决、倒计时递减确认（1.4.9）、时间闸、点后复查，以及按应用开屏习惯（SplashHabit）自适应的补探窗口。 |
| `commonMain/.../keyword/` | **新增**：词表与激活（`KeywordActivation` / `KeywordSubscription`）、诊断数据结构（`SkipDiag`），平台侧诊断落盘（`AndroidDiagStore`）。 |
| `androidMain/.../matching/SkipDispatcher.kt`、`CrossRuleDedup.kt` | **新增**：双通道唯一点击出口；跨通道去重（700ms / 90px / 同界面），同通道零等待。 |
| `commonMain/.../sjrule/`（11 个）+ 平台实现 3 个 | **新增**：自有明鉴匹配体系。`SjMatcher` 为证据分级匹配器（强/弱身份 + 几何），另有 `SjRuleSpec` / `SjRuleCodec` / `SjPickQuality` / `SjCapture` / `SjPickerLauncher` 等；1.8.0m 清理了早期「一指写进本地订阅」时期的 `SjRuleCompiler` / `SjRuleStore` / `SjSeedRules`，手写规则组读写改由 `commonMain/.../rule/LocalHandGroups.kt` 承担。 |
| `commonMain/.../settings/SettingsStore.kt`、`AppPolicies.kt` | **扩展**：三路独立应用策略（词捕 / 明鉴 / GKD，底层兼容四态）、单应用词捕开关、开屏习惯档案 `SplashHabit`。 |
| `commonMain/.../ui/home/` | 全新首页与通道页：`DashboardPage` / `HomePage` / `KeywordPage` / `PolicyPage` / `DiagPage`，以及一指规则页 `SjRuleListPage` / `SjRuleEditorPage` / `SjAppRulesPage`。 |
| `commonMain/.../ui/settings/AboutPage.kt`、`WorkModePage.kt` | 重写：关于页（注明上游参考与 GPL 许可）、工作模式页。 |
| `commonMain/.../ui/icon/ChannelIcons.kt`、`ui/component/SjChip.kt` | 新增：双通道图标与词捕引擎组件。 |
| `androidMain/.../record/KeywordRecord.kt`、`data/NodeBounds.kt`、`permission/AppOpsCompat.kt` | 新增：触发记录、几何边界、权限兼容。 |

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

> 上游打包流程还会做 dex 隐藏 API 重映射（见上游 `docs/`）。本仓库交付的 APK 使用
> `gkd-a11y-fixture` 与常规 gradle 流程构建，未做额外 remap；如需与上游一致的隐藏 API
> 处理，请参考上游脚本。

## 许可

- 本仓库为 gkd-kit/gkd 的衍生作品，同样以 **GPL-3.0-only** 分发，见 [LICENSE](./LICENSE)。
- 再分发时须保留 `LICENSE`、上游版权声明，并提供本仓库源码。
- 上游名称「GKD」及其商标不属于本项目，不得用于宣传本衍生作品。
- 仅供学习交流，禁止用于商业或非法用途。

## 隐私

- 不采集设备信息、不埋点、不上报任何数据。
- 唯一联网行为：你手动添加订阅并点「更新」时访问该订阅链接。
- 触发记录、诊断日志、规则、设置均保存在本机数据库与私有目录。
