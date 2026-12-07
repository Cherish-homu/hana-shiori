# 自制回归样书

这些文件由 `tooling/make_samples.py` 生成，内容与图片均为程序绘制，采用 CC0 1.0 公共领域贡献许可，可自由复制、修改、再分发。

- `文字样书.epub`：简体中文文字 EPUB
- `重排图文档.epub`：重排式图文 EPUB
- `固定版式RTL漫画.epub`：EPUB3 固定版式，24 页，OPF spine 为逻辑页序，文件名乱序，含横向跨页与 RTL
- `系列样书_第 1 卷.epub`、`系列样书_第 2 卷.epub`、`系列样书_第 10 卷.epub`：系列自然排序
- `多页扫描PDF.pdf`：14 页扫描风格 PDF
- `Word样书.docx`：标题、列表、图片、表格

用户提供的真实书籍不在此目录，也不随源码或 APK 分发。

- `HanaHyperlinks.epub`：本项目自制 CC0 链接与图片回归样书，8 章重复锚点、跨章链接、中文/加号编码锚点、旧式 name、非 spine 文字脚注及 900×1600 原比例插图。可用 `tooling/make_link_sample.py` 重新生成。用户提供的书不在此目录。

- `HanaComplexFixed.epub`：自制 CC0 双页文字/矢量固定版式样书，测试本地资源加载与跨页正文链接；不包含用户书籍素材。

- `HanaPageSpacing.epub`：自制 CC0 竖图、横图独立页及连续文字，图片包含跨章链接，用于居中、比例、16dp 留白和点击坐标回归；`tooling/make_spacing_sample.py` 可重新生成。

- `TxtUtf8.txt`、`TxtUtf8Bom.txt`、`TxtUtf16Le.txt`、`TxtUtf16Be.txt`、`TxtGb18030.txt`：相同 CC0 正文的五种常见编码，覆盖章节识别、HTML 字面量和长行中的表情；由 `tooling/make_txt_samples.py` 生成。
