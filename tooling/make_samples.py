from pathlib import Path
from zipfile import ZipFile, ZIP_STORED, ZIP_DEFLATED
from PIL import Image, ImageDraw, ImageFont
from docx import Document
from docx.shared import Inches, Pt
from xml.sax.saxutils import escape
import io

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "samples"
OUT.mkdir(exist_ok=True)
FONT = Path(r"C:\Windows\Fonts\NotoSansSC-VF.ttf")
if not FONT.exists():
    FONT = Path(r"C:\Windows\Fonts\Noto Sans SC (TrueType).otf")
LAV = (233, 226, 246)
PEACH = (255, 232, 218)
CREAM = (255, 251, 242)
INK = (45, 42, 54)
MUTED = (103, 96, 115)


def font(size):
    return ImageFont.truetype(str(FONT), size)


def cover(title, subtitle):
    im = Image.new("RGB", (1200, 1800), CREAM)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((90, 120, 1110, 1680), radius=48, fill=LAV)
    d.rounded_rectangle((150, 180, 1050, 1620), radius=36, fill=CREAM)
    d.rectangle((150, 1120, 1050, 1130), fill=PEACH)
    d.text((210, 310), title, font=font(82), fill=INK)
    d.text((210, 430), subtitle, font=font(44), fill=MUTED)
    d.text((210, 1430), "本地 · 离线 · 可再分发", font=font(32), fill=MUTED)
    return im


def page_image(number, total, kind="单页", label=None):
    number_text = label or str(number)
    im = Image.new("RGB", (1200, 1800), (248, 246, 252))
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, 1200, 1800), outline=(205, 198, 220), width=12)
    d.rounded_rectangle((100, 120, 1100, 760), radius=28, fill=(218, 236, 244))
    d.rounded_rectangle((100, 810, 1100, 1450), radius=28, fill=PEACH)
    d.ellipse((380, 260, 820, 690), fill=LAV, outline=INK, width=8)
    d.ellipse((470, 350, 560, 450), fill=CREAM, outline=INK, width=6)
    d.ellipse((640, 350, 730, 450), fill=CREAM, outline=INK, width=6)
    d.arc((480, 470, 720, 630), 20, 160, fill=INK, width=8)
    d.rectangle((180, 880, 1020, 1380), fill=CREAM, outline=INK, width=8)
    d.text((220, 920), f"第 {number_text} 页", font=font(66), fill=INK)
    d.text((220, 1030), "从右向左的阅读顺序", font=font(40), fill=MUTED)
    d.text((220, 1120), "请核对页码，不应缺页或错序。", font=font(32), fill=MUTED)
    d.text((120, 1560), f"{number_text} / {total} · {kind}", font=font(40), fill=INK)
    d.polygon([(900, 1520), (1040, 1580), (900, 1640)], fill=PEACH if number % 2 else LAV)
    return im


def jpeg_bytes(im):
    b = io.BytesIO()
    im.save(b, "JPEG", quality=88)
    return b.getvalue()


