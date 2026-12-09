"""Generate CC0 fixtures for inferred image books and conservative SVG fallback."""
import io
import sys
import zipfile
from pathlib import Path
from PIL import Image, ImageDraw

out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path('work/paging-samples')
out.mkdir(parents=True, exist_ok=True)
image = Image.new('RGB', (600, 900), '#f5dfbe')
ImageDraw.Draw(image).text((100, 400), 'Hana paging regression - CC0', fill='black')
raw = io.BytesIO()
image.save(raw, 'PNG')

def epub(name, bodies, fixed=False, viewport=False):
    with zipfile.ZipFile(out / (name + '.epub'), 'w') as z:
        z.writestr('mimetype', 'application/epub+zip')
        z.writestr('META-INF/container.xml', '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        metadata = '<meta property="rendition:layout">pre-paginated</meta>' if fixed else ''
        manifest = ''.join(f'<item id="p{i}" href="p{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(len(bodies)))
        spine = ''.join(f'<itemref idref="p{i}"/>' for i in range(len(bodies)))
        z.writestr('content.opf', f'<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">{name}</dc:identifier><dc:title>{name}</dc:title><dc:language>en</dc:language>{metadata}</metadata><manifest>{manifest}<item id="image" href="page.png" media-type="image/png"/></manifest><spine>{spine}</spine></package>')
        z.writestr('page.png', raw.getvalue())
        for i, body in enumerate(bodies):
            meta = '<meta name="viewport" content="width=600, height=900"/>' if viewport else ''
            z.writestr(f'p{i}.xhtml', f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Page {i}</title>{meta}</head><body>{body}</body></html>')

svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 600 900"><image href="page.png" width="600" height="900"/></svg>'
epub('ScanWithColophons', [svg] + ['<img src="page.png"/>'] * 29 + ['<p>Colophon</p>'] * 3)
epub('IllustratedNovel', ['<img src="page.png"/>'] + ['<p>Reading regression. ' + 'Long text. ' * 1000 + '</p>'] * 6)
epub('UndeclaredViewport', ['<p style="position:absolute;top:100px">Page</p>'] * 5, viewport=True)
epub('CroppedSvg', ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 300 900"><image href="page.png" width="600" height="900"/></svg>'] * 2, fixed=True)
epub('LinkedImage', ['<a href="p1.xhtml"><img src="page.png"/></a>', '<p>Target</p>'], fixed=True)
print(out.resolve())
