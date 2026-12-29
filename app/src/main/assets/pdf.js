let parts = [];
let input;
function pushPart(value) { parts.push(value); }

async function originalPdf() {
  if (!input && parts.length) {
    input=parts.join('');
    parts=[];
  }
  return input ? PDFLib.PDFDocument.load(input, {updateMetadata:false}) : null;
}

async function inspectPdf(index) {
  try {
    const doc=await originalPdf();
    const {blocks}=readPageText(doc.getPage(index));
    OfficePdf.inspected(JSON.stringify(blocks.map(({id,text})=>({id,text}))));
  } catch(error) { OfficePdf.error(String(error)); }
}

async function savePdf(spec, preview = false) {
  try {
    const { PDFDocument, rgb, degrees } = PDFLib;
    const original=await originalPdf();
    let result;
    if (original) {
      if (original.getPageCount() === spec.length && spec.every((p,i) => p.index === i)) {
        result = original;
      } else {
        result = await PDFDocument.create();
        const pages = await result.copyPages(original, spec.map(p => p.index));
        pages.forEach(p => result.addPage(p));
      }
    } else {
      result = await PDFDocument.create();
      spec.forEach(() => result.addPage([595, 842]));
    }
    let font;
    const getFont=()=>font ?? (font=officeEmbedFont(result));
    spec.forEach((item, index) => {
      const page = result.getPage(index);
      const box = page.getCropBox();
      const angle = ((page.getRotation().angle % 360) + 360) % 360;
      const point = ([u,v]) => {
        const [x,y] = angle === 90 ? [v,u] : angle === 180 ? [1-u,v] :
          angle === 270 ? [1-v,1-u] : [u,1-v];
        return {x: box.x + x * box.width, y: box.y + y * box.height};
      };
      let key;
      if (item.changes?.length) key=replacePageText(page,item.changes,getFont);
      if (item.texts?.length) {
        if(!key) key=page.node.newFontDictionary('GLOfficeText',getFont());
        item.texts.forEach(text=>officeAddText(page,key,text,angle,point));
      }
      if(!preview) {
        item.lines.forEach(line => {
          const width = Math.min(box.width, box.height) * 0.0045;
          if (line.length === 1) page.drawCircle({...point(line[0]), size: width / 2, color: rgb(0.91,0.13,0.22)});
          for (let i = 1; i < line.length; i++) {
            page.drawLine({start:point(line[i-1]), end:point(line[i]), thickness:width, color:rgb(0.91,0.13,0.22)});
          }
        });
        page.setRotation(degrees(angle + item.rotation));
      }
    });
    const base64 = await result.saveAsBase64();
    for (let i=0; i<base64.length; i+=65536) OfficePdf.chunk(base64.slice(i,i+65536));
    OfficePdf.done();
  } catch (error) { OfficePdf.error(String(error)); }
}