def xhtml_page(title, body):
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="zh-Hans">
<head><meta charset="utf-8"/><title>{escape(title)}</title>
<style>html,body{{margin:0;padding:0;background:#fff;}} img{{display:block;width:100%;height:auto;}} p{{font-family:serif;line-height:1.85;font-size:1.05em;text-indent:2em;}}</style>
</head><body>{body}</body></html>"""


def write_epub(path, title, author, image_pages, chapters, fixed_rtl=False,
               series=None, description="", cover_subtitle="样书"):
    """image_pages: list of (filename, bytes, label, spread). chapters: list of (label, body)."""
    items, spine, nav_entries = [], [], []

    items.append('<item id="cover-image" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>')
    items.append('<item id="cover" href="text/cover.xhtml" media-type="application/xhtml+xml"/>')
    spine.append('<itemref idref="cover"/>')

    for idx, (name, data, label, spread) in enumerate(image_pages, 1):
        items.append(f'<item id="img{idx}" href="images/{name}" media-type="image/jpeg"/>')

    for idx, (label, body) in enumerate(chapters, 1):
        href = f"text/page{idx:03d}.xhtml"
        if fixed_rtl:
            spread = image_pages[idx - 1][3] if idx - 1 < len(image_pages) else ""
            prop = f' properties="page-spread-{spread}"' if spread else ""
            spine.append(f'<itemref idref="pg{idx}"{prop}/>')
            items.append(f'<item id="pg{idx}" href="{href}" media-type="application/xhtml+xml"/>')
        else:
            spine.append(f'<itemref idref="ch{idx}"/>')
            items.append(f'<item id="ch{idx}" href="{href}" media-type="application/xhtml+xml"/>')
        nav_entries.append((label, href))

    nav_items = "".join(f'<li><a href="{href}">{escape(label)}</a></li>' for label, href in nav_entries)
    nav_doc = f"""<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh-Hans">
<head><meta charset="utf-8"/><title>目录</title></head>
<body><nav epub:type="toc" id="toc"><h1>目录</h1><ol>{nav_items}</ol></nav></body></html>"""
    items.append('<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>')

    if fixed_rtl:
        extra_meta = ('<meta property="rendition:layout">pre-paginated</meta>'
                      '<meta property="rendition:spread">both</meta>')
        spine_attr = ' page-progression-direction="rtl"'
    else:
        extra_meta = ""
        spine_attr = ""

    series_meta = ""
    if series:
        series_meta = (f'<meta name="calibre:series" content="{escape(series[0])}"/>'
                       f'<meta name="calibre:series_index" content="{series[1]}"/>')

    opf = f"""<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">urn:uuid:sample-{escape(path.stem)}</dc:identifier>
<dc:title>{escape(title)}</dc:title><dc:creator>{escape(author)}</dc:creator>
<dc:language>zh-Hans</dc:language><dc:description>{escape(description)}</dc:description>
<meta property="dcterms:modified">2026-12-07T00:00:00Z</meta>{extra_meta}{series_meta}
</metadata><manifest>{''.join(items)}</manifest><spine{spine_attr}>{''.join(spine)}</spine></package>"""

    with ZipFile(path, "w") as z:
        z.writestr("mimetype", "application/epub+zip", compress_type=ZIP_STORED)
        z.writestr("META-INF/container.xml", """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""", compress_type=ZIP_DEFLATED)
        z.writestr("OEBPS/content.opf", opf, compress_type=ZIP_DEFLATED)
        z.writestr("OEBPS/nav.xhtml", nav_doc, compress_type=ZIP_DEFLATED)
        z.writestr("OEBPS/images/cover.jpg", jpeg_bytes(cover(title, cover_subtitle)), compress_type=ZIP_DEFLATED)
        for name, data, _, _ in image_pages:
            z.writestr("OEBPS/images/" + name, data, compress_type=ZIP_DEFLATED)
        z.writestr("OEBPS/text/cover.xhtml",
                   xhtml_page(title, '<div><img src="../images/cover.jpg" alt="封面"/></div>'),
                   compress_type=ZIP_DEFLATED)
        for idx, (_, body) in enumerate(chapters, 1):
            z.writestr(f"OEBPS/text/page{idx:03d}.xhtml", xhtml_page(f"第 {idx} 页", body),
                       compress_type=ZIP_DEFLATED)


# 1. text EPUB
write_epub(
    OUT / "文字样书.epub", "文字样书", "离线阅读器测试组", [],
    [
        ("第一章 雨天的书架", "<p>这是用于验收的简体中文文字样书。</p><p>读者可以调整字号、行距与主题，退出后应回到同一位置附近。</p><p>这一段用于确认连续滚动是否顺畅，以及章节进度是否正确。</p>"),
        ("第二章 离线边界", "<p>应用首次启动即可使用，不需要账号或服务器。</p><p>飞行模式下，导入、阅读和导出都应该正常工作。</p>"),
        ("第三章 归途", "<p>最后一章用来检查目录跳转和书签。</p><p>读完后退出，再打开时应保留阅读位置。</p>"),
    ],
    description="自制简体中文文字样书，CC0。",
    cover_subtitle="简体中文文字 EPUB",
)

# 2. reflowable illustrated EPUB
imgs = []
for i in range(1, 7):
    imgs.append((f"reflow_{i:02d}.jpg", jpeg_bytes(page_image(i, 6, "重排插图")), f"插图 {i}", None))
chapters = []
for i in range(1, 7):
    body = (f"<p>这是重排式图文 EPUB 的第 {i} 章。</p>"
            f"<p>下面的插图应完整显示，并与正文保持顺序。</p>"
            f'<div><img src="../images/reflow_{i:02d}.jpg" alt="插图 {i}"/></div>'
            f"<p>图片之后的文字用于确认滚动连续，不应出现空白或卡住。</p>")
    chapters.append((f"第 {i} 章", body))
write_epub(OUT / "重排图文档.epub", "重排图文档", "离线阅读器测试组", imgs, chapters,
           description="自制重排式图文 EPUB，CC0。", cover_subtitle="重排式图文 EPUB")

# 3. fixed-layout RTL manga. Shuffled filenames; spine defines logical order.
fixed_pages = []
labels = [str(i) for i in range(1, 13)] + ["13–14"] + [str(i) for i in range(15, 25)]
for idx, label in enumerate(labels, 1):
    if label == "13–14":
        im = Image.new("RGB", (2400, 1800), (248, 246, 252))
        d = ImageDraw.Draw(im)
        d.rectangle((0, 0, 2400, 1800), outline=(205, 198, 220), width=12)
        d.rectangle((100, 120, 2300, 1680), fill=PEACH, outline=INK, width=8)
        d.text((180, 220), "跨页画面 13–14", font=font(90), fill=INK)
        d.text((180, 400), "这一页是横向跨页，应整页保留，不拆成两张独立图片。", font=font(46), fill=MUTED)
        d.ellipse((700, 750, 1700, 1500), fill=LAV, outline=INK, width=8)
        d.text((180, 1560), "13–14 / 24 · 跨页", font=font(44), fill=INK)
        data = jpeg_bytes(im)
        spread = "right"
    else:
        data = jpeg_bytes(page_image(int(label), 24, "固定版式"))
        spread = "right" if int(label) % 2 == 1 else "left"
    shuffled = ((idx * 7) % len(labels)) + 1
    fixed_pages.append((f"fixed_{shuffled:02d}.jpg", data, label, spread))
fixed_chapters = [(f"第 {label} 页", f'<div><img src="../images/{name}" alt="第 {label} 页"/></div>')
                  for (name, _, label, _) in fixed_pages]
write_epub(OUT / "固定版式RTL漫画.epub", "固定版式 RTL 漫画样书", "离线阅读器测试组",
           fixed_pages, fixed_chapters, fixed_rtl=True,
           description="EPUB 3 固定版式，spine 为逻辑页序，文件名被打乱；第 13–14 页为横向跨页。",
           cover_subtitle="固定版式 · 右起阅读")

# 4. series (第 1 卷、第 2 卷、第 10 卷)
for vol, idx in [("第 1 卷", 1), ("第 2 卷", 2), ("第 10 卷", 10)]:
    write_epub(
        OUT / f"系列样书_{vol}.epub", f"系列样书 {vol}", "离线阅读器测试组", [],
        [(f"{vol} 第一章", f"<p>这是{vol}的正文。</p><p>系列应按卷号自然排序：第 1 卷、第 2 卷、第 10 卷。</p><p>每卷的阅读进度应独立保存。</p>"),
         (f"{vol} 第二章", "<p>用于测试系列内切换卷和退出续读。</p>")],
        series=("系列样书", idx), description="自制系列样书，CC0。", cover_subtitle=f"系列 · {vol}",
    )

# 5. scanned multi-page PDF
pdf_pages = [page_image(i, 14, "扫描 PDF").convert("RGB") for i in range(1, 15)]
pdf_pages[0].save(OUT / "多页扫描PDF.pdf", "PDF", resolution=150.0, save_all=True,
                  append_images=pdf_pages[1:])

# 6. DOCX headings, list, image, table
doc = Document()
doc.styles["Normal"].font.name = "Noto Sans SC"
doc.styles["Normal"].font.size = Pt(12)
doc.add_heading("Word 样书：标题、图片与表格", level=1)
doc.add_paragraph("这是一份用于验证 DOCX 阅读的本地文档。首版应支持正文、标题、列表、图片和常见表格。")
doc.add_heading("第一章 列表", level=2)
for text in ["导入原始文件，不修改原件", "退出后保留阅读位置", "分享与保存均使用原文件"]:
    doc.add_paragraph(text, style="List Bullet")
doc.add_heading("第二章 图片", level=2)
doc.add_paragraph("下方是文档内第一张合适的图片，可用作封面候选：")
tmp_img = OUT / "_docx_image.jpg"
cover("Word 样书", "文档内图片").save(tmp_img, "JPEG", quality=88)
doc.add_picture(str(tmp_img), width=Inches(3.2))
doc.add_heading("第三章 表格", level=2)
table = doc.add_table(rows=3, cols=3)
table.style = "Table Grid"
for r, row in enumerate([["项目", "状态", "备注"], ["EPUB", "通过", "文字与图文"], ["DOCX", "测试中", "标题/图片/表格"]]):
    for c, val in enumerate(row):
        table.cell(r, c).text = val
doc.save(OUT / "Word样书.docx")
tmp_img.unlink()

print("generated:")
for p in sorted(OUT.iterdir()):
    print(p.name, p.stat().st_size)
