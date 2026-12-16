# 闪净 · GitHub 部署与发布指南

本文说明两件事：**① 用 GitHub Actions 自动编译签名出包**（推标签即发布）；**② 手动从源码构建**。密钥不入库，全部走 GitHub Secrets。

---

## 一、准备签名密钥（一次性）

Release 包必须用正式签名 `CN=Shanjing`，否则与旧版签名冲突、无法覆盖安装。Gradle 在缺少签名环境变量时会**静默回退到 debug 签名**，所以 CI 里做了强制校验。

1. 准备好 release 签名文件 `release.jks`（与本地 `build-release.sh` 用的是同一个），记下：keystore 密码、别名（alias）、别名密码。
2. 生成 base64（Linux/macOS）：

   ```bash
   base64 -w0 release.jks        # Linux
   # macOS 用：base64 -i release.jks -o - | tr -d '\n'
   ```

3. 在 GitHub 仓库：**Settings → Secrets and variables → Actions → New repository secret**，新建 4 个 secret：

   | Secret 名 | 值 |
   |---|---|
   | `KEYSTORE_BASE64` | 上一步的 base64 字符串（单行，无换行） |
   | `GKD_STORE_PASSWORD` | keystore 密码 |
   | `GKD_KEY_ALIAS` | 签名别名 |
   | `GKD_KEY_PASSWORD` | 别名密码 |

   > 这 4 项等同于本地的 `keystore.properties`。它们只存在 GitHub 加密存储里，不会进源码、不会进构建日志、不会进源码包。

> **保密红线**：仓库根目录的 `keystore.properties` 和 `release.jks`、以及本地的「闪净-签名材料-备份.zip」都是私密材料（含明文密码与私钥），**严禁 `git add` 进仓库、严禁作为 Release 附件上传**。`.gitignore` 已忽略 `keystore.properties` / `*.jks` / `*.keystore`，提交前仍建议 `git status` 复核一遍。签名材料一旦泄露，任何人都能用你的身份签包。

---

## 二、自动发布（推荐）

已提供 workflow：[`.github/workflows/release.yml`](../.github/workflows/release.yml)。

### 触发方式

- **打标签发布**：推送一个 `v` 开头的标签，自动编译签名并创建 Release：

  ```bash
  git tag v1.6.0
  git push origin v1.6.0
  ```

- **手动验证**：Actions 页面 → `Release Build` → `Run workflow`。手动触发只产出 Artifact，不创建 Release，适合先验证构建没问题。

### 流程

workflow 会依次：检出源码 → 装 JDK 21 与 Android SDK(compileSdk 37 / build-tools 37.0.0) → 从 secret 解码 keystore 到 `gkd-android/release.jks` → 编译签名 → 校验签名必须含 `CN=Shanjing` → 重命名产物为 `shanjing-1.6.0.apk`（标签去掉前导 `v`，与本地交付包同名）→ 上传 Artifact →（标签触发时）创建 Release 并附 APK。

任一步失败都会在 Actions 日志里标红；签名校验失败会明确提示"回退到了 debug 签名"。

### 下载

- Release 页：`https://github.com/<你的用户名>/<仓库名>/releases`
- 手动触发的产物：进入该次 workflow run，页面底部 Artifacts → `shanjing-apk`

---

## 三、手动从源码构建

需要 JDK 17+、Android SDK（compileSdk 37、build-tools 37.0.0）。Gradle Wrapper 会自动下载 Gradle 9.8.2，无需预装。

```bash
export JAVA_HOME=/path/to/jdk17-or-newer
export ANDROID_HOME=/path/to/android-sdk
./gradlew :gkd-android:assembleGkdRelease --no-configuration-cache
```

产物：`gkd-android/build/outputs/apk/gkd/release/gkd-android-gkd-release.apk`

仓库内的 [`build-release.sh`](../build-release.sh) 是本地带签名的封装：它要求同目录存在 `keystore.properties`（不入库），导出其中的 `GKD_*` 变量后编译并校验签名。格式见注释，四个键为 `GKD_STORE_FILE` / `GKD_STORE_PASSWORD` / `GKD_KEY_ALIAS` / `GKD_KEY_PASSWORD`；`GKD_STORE_FILE` 相对 `gkd-android/` 解析。

> 已知限制：仓库里的 `androidHostTest` 依赖一个被裁剪的模块，目前编译不过，故没有可跑的回归测试。改动验证靠编译 + 人工复核 + 真机（release 构建不受影响）。

---

## 四、发布前自查清单

- [ ] `build.gradle.kts` 的 `gkdVersionName` / `gkdVersionCode` 已递增
- [ ] `SOURCE-README.md`、`docs/index.html` 的版本声明已同步
- [ ] 本地 `bash build-release.sh` 能编译且签名显示 `CN=Shanjing`
- [ ] APK 内无角探 / 旧引擎命名残留
- [ ] 更新说明写好 SHA-256
- [ ] `git status` 无 `keystore.properties` / `*.jks` / 签名材料备份 zip（未误入库）
- [ ] Release 附件只有 APK，未附带任何 jks / 密码 / 证书等签名材料
- [ ] 源码包已排除 `keystore.properties` / `*.jks` / `.git` / `build/`

---

## 许可

本项目基于 [gkd-kit/gkd](https://github.com/gkd-kit/gkd) 修改，遵循 **GPL-3.0-only**。仅供学习交流，禁止用于商业或非法用途。
