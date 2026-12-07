from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED, ZIP_STORED
from PIL import Image,ImageDraw
import io
p=Path(__file__).resolve().parent.parent/'samples/HanaPageSpacing.epub'
with ZipFile(p,'w') as z:
 z.writestr('mimetype','application/epub+zip',compress_type=ZIP_STORED)
 z.writestr('META-INF/container.xml','<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
 z.writestr('content.opf','<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">hana-spacing-cc0</dc:identifier><dc:title>Hana Page Spacing CC0</dc:title><dc:language>zh-CN</dc:language></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/><item id="i0" href="i0.png" media-type="image/png"/><item id="i1" href="i1.png" media-type="image/png"/></manifest><spine><itemref idref="a"/><itemref idref="b"/><itemref idref="c"/></spine></package>')
 for n,(w,h) in enumerate([(900,1600),(1600,900)]):
  im=Image.new('RGB',(w,h),'#22b599');d=ImageDraw.Draw(im);d.rectangle((w//4,h//4,w*3//4,h*3//4),fill='#314acb');d.text((w//2,h//2),f'CENTER {w} x {h}',fill='white');buf=io.BytesIO();im.save(buf,format='PNG');z.writestr(f'i{n}.png',buf.getvalue(),compress_type=ZIP_DEFLATED)
  z.writestr(('a' if n==0 else 'b')+'.xhtml',f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Image {n}</title></head><body><a href="'+('b' if n==0 else 'c')+f'.xhtml"><img src="i{n}.png" alt="居中比例测试"/></a></body></html>')
 z.writestr('c.xhtml','<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Text</title></head><body><h1>文字分页留白</h1>'+''.join(f'<p>第 {n} 段，文字应保持从上方排版，下一页同样留白。PAGE SPACING {n}.</p>' for n in range(80))+'</body></html>')
print(p)
