# Self-created CC0 complex fixed-layout fixture.
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED, ZIP_STORED
out=Path(__file__).resolve().parents[1]/'samples/HanaComplexFixed.epub'
with ZipFile(out,'w') as z:
 z.writestr('mimetype','application/epub+zip',compress_type=ZIP_STORED)
 z.writestr('META-INF/container.xml','<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',compress_type=ZIP_DEFLATED)
 z.writestr('OEBPS/content.opf','''<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="u"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="u">hana-complex-fixed-cc0</dc:identifier><dc:title>Hana Complex Fixed CC0</dc:title><meta property="rendition:layout">pre-paginated</meta></metadata><manifest><item id="p0" href="page0.xhtml" media-type="application/xhtml+xml"/><item id="p1" href="page1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="p0"/><itemref idref="p1"/></spine></package>''',compress_type=ZIP_DEFLATED)
 for n in range(2):
  color=['#b8e5d4','#f6cebc'][n];other=1-n;label=['NEXT-COMPLEX','BACK-COMPLEX'][n]
  z.writestr(f'OEBPS/page{n}.xhtml',f'''<html xmlns="http://www.w3.org/1999/xhtml"><head><meta name="viewport" content="width=600,height=900"/><style>body{{margin:0;background:{color};font-family:sans-serif}}h1{{font-size:36px;margin:20px}}a{{position:absolute;top:180px;left:50px;background:white;padding:20px;font-size:26px;color:#302a40}}svg{{width:600px;height:900px}}</style></head><body><h1 id="t">COMPLEX-{n}</h1><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 600 900"><rect x="30" y="260" width="540" height="400" fill="#a2b9de"/><circle cx="300" cy="450" r="130" fill="#fff6e6"/><text x="130" y="470" font-size="40">VECTOR-{n}</text></svg><a href="page{other}.xhtml#t">{label}</a></body></html>''',compress_type=ZIP_DEFLATED)
print(out)
