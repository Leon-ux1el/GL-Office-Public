const officeWidths = new Map(officeFontData.glyphs.map(([code,,width]) => [code,width]));
const officeHex = (n, count = 4) => n.toString(16).toUpperCase().padStart(count, '0');

function officeEncode(text) {
  let hex = '';
  for (const char of text) {
    const code = char.codePointAt(0);
    if (!officeWidths.has(code)) throw new Error('Шрифт PDF не поддерживает символ «' + char + '»');
    hex += officeHex(code);
  }
  return hex;
}

function officeEmbedFont(doc) {
  const ctx = doc.context;
  const { PDFString } = PDFLib;
  const binary = Uint8Array.from(atob(officeFontData.data), c => c.charCodeAt(0));
  const fontFile = ctx.register(ctx.flateStream(binary, {Length1: binary.length}));
  const [x0,y0,x1,y1,ascent,descent] = officeFontData.dims;
  const descriptor = ctx.register(ctx.obj({
    Type:'FontDescriptor', FontName:'GLOfficeSans', FontBBox:[x0,y0,x1,y1], Flags:32,
    ItalicAngle:0, Ascent:ascent, Descent:descent, CapHeight:730, StemV:80, FontFile2:fontFile
  }));
  const lastCode = Math.max(...officeWidths.keys());
  const map = new Uint8Array((lastCode+1)*2);
  const widths = [];
  for (const [code,glyph,width] of officeFontData.glyphs) {
    map[code*2] = glyph >> 8;
    map[code*2+1] = glyph & 255;
    widths.push(code,[width]);
  }
  const system = {Registry:PDFString.of('Adobe'), Ordering:PDFString.of('Identity'), Supplement:0};
  const cid = ctx.register(ctx.obj({
    Type:'Font', Subtype:'CIDFontType2', BaseFont:'GLOfficeSans', CIDSystemInfo:system, FontDescriptor:descriptor,
    CIDToGIDMap:ctx.register(ctx.flateStream(map)), W:widths, DW:1000
  }));
  const glyphs = officeFontData.glyphs;
  let unicode = '/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n' +
    '/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n' +
    '/CMapName /GLUnicode def\n/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n';
  for (let offset=0; offset<glyphs.length; offset+=100) {
    const group=glyphs.slice(offset,offset+100);
    unicode += group.length+' beginbfchar\n'+group.map(([n]) => '<'+officeHex(n)+'> <'+officeHex(n)+'>').join('\n')+'\nendbfchar\n';
  }
  unicode += 'endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n';
  return ctx.register(ctx.obj({Type:'Font', Subtype:'Type0', BaseFont:'GLOfficeSans', Encoding:'Identity-H',
    DescendantFonts:[cid], ToUnicode:ctx.register(ctx.flateStream(unicode))}));
}

function officeAddText(page, key, item, angle, point) {
  const { pushGraphicsState, popGraphicsState, beginText, endText, setFontAndSize, setTextMatrix,
    setFillingRgbColor, showText, PDFHexString } = PDFLib;
  const box = page.getCropBox();
  const turned = angle % 180 !== 0;
  const width = turned ? box.height : box.width;
  const height = turned ? box.width : box.height;
  const max = width*(1-item.x)-5;
  if (max<item.size) throw new Error('Выбери место левее на странице');
  const output=[];
  for (const paragraph of item.text.split('\n')) {
    let line='', lineWidth=0;
    for (const char of paragraph) {
      const code = char.codePointAt(0);
      if (!officeWidths.has(code)) officeEncode(char);
      const charWidth = officeWidths.get(code)*item.size/1000;
      if (lineWidth+charWidth>max && line) { output.push(line); line=''; lineWidth=0; }
      line += char; lineWidth += charWidth;
    }
    output.push(line);
  }
  const radians = angle*Math.PI/180;
  const c=Math.cos(radians), s=Math.sin(radians);
  const ops=[pushGraphicsState(),
    setFillingRgbColor(...(item.color===1?[0.08,0.29,0.65]:item.color===2?[0.70,0.09,0.16]:[0,0,0]))];
  let y = item.y + item.size/height;
  for (const line of output) {
    if (y>1-2/height) throw new Error('Текст выходит за нижний край страницы');
    const p=point([item.x,y]);
    ops.push(beginText(),setFontAndSize(key,item.size),setTextMatrix(c,s,-s,c,p.x,p.y),showText(PDFHexString.of(officeEncode(line))),endText());
    y += item.size*1.26/height;
  }
  ops.push(popGraphicsState());
  page.pushOperators(...ops);
}
