const pdfName = name => PDFLib.PDFName.of(name);
const byteString = bytes => {
  let value = '';
  for (let i=0; i<bytes.length; i+=8192) value += String.fromCharCode(...bytes.subarray(i,i+8192));
  return value;
};
const rawString = value => Uint8Array.from(value, char => char.charCodeAt(0));
const streamText = stream => byteString(PDFLib.decodePDFRawStream(stream).decode());
const white = /[\x00\t\n\f\r ]/;
const delimiter = /[\x00\t\n\f\r ()<>\[\]{}/%]/;
const pdfNumber = /^[+-]?(?:\d+\.?\d*|\.\d+)$/;

function* pdfTokens(source) {
  for (let i=0; i<source.length;) {
    const start=i, c=source[i++];
    if (white.test(c)) continue;
    if (c==='%') { while (i<source.length && !/[\r\n]/.test(source[i])) i++; continue; }
    let bytes;
    if (c==='(') {
      bytes=[];
      let level=1;
      while (i<source.length && level) {
        let char=source[i++];
        if (char==='\\') {
          char=source[i++];
          if (char==='\r' || char==='\n') { if (char==='\r' && source[i]==='\n') i++; continue; }
          if (/[0-7]/.test(char) && char!==undefined) {
            let octal=char;
            while (octal.length<3 && i<source.length && /[0-7]/.test(source[i])) octal+=source[i++];
            bytes.push(parseInt(octal,8)&255); continue;
          }
          char=({n:'\n',r:'\r',t:'\t',b:'\b',f:'\f'})[char] ?? char;
        } else {
          if (char==='(') level++;
          if (char===')' && --level===0) break;
          if (char==='\r') { if (source[i]==='\n') i++; char='\n'; }
        }
        if (char===undefined) throw new Error('PDF string');
        bytes.push(char.charCodeAt(0));
      }
      if (level) throw new Error('PDF string');
    } else if (c==='<' && source[i]!=='<') {
      const end=source.indexOf('>',i);
      if (end<0) throw new Error('PDF hex');
      let hex=source.slice(i,end).replace(/[\x00\t\n\f\r ]/g,'');
      if (!/^[a-f\d]*$/i.test(hex)) throw new Error('PDF hex');
      if (hex.length%2) hex+='0';
      bytes=(hex.match(/../g) || []).map(value => parseInt(value,16));
      i=end+1;
    } else if ((c==='<' || c==='>') && source[i]===c) i++;
    else if (c==='/' || !delimiter.test(c)) {
      while (i<source.length && !delimiter.test(source[i])) i++;
    }
    yield {start,end:i, value:source.slice(start,i), bytes};
  }
}

function unicodeDecoder(font) {
  if (!font) return null;
  const {PDFRawStream,PDFName}=PDFLib;
  const cmap=font.lookupMaybe(pdfName('ToUnicode'),PDFRawStream);
  if (cmap) {
    const src=streamText(cmap);
    if (src.length>1_000_000) return null;
    const mappings=new Map();
    const unicode=value => value.match(/.{4}/g)?.map(code => String.fromCharCode(parseInt(code,16))).join('') || '';
    for (const section of src.matchAll(/beginbfchar\b([\s\S]*?)endbfchar/g)) {
      for (const pair of section[1].matchAll(/<([\da-f]+)>\s*<([\da-f]+)>/gi))
        mappings.set(pair[1].toUpperCase(),unicode(pair[2]));
    }
    for (const section of src.matchAll(/beginbfrange\b([\s\S]*?)endbfrange/g)) {
      for (const row of section[1].matchAll(/<([\da-f]+)>\s*<([\da-f]+)>\s*(?:<([\da-f]+)>|\[([^\]]*)\])/gi)) {
        if(row[1].length>8 || row[1].length!==row[2].length) continue;
        const start=parseInt(row[1],16), end=parseInt(row[2],16);
        if(end<start || end-start>8192 || mappings.size+end-start>16000) continue;
        const values=row[4] && Array.from(row[4].matchAll(/<([\da-f]+)>/gi),m => m[1]);
        for(let i=start;i<=end;i++) {
          const target=values ? values[i-start] : (row[3].length<=8 ? officeHex(parseInt(row[3],16)+i-start,row[3].length) : null);
          if(target) mappings.set(officeHex(i,row[1].length),unicode(target));
        }
      }
    }
    const lengths=Array.from(new Set(Array.from(mappings.keys(),k => k.length/2))).sort((a,b)=>b-a);
    return bytes => {
      let result='';
      for(let i=0;i<bytes.length;) {
        let found=false;
        for(const n of lengths) {
          if(i+n>bytes.length) continue;
          const key=bytes.slice(i,i+n).map(b=>officeHex(b,2)).join('');
          const value=mappings.get(key);
          if(value) { result+=value; i+=n; found=true; break; }
        }
        if(!found) return null;
      }
      return result;
    };
  }
  const encoding=font.lookup(pdfName('Encoding'));
  const base=font.lookupMaybe(pdfName('BaseFont'),PDFName)?.toString() || '';
  if (encoding instanceof PDFName && encoding.toString()==='/WinAnsiEncoding') {
    const decoder=new TextDecoder('windows-1252');
    return bytes => decoder.decode(Uint8Array.from(bytes));
  }
  if (encoding===undefined && /^\/(?:Helvetica|Times|Courier)/.test(base))
    return bytes => bytes.every(b=>b<128)?String.fromCharCode(...bytes):null;
  return null;
}

