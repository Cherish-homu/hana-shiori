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
NODE_PATH="$PWD/work/gesture-test/node_modules" node tooling/check_mixed.cjs
NODE_PATH="$PWD/work/gesture-test/node_modules" node tooling/check_large.cjs
NODE_PATH="$PWD/work/gesture-test/node_modules" node tooling/check_short.cjs
```

混排测试会拦截一张离屏图片，让请求保持等待，检查进度恢复、插图锚点跳转、跨章返回和横向截图。脚本输出的耗时仅用于排查等待超时，不代表真机帧率。

大图脚本使用 2 倍像素密度、48 张模拟插图和 600 段正文，检查分辨率选择、快速往返、远图回收、锚点和切换模式。Android recognition 测试另行验证实际 JPEG 采样和 PNG 透明度。

真机还需检查长按选字、跨章、漫画缩放、PDF 边缘点击和仿真卷页。

### 竖向连续短章回归

`check_short.cjs` 在三种屏幕高度下检查连续短章的往返、跨章切换时的像素位置、目录落点和返回记录。

可选的 Android WebView 回归需要将本地测试书放在 Debug 应用缓存的 `reader-fixture.epub`。使用至少 11 章、前 8 章为短图或短文的重排书，前 8 章应能在 40 次滚动内读完。安装 Debug 和 AndroidTest 包后执行以下命令。测试书只保存在本地，不加入仓库。

```sh
adb shell am instrument -w -e reader true io.github.hanashiori.reader.test/io.github.hanashiori.reader.LibraryRegressionRunner
```

用同一测试书验证简化排版时，在上述命令的 -w 后加入 -e simple true。切换前后应分别检查图片、目录及锚点。阅读设置中的「简化排版」仅对当前 EPUB 生效，关闭后恢复自动识别。固定版式或依赖 CSS 定位的内容可能在简化后改变顺序。

### Readium 和图文排版

阅读页的「设置 → 本书排版」支持花栞、Readium 和简化排版。使用本地 Debug 应用缓存中的 reader-fixture.epub 进行 Readium 集成测试，样书需至少 10 个阅读资源。该测试会检查页面加载、资源跳转和 WebView 离线限制。论坛测试使用合成帖子与模拟故障，不需要真实账户。

```sh
adb shell am instrument -w -e readium true io.github.hanashiori.reader.test/io.github.hanashiori.reader.LibraryRegressionRunner
adb shell am instrument -w -e forum true io.github.hanashiori.reader.test/io.github.hanashiori.reader.LibraryRegressionRunner
NODE_PATH="$PWD/work/gesture-test/node_modules" node tooling/check_illustrations.cjs
```

目录结构和调用路径见 [项目地图](ARCHITECTURE.md)。
