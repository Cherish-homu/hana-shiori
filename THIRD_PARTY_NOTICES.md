# 第三方依赖与字体声明

花栞自身源码采用 GPL-3.0-or-later。以下第三方组件按各自许可证分发；完整许可证文本位于 `LICENSES/`。

## Android / Kotlin / Jetpack

- Kotlin 2.1.20、kotlinx-coroutines 1.10.1、kotlinx-serialization-json 1.8.0 — Apache License 2.0
- AndroidX Core KTX 1.15.0、Activity Compose 1.10.1、Lifecycle 2.8.7、DocumentFile 1.0.1、WebKit 1.13.0 — Apache License 2.0
- Jetpack Compose BOM 2025.04.01（Compose UI、Foundation、Material 3、material-icons-extended）— Apache License 2.0
- Gradle Wrapper / Gradle — Apache License 2.0
- `io.github.oleksandrbalan:pagecurl:1.5.1` — Apache License 2.0；Compose 纸页卷曲组件；r10 仍固定此版本，快照调度与就绪门控由本应用实现，未修改或复制组件源码。上游 <https://github.com/oleksandrbalan/pagecurl>，许可证文本见 `LICENSES/pagecurl-APACHE-2.0.txt`。

## 其他库

- Coil 2.7.0（含 OkHttp / Okio 传递依赖）— Apache License 2.0
- jsoup 1.18.3 — MIT License（Copyright © 2009–2026 Jonathan Hedley，https://jsoup.org/）

## 字体

- Noto Sans SC（随包内置 `app/src/main/assets/fonts/noto_sans_sc.ttf`）
  - 来源：https://github.com/notofonts/noto-cjk
  - 路径：`Sans/Variable/TTF/Subset/NotoSansSC-VF.ttf`
  - 许可证：SIL Open Font License 1.1（OFL-1.1）
  - 文件 SHA-256：`d68bafcb48a2707749396aa12bbbd833cb70401f3a9a689fd2902c7e0d295964`
  - 字体以原样随 APK 打包，未单独售卖；OFL 允许嵌入与再分发。

- 霞鹜文楷轻便版 LXGW WenKai Lite（`app/src/main/assets/fonts/lxgw_wenkai_lite.ttf`）
  - 上游：<https://github.com/lxgw/LxgwWenKai-Lite>，release `v1.530`，文件 `LXGWWenKaiLite-Regular.ttf`
  - 上游说明该 Lite 字库适合嵌入 APP，覆盖常用简体汉字和 GB18030 常用范围；极少数字符仍可能回退。
  - 许可证：SIL Open Font License 1.1；原始字体文件随包分发，完整许可证见 `LICENSES/OFL-1.1-LXGW-WenKai-Lite.txt`。
  - SHA-256：见 `VALIDATION.md` 与 `SHA256SUMS.txt`。

- jf open 粉圆（`app/src/main/assets/fonts/open_huninn.ttf`）
  - 上游：<https://github.com/justfont/open-huninn-font>，release `v2.1`，文件 `jf-openhuninn-2.1.ttf`
  - 许可证：SIL Open Font License 1.1；字形以繁体中文设计为主，未覆盖字符自动回退到思源黑体。完整许可证见 `LICENSES/OFL-1.1-jf-open-huninn.txt`。
  - SHA-256：见 `VALIDATION.md` 与 `SHA256SUMS.txt`。

- 得意黑 Smiley Sans（`app/src/main/assets/fonts/smiley_sans.ttf`）
  - 上游：<https://github.com/atelier-anchor/smiley-sans>，release `v2.0.1`，原文件 `SmileySans-Oblique.ttf`。
  - 许可证：SIL Open Font License 1.1，完整文本见 `LICENSES/OFL-1.1-Smiley-Sans.txt`。
  - SHA-256：`B447D7E781F08BC95C4C9F23BA71ED2B8EBB639AA7184485C71C4CA5AFCD25C4`。
  - 该款为窄斜体风格；个别未覆盖字符由 Noto Sans SC 回退显示。

- 站酷小薇（`app/src/main/assets/fonts/zcool_xiaowei.ttf`）
  - 上游：Google Fonts 的 `zcool-xiaowei` 字体项目：<https://github.com/google/fonts/tree/main/ofl/zcoolxiaowei>。
  - 许可证：SIL Open Font License 1.1，随仓库提供完整文本 `LICENSES/ZCOOL-XiaoWei-OFL-1.1.txt`。

- 马善政毛笔字（`app/src/main/assets/fonts/ma_shan_zheng.ttf`）
  - 上游：Google Fonts 的 `ma-shan-zheng` 字体项目：<https://github.com/google/fonts/tree/main/ofl/mashanzheng>。
  - 许可证：SIL Open Font License 1.1，随仓库提供完整文本 `LICENSES/Ma-Shan-Zheng-OFL-1.1.txt`。

- 朱雀仿宋（`app/src/main/assets/fonts/zhuque_fangsong.ttf`）
  - 上游：<https://github.com/TrionesType/zhuque>，预览发布 `v0.212`。
  - 许可证：SIL Open Font License 1.1；字体按原文件分发，完整文本见 `LICENSES/Zhuque-Fangsong-OFL-1.1.txt`。此上游版本标记为技术预览，菜单中也标注“预览”；个别字形缺失时会回退到随包中文字体。
  - 文件 SHA-256：`558C62730844FE54BA220146ED62F859D4E2880188D92D985F8921C6E3743BC4`。

- 用户可以从本机导入 TTF/OTF/TTC 阅读字体。导入的字体保存在应用私有目录，仅供该应用本地阅读；不随应用源码包或 APK 再分发，字体版权与许可证由文件提供者负责。

## 说明

- 本项目没有并入 Episteme、Shelf、Librera Reader 的源码；候选 APK 只用于验收比较。
- APK 内不包含用户提供的漫画、小说、封面或任何第三方书城目录。
- 回归样书由本项目脚本生成，采用 CC0。

## 本轮阅读引擎调研（未新增运行时依赖）

- [EPUB.js 链接处理](https://github.com/futurepress/epub.js/blob/master/src/utils/replacements.js) 与 [API](https://github.com/futurepress/epub.js/blob/master/documentation/md/API.md)：参考逐章节解析相对地址、统一导航入口和排队定位的设计。
- [Foliate.js EPUB 实现](https://github.com/johnfactotum/foliate-js/blob/main/epub.js)：参考路径与片段分别定位的设计。
- [Readium Kotlin Toolkit](https://github.com/readium/kotlin-toolkit)：评估为后续更完整导航/定位器迁移方案。

以上项目未引入 APK、未复制源码；本轮在现有 WebView/Compose 阅读器内实现修复，保留原项目结构。系统文档访问遵循 [Android SAF](https://developer.android.com/training/data-storage/shared/documents-files) 的授权接口。

## 0.1.8 图标与 TXT

TXT 使用 Android/Java 内置字符集和现有阅读脚本，未新增运行时依赖。新的书页与花瓣书签图标使用内置 image_gen 生成，透明原图、提示词和尺寸生成脚本见 `artwork/README.md`；未使用第三方品牌标志或用户书籍素材。
## Readium

[Readium Kotlin Toolkit 3.1.2](https://github.com/readium/kotlin-toolkit/tree/3.1.2) 使用 BSD 3-Clause 许可，包含 shared、streamer 和 navigator。完整许可随 APK 分发，见 [Readium-BSD-3-Clause.txt](app/src/main/assets/licenses/Readium-BSD-3-Clause.txt)。
