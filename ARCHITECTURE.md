# 花栞项目地图

从 [MainActivity.kt](app/src/main/java/io/github/hanashiori/reader/MainActivity.kt) 进入应用。项目只有一个 Android 应用模块，界面使用 Compose，阅读器分别使用 WebView、Readium Fragment 和原生图片或 PDF 页面。下文的 Kotlin 路径相对于 [reader 源码目录](app/src/main/java/io/github/hanashiori/reader)。

## 先按问题找入口

| 想修改的功能 | 主要文件 | 需要一起检查的部分 |
| --- | --- | --- |
| 启动、外部打开、系统分享、音量键 | MainActivity.kt、HanaApplication.kt | ReaderViewModel、ReaderScreen |
| 书架布局、搜索、分卷、书籍操作 | ui/LibraryScreen.kt、SeriesScreen.kt、BookActions.kt | ui/Common.kt、Theme.kt |
| 文件和文件夹导入、去重、封面 | data/ImportEngine.kt、BookFiles.kt、CoverFactory.kt | LibraryRepository、LibraryIndex |
| 进度、书签、分组、阅读设置 | data/Models.kt、LibraryRepository.kt | ReaderViewModel、ReaderScreen |
| 阅读工具栏、目录、阅读模式切换 | ui/ReaderScreen.kt | ui/ReaderContent.kt |
| 花栞 EPUB 解析和版式判断 | data/Epub.kt、SpineLayout.kt、ForumComic.kt | 章节序号、目录锚点、生成页缓存版本 |
| 花栞滚动、翻页、插图 | data/ReaderScript.kt、ReaderPreviews.kt、IllustrationFlow.kt | ui/TextReaderView.kt、PageGesture.kt |
| Readium 打开文件、读取目录 | data/ReadiumBook.kt | ui/ReadiumView.kt、ReaderContent.kt、MainActivity.kt |
| 漫画与 PDF 页、缩放 | ui/PageReaders.kt | data/Documents.kt、ReaderScreen.kt |
| TXT、DOCX、阅读字体 | data/TxtParser.kt、Documents.kt、ReaderFontStore.kt | ui/TextReaderView.kt |
| 论坛浏览、选帖、暂停 | ui/ForumDialog.kt、BrowserPages.kt | data/Yamibo.kt |
| 论坛断点、重试、生成 EPUB | data/ThreadCache.kt、ForumRetry.kt、ForumBook.kt | ImportEngine.importGenerated |
| 存储用量与缓存 | ui/StorageDialog.kt、data/BookFiles.kt | ReaderCache 与原书路径要分开处理 |

## 从导入到打开

1. MainActivity 接收系统 Intent，书架也可主动选择文件。ReaderViewModel 组织导入任务，ImportEngine 检查格式、摘要、书籍信息和封面，并通过 LibraryRepository 持久化。
2. 阅读时 BookFiles 处理持久授权的内容 URI 或应用内原书。书架索引在应用私有目录 `files/library/library.json`。书架记录、原书和派生阅读缓存用途不同。
3. ReaderScreen 管理本次阅读的位置和面板，ReaderContent 负责打开与关闭文档。进度、书签和目录都使用同一组界面。章节编号从零起，章内比例表示阅读位置，横向页码只对应当前排版。
4. 退出阅读或应用进入后台时保存位置。切换字号、引擎或屏幕方向后，页码会改变。Readium 与花栞使用各自的阅读顺序，跨引擎恢复以章节和比例近似定位，特殊书籍可能有偏差。

## 三种 EPUB 排版

| 选择 | 运行路径 | 使用场景 |
| --- | --- | --- |
| 花栞，默认 | EpubParser → LoadedDocument.Text 或 Fixed → TextReaderView 或 PageReaders | 连续纵向滚动、漫画缩放、仿真翻页、本地自定义字体 |
| Readium | AssetRetriever → PublicationOpener → EpubNavigatorFactory → EpubNavigatorFragment | 复杂 EPUB，按原书资源分章加载。纵向阅读跨章手势与花栞不同 |
| 简化 | EpubParser 强制重排，移除主要出版样式 | 正文被截断、文字被 CSS 遮挡时的备用方式 |

选择保存在应用私有的 `epub-layout` 偏好中，按书籍 ID 区分。EPUB 入库检查仍走花栞解析器，Readium 在打开书籍时接管阅读。阅读 WebView 禁止联网，论坛浏览器另有站点限制。

### 花栞模式

Epub.kt 解包并解析 OPF、spine、导航和 NCX，创建 `hana-reader.html`。ReaderScript.kt 将章节模板按屏幕高度挂载，短章需要继续向下补齐。移动窗口前后用同一可见章节的屏幕坐标校正位置。单图页拆包装时要保留原来的锚点。ReaderPreviews 在后台按像素密度生成大图预览。修改嵌入阅读页的脚本或样式后，要同时更新 Epub.kt 的渲染缓存标记。

### Readium 模式

ReadiumBook.kt 只打开本地文件或内容 URI，抽取阅读顺序与目录。ReadiumView.kt 负责 Fragment 生命周期、字体、配色、方向手势、翻页和 Locator 映射。MainActivity 在阅读 WebView 初次加载前限制网络和文件访问。资源读取失败时可切回花栞。固定版式保留原有坐标，不对其进行通用图文纠偏。

IllustrationFlow.kt 是两条重排路径共用的插图修正。只对符合条件的插图和独立包装层调整定位和高度。花栞在挂载时执行，Readium 在可重排 HTML 资源中注入。小图标、表格、数学与 SVG 内部布局需要单独验证。

## 论坛导入和断点

ForumDialog 创建任务。直接链接使用 ForumClient，站内选帖使用 BrowserPages 读取已显示的帖子。ForumBook 逐页解析、去重、获取附件、写入 EPUB，完成后提交书架。ThreadCache 保存解析后的楼层和验证通过的图片，按主题与登录状态隔离，保留 24 小时。续传会重新检查第一页。

重试只包住读取网页或附件的操作，避免重复写 ZIP 条目。默认等待 2、4、8 秒，服务器要求更长等待时优先遵守，超过 120 秒则停下。遇到登录、权限或限流提示时请在站内确认。暂停和退出应用后的恢复仍依赖断点，没有后台常驻服务。

## 构建与回归

- [构建与测试](CONTRIBUTING.md) 说明 SDK、Gradle、模拟器和浏览器回归。
- [Android 测试](app/src/androidTest/java/io/github/hanashiori/reader) 包含格式识别、两套阅读器和论坛故障模拟。
- [本地单测](app/src/test/java/io/github/hanashiori/reader) 检查手势、排序、版式和解析。
- [tooling](tooling) 放合成样书生成器与浏览器测试。个人书籍和论坛凭证不进入测试包。
- [第三方声明](THIRD_PARTY_NOTICES.md) 记录依赖与授权。`app/src/main/assets` 存放字体和随包许可。
