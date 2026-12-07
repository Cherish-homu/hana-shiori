from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SAMPLES = ROOT / "samples"
SAMPLES.mkdir(exist_ok=True)
text = "TXT-ENCODING-OK：春天，花栞与中文。\n"
text += "第五节课，本来是普通正文。\n"
for chapter in range(1, 6):
    text += f"\n第{chapter}章 花栞章节 {chapter}\n"
    text += "\n".join(f"第 {n} 段，这是自制 CC0 测试文字。保留中文与空格，验证横向翻页、目录和阅读进度。MARKER-{chapter}-{n}。" for n in range(60))
    text += '\n字面量测试：<script>window.bad=1</script> & <b>不是 HTML</b>\n'
text += "A" * 1599 + "🌸" + "超长行末尾。\n"
for name,encoding,bom in [
    ("TxtUtf8", "utf-8", b""),
    ("TxtUtf8Bom", "utf-8", b"\xef\xbb\xbf"),
    ("TxtUtf16Le", "utf-16-le", b"\xff\xfe"),
    ("TxtUtf16Be", "utf-16-be", b"\xfe\xff"),
    ("TxtGb18030", "gb18030", b""),
]:
    (SAMPLES / f"{name}.txt").write_bytes(bom + text.replace("\n", "\r\n").encode(encoding))
print("Five CC0 TXT encoding samples generated")