function readPageText(page) {
  const {PDFArray, PDFRawStream, PDFDict}=PDFLib;
  const context=page.doc.context;
  const contents=page.node.Contents();
  const raw=page.node.get(pdfName('Contents'));
  const refs=contents instanceof PDFArray ? contents.asArray() : raw ? [raw] : [];
  const fonts=page.node.Resources()?.lookupMaybe(pdfName('Font'),PDFDict);
  const decoders=new Map();
  const streams=[], blocks=[];
  const fontStack=[], marked=[];
  let font=null, block=null, mode='0';
  for(let index=0;index<refs.length;index++) {
    const stream=context.lookup(refs[index]);
    if(!(stream instanceof PDFRawStream)) break;
    let source;
    try { source=streamText(stream); } catch (_) { break; }
    if(source.length>3_000_000 || blocks.length>=300) break;
    streams[index]=source;
    const initial=blocks.length;
    let args=[], depth=0;
    try {
      for(const token of pdfTokens(source)) {
        const v=token.value;
        if(v==='[' || v==='<<') depth++;
        if(v===']' || v==='>>') depth--;
        if(depth || token.bytes || pdfNumber.test(v) || ['[',']','<<','>>','true','false','null'].includes(v) || v.startsWith('/')) {
          if(args.length>=10000 || depth<0) throw new Error('PDF operands');
          args.push(token);
          continue;
        }
        if(v==='BI') throw new Error('PDF inline image');
        if(v==='q') fontStack.push({font,mode});
        if(v==='Q') {
          const prev=fontStack.pop();
          font=prev?.font ?? null; mode=prev?.mode ?? '0';
        }
        if(v==='BMC' || v==='BDC') marked.push(v==='BDC' && (args[1]?.value!=='<<' || args.some(t=>t.value==='/ActualText')));
        if(v==='EMC') marked.pop();
        if(v==='Tf' && args.length===2 && args[0].value.startsWith('/') && pdfNumber.test(args[1].value))
          font={name:args[0].value,size:args[1].value};
        if(v==='Tr' && args.length===1) mode=args[0].value;
        if(v==='BT') block={index, reset:true, runs:[]};
        if(block && ['Tm','Td','TD','T*'].includes(v)) block.reset=true;
        if(block && ['Tj','TJ',"'",'"'].includes(v)) {
          if(block.run && (block.reset || v==="'" || v==='"') && block.runs.length<300) block.runs.push(block.run);
          block.run=null;
          block.reset=false;
          if(block.index===index && font && Number(mode)===0 && !marked.includes(true) &&
              Number(font.size)!==0 && Number.isFinite(Number(font.size)) && (v==='Tj' || v==='TJ')) {
            const segments=v==='Tj' && args.length===1 && args[0].bytes ? args :
              v==='TJ' && args[0]?.value==='[' && args[args.length-1]?.value===']' &&
                args.slice(1,-1).every(t=>t.bytes || pdfNumber.test(t.value)) ? args.filter(t=>t.bytes) : [];
            if(segments.length) {
              if(!decoders.has(font.name)) {
                const dict=fonts?.lookupMaybe(pdfName(font.name.slice(1)),PDFDict);
                decoders.set(font.name,unicodeDecoder(dict));
              }
              const decode=decoders.get(font.name);
              const strings=decode ? segments.map(t=>decode(t.bytes)) : [];
              if(strings.length && strings.every(t=>t!==null)) {
                const text=strings.join('');
                if(text.trim() && text.length<=500 && !/[\x00-\x1F]/.test(text))
                  block.run={id:index+':'+args[0].start, start:args[0].start, end:token.end, text,font};
              }
            }
          }
        }
        if(v==='ET') {
          if(block?.index===index) {
            if(block.run) block.runs.push(block.run);
            blocks.push(...block.runs.slice(0,300-blocks.length));
          }
          block=null;
        }
        args=[];
      }
      if(depth!==0 || args.length) throw new Error('PDF incomplete stream');
    } catch (_) {
      blocks.length=initial;
      break;
    }
  }
  return {refs,streams,blocks,fonts};
}

function replacePageText(page, changes, getFont) {
  const {refs,streams,blocks,fonts}=readPageText(page);
  const edits=new Map();
  for(const item of changes) {
    const hit=blocks.find(run=>run.id===item.id && run.text===item.original);
    if(!hit) throw new Error('Текстовый блок больше недоступен для замены');
    const index=Number(hit.id.split(':')[0]);
    if(!edits.has(index)) edits.set(index,[]);
    edits.get(index).push({...hit,value:item.value});
  }
  const key=fonts?.uniqueKey('GLOfficeText') || pdfName('GLOfficeText');
  const context=page.doc.context;
  for(const [index, entries] of edits) {
    let source=streams[index];
    for(const edit of entries.sort((a,b)=>b.start-a.start)) {
      const {name,size}=edit.font;
      const replacement=edit.value ? key+' '+size+' Tf <'+officeEncode(edit.value)+'> Tj '+name+' '+size+' Tf' : '<> Tj';
      source=source.slice(0,edit.start)+replacement+source.slice(edit.end);
    }
    refs[index]=context.register(context.flateStream(rawString(source)));
  }
  page.node.set(pdfName('Contents'),context.obj(refs));
  page.node.setFontDictionary(key,getFont());
  return key;
}
