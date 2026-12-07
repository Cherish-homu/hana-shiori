# Self-created CC0 hyperlink/image regression book; contains no user material.
from pathlib import Path
from zipfile import ZipFile,ZIP_STORED,ZIP_DEFLATED
from PIL import Image,ImageDraw
import io
OUT=Path(__file__).resolve().parents[1]/'samples';OUT.mkdir(exist_ok=True)
png=Image.new('RGB',(900,1600),'#f2e6f7');d=ImageDraw.Draw(png)
for i in range(12):d.rectangle((30+i*20,60+i*100,850-i*20,140+i*100),fill=('#d1eedf' if i%2 else '#f6cdbb'))
d.text((180,750),'IMAGE ASPECT 900 x 1600',fill='black');buf=io.BytesIO();png.save(buf,format='PNG')
chapters=[]
for n in range(8):
 head=f'<h1 id="start">章节 {n} / TARGET-{n}</h1>'
 body=head+f'<p>这是测试章节 {n}，锚点 start 与其他章节重名。</p>'
 if n==0:
  body+='''<p><a href="../Text/chapter-5.xhtml#start">跨章节跳到第五章 / CROSS-5</a></p>
<p><a href="chapter-6.xhtml#a%2Bb%E4%B8%AD%E6%96%87">编码加号和中文锚点 / ENCODED-6</a></p>
<p><a href="#local-end">同章远处锚点 / LOCAL-END</a></p>
<p><a href="../Notes/notes.xhtml#n1">非 spine 脚注 / NOTE-1</a></p>
<p><a href="chapter-7.xhtml#legacy">旧式 name 锚点 / LEGACY-7</a></p>'''
 if n in (1,2,3):body+='<p><img src="../Images/aspect.png" alt="比例测试图"/></p><p>图片之后的文字，不应重复或被跳过。</p>'
 body+=''.join(f'<p>章节 {n} 第 {i} 段。测试连续分页、目录、返回和阅读位置。Page marker {n}-{i}.</p>' for i in range(45))
 body+=f'<h2 id="a+b中文">ENCODED-TARGET-{n}</h2><a name="legacy"></a><h2>LEGACY-TARGET-{n}</h2><h2 id="local-end">LOCAL-END-{n}</h2>'
 body+='<p><a href="chapter-0.xhtml#start">正文链接返回首章 / RETURN-0</a></p>'
 chapters.append('<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>章节 '+str(n)+'</title></head><body>'+body+'</body></html>')
manifest=''.join(f'<item id="c{i}" href="Text/chapter-{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(8))
manifest+='<item id="nav" href="Nav/nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="img" href="Images/aspect.png" media-type="image/png"/><item id="notes" href="Notes/notes.xhtml" media-type="application/xhtml+xml"/>'
opf=f'''<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">hana-links-r7</dc:identifier><dc:title>花栞 链接与图片回归</dc:title><dc:language>zh-CN</dc:language></metadata><manifest>{manifest}</manifest><spine>{''.join(f'<itemref idref="c{i}"/>' for i in range(8))}</spine></package>'''
nav='<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>'+''.join(f'<li><a href="../Text/chapter-{i}.xhtml#start">测试章节 {i}</a></li>' for i in range(8))+'<li><a href="../Text/chapter-6.xhtml#a%2Bb%E4%B8%AD%E6%96%87">编码锚点目录项</a></li></ol></nav></body></html>'
with ZipFile(OUT/'HanaHyperlinks.epub','w') as z:
 z.writestr('mimetype','application/epub+zip',compress_type=ZIP_STORED)
 z.writestr('META-INF/container.xml','<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',compress_type=ZIP_DEFLATED)
 z.writestr('OEBPS/content.opf',opf,compress_type=ZIP_DEFLATED);z.writestr('OEBPS/Nav/nav.xhtml',nav,compress_type=ZIP_DEFLATED)
 z.writestr('OEBPS/Images/aspect.png',buf.getvalue(),compress_type=ZIP_DEFLATED)
 z.writestr('OEBPS/Notes/notes.xhtml','<html xmlns="http://www.w3.org/1999/xhtml"><body><aside id="n1">NOTE-1-OK：这是不在 spine 中的脚注；关闭后仍应回到原文位置。</aside></body></html>',compress_type=ZIP_DEFLATED)
 for i,c in enumerate(chapters):z.writestr(f'OEBPS/Text/chapter-{i}.xhtml',c,compress_type=ZIP_DEFLATED)
print(OUT/'HanaHyperlinks.epub')
