"""Check JSONL produced by LibraryRegressionRunner for paging fixtures."""
import json
import sys
from pathlib import Path

rows = {r['file']: r for line in Path(sys.argv[1]).read_text(encoding='utf-8').splitlines() if (r := json.loads(line))}
expected = {
    'ScanWithColophons.epub': (True, 33, 30),
    'IllustratedNovel.epub': (False, 7, None),
    'UndeclaredViewport.epub': (True, 5, 0),
    'CroppedSvg.epub': (True, 2, 0),
    'LinkedImage.epub': (True, 2, 0),
}
for name, (fixed, spine, images) in expected.items():
    row = rows[name]
    assert row['status'] == 'pass' and row['fixed'] == fixed and row['spine'] == spine, row
    if images is not None:
        assert row['native_images'] == images and row['pages'] == spine, row
    print('PASS', name)
