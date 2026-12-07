from pathlib import Path
from PIL import Image,ImageDraw,ImageOps
root=Path(__file__).resolve().parent.parent
source=Image.open(root/'artwork/icon-foreground.png').convert('RGBA')
source=source.crop(source.getchannel('A').point(lambda a:255 if a>16 else 0).getbbox())
def glyph(canvas,width):
 mark=ImageOps.contain(source,(round(width),round(width)),Image.Resampling.LANCZOS)
 canvas.alpha_composite(mark,((canvas.width-mark.width)//2,(canvas.height-mark.height)//2))
foreground=Image.new('RGBA',(432,432));glyph(foreground,432*.56)
foreground.save(root/'app/src/main/res/drawable/ic_launcher_foreground.png')
def icon(size,round_icon=False):
 canvas=Image.new('RGBA',(size,size));d=ImageDraw.Draw(canvas)
 if round_icon:d.ellipse((0,0,size-1,size-1),fill='#E9E2F6')
 else:d.rounded_rectangle((0,0,size-1,size-1),radius=round(size*.23),fill='#E9E2F6')
 glyph(canvas,size*.84)
 return canvas
icon(512).save(root/'icon-512.png')
for density,size in [('mdpi',48),('hdpi',72),('xhdpi',96),('xxhdpi',144),('xxxhdpi',192)]:
 folder=root/f'app/src/main/res/mipmap-{density}'
 icon(size).save(folder/'ic_launcher.png');icon(size,True).save(folder/'ic_launcher_round.png')
print('Adaptive foreground and all launcher densities generated')
