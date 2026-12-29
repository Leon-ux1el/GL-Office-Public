"""Regenerate bundled OFL font subsets from Debian fonts-liberation (fontTools)."""
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools import subset
import base64,io,logging
logging.getLogger('fontTools').setLevel(logging.ERROR)
src=Path('/usr/share/fonts/truetype/liberation');dst=Path(__file__).resolve().parents[1]/'app/src/main/assets/fonts';dst.mkdir(exist_ok=True);css=[]
for family,alias in [('Sans','Arial'),('Serif','Times New Roman'),('Mono','Courier New')]:
 for style,weight,slant in [('Regular','normal','normal'),('Bold','bold','normal'),('Italic','normal','italic'),('BoldItalic','bold','italic')]:
  font=TTFont(src/f'Liberation{family}-{style}.ttf')
  for name in font['name'].names:
   if name.nameID in (1,3,4,6,16,18,21):
    text=name.toUnicode().replace('Liberation','GLOffice')
    name.string=text.encode(name.getEncoding(),errors='replace')
  ss=subset.Subsetter();ss.populate(unicodes=list(range(0x20,0x530))+list(range(0x2000,0x2070))+list(range(0x20a0,0x20d0))+list(range(0x2100,0x214f))+list(range(0x2190,0x2200)));ss.subset(font);font.flavor='woff';out=io.BytesIO();font.save(out)
  css.append("@font-face{font-family:'"+alias+"';font-style:"+slant+";font-weight:"+weight+";src:url(data:font/woff;base64,"+base64.b64encode(out.getvalue()).decode()+") format('woff')}")
(dst/'office-fonts.css').write_text('\n'.join(css));(dst/'LICENSE.txt').write_bytes(Path('/usr/share/doc/fonts-liberation/copyright').read_bytes());(dst/'MODIFICATIONS.txt').write_text('GLOffice Sans/Serif/Mono: glyph subsets of Liberation Fonts, converted to WOFF and renamed. Distributed under SIL OFL 1.1. CSS Arial, Times New Roman and Courier New aliases provide metric-compatible substitutes, not Microsoft font files.\n')
