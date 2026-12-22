# 开发与更新

源码在本仓库的根目录，沿用现有 Android 项目维护。`main` 用于后续更新；版本标签对应交付源码。

## 构建

使用 JDK 21、Android SDK 35 和 build-tools 35.0.0。通过 `local.properties` 或 `ANDROID_HOME` 指定 SDK。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleRelease --no-daemon
```

Linux/macOS：

```sh
./gradlew :app:assembleDebug :app:assembleRelease --no-daemon
```

`gradlew` 保持 LF 换行；`.gitattributes` 已固定此规则。GitHub Actions 在代码更新和 PR 时构建两个变体，文档更新无需重复构建。

## 回归

使用自制 CC0 样书检查文件导入、目录、进度恢复、原文件导出、连续翻页和反向返回。横向正文限制在屏幕高度约 8%–92% 内，单图在阅读区域居中。准备中的翻页操作应显示反馈，不能排队后自动补翻。

TXT 样书由 `tooling/make_txt_samples.py` 生成，覆盖 UTF-8、UTF-8 BOM、UTF-16LE/BE BOM、GB18030、HTML 字面量和长行中的表情。测试用真实书籍、用户目录、完整书单和截图保留本地；只有 CC0 样书进入仓库。

图标透明原图与提示词见 `artwork/README.md`；`tooling/build_icons.py` 使用 Pillow 生成 Android 所有图标尺寸。

## 发布

更新 `app/build.gradle.kts` 的 versionName/versionCode，构建后安装 Release 回归，再更新 README、VALIDATION 和第三方声明。使用与既有安装包相同的签名密钥，才能保留数据覆盖更新。

当前使用本机测试证书。签名密钥与本机配置由维护者保管；仓库忽略 keystore、APK、缓存和 local.properties。GitHub Actions 负责构建检查，Release 安装包由维护者使用连续的签名构建并上传。

为验收通过的提交创建版本标签，在 GitHub Releases 上传 APK、源码包和 SHA256SUMS.txt。源码包与标签对应；通过系统分享验证授权时，可先检查分享面板，微信/QQ 客户端和真机上的实际发送需单独实测。

音量键翻页默认关闭；测试开启/关闭、跨进程保持、上下翻页、长按只一次，以及退出阅读/显示面板后系统音量恢复。图片滚动需检查占位与原图尺寸一致、往返时没有近处资源反复替换。

### 横向翻页回归

运行 `./gradlew :app:testDebugUnitTest` 检查快速翻页阈值、密度换算和书架排序。安装 Chrome 和 Node.js 后，可用下列命令在模拟触屏的 Chrome 中测试正文脚本。测试使用合成的十栏正文，不读取本地书籍。

```sh
npm install --prefix work/gesture-test --no-save playwright-core
NODE_PATH="$PWD/work/gesture-test/node_modules" node tooling/check_horizontal.cjs
```

真机还需检查长按选字、跨章、漫画缩放、PDF 边缘点击和仿真卷页。
