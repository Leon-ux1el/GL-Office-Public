package gl.office;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

final class Formats {
    static final int MAX_FILE = 24 * 1024 * 1024;
    static final int MAX_ROWS = 500, MAX_COLS = 52;
    static final int MAX_SLIDES = 100;
    static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String CONTENT = "application/vnd.openxmlformats-officedocument.";
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String S = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
    static final int BOLD=1, ITALIC=2, UNDERLINE=4;

    static final class Sheet {
        final String name;
        final LinkedHashMap<String,String> cells = new LinkedHashMap<>();
        int rows=20, cols=8;
        Sheet(String name) { this.name=name; }
    }
    static final class Slide {
        String title, body;
        int color;
        Slide(String title, String body, int color) { this.title=title; this.body=body; this.color=color; }
    }
    static String cellName(int row, int col) {
        return (col < 26 ? "" : "A") + (char)('A'+col%26) + (row+1);
    }
    static int row(String ref) { return Integer.parseInt(ref.replaceFirst("^[A-Z]+", ""))-1; }
    static int col(String ref) {
        int value=0;
        for (int i=0; i<ref.length() && Character.isLetter(ref.charAt(i)); i++) value=26*value+ref.charAt(i)-'A'+1;
        return value-1;
    }
    static String xml(String s) {
        StringBuilder out=new StringBuilder();
        s.codePoints().forEach(c -> {
            switch(c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                default:
                    if(c==9 || c==10 || c==13 || c>=32 && c<=0xd7ff || c>=0xe000 && c<=0xfffd || c>=0x10000) out.appendCodePoint(c);
            }
        });
        return out.toString();
    }
    static byte[] read(InputStream in, int max) throws IOException {
        if(in==null) throw new IOException("Файл недоступен");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];
        for(int n; (n=in.read(buffer))!=-1;) {
            if(out.size()+n>max) throw new IOException("Файл превышает лимит размера");
            out.write(buffer,0,n);
        }
        return out.toByteArray();
    }
    static Map<String,byte[]> unpack(byte[] data) throws IOException {
        Map<String,byte[]> files=new LinkedHashMap<>();
        int remaining=48*1024*1024;
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(data))) {
            int count=0;
            for(ZipEntry entry; (entry=zip.getNextEntry())!=null;) {
                if(++count>3000) throw new IOException("В документе слишком много компонентов");
                byte[] content=read(zip,remaining);
                remaining-=content.length;
                if(!entry.isDirectory()) files.put(entry.getName(),content);
            }
        }
        return files;
    }
    static byte[] pack(Map<String,byte[]> files) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(out)) {
            for(Map.Entry<String,byte[]> e:files.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
    static void put(Map<String,byte[]> files,String path,String text) { files.put(path,text.getBytes(StandardCharsets.UTF_8)); }
    private static String part(Map<String,byte[]> files,String path) throws IOException {
        byte[] data=files.get(path);
        if(data==null) throw new IOException("Отсутствует часть документа: "+path);
        return new String(data,StandardCharsets.UTF_8);
    }
    static Document parse(Map<String,byte[]> files,String path) throws Exception {
        byte[] data=files.get(path);
        if(data==null) throw new IOException("Не найден раздел "+path);
        DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        String source;
        if(data.length>=2 && ((data[0]&255)==255 && (data[1]&255)==254 ||
                (data[0]&255)==254 && (data[1]&255)==255)) {
            source=new String(data,StandardCharsets.UTF_16);
        } else {
            source=new String(data,StandardCharsets.UTF_8);
            if(source.startsWith("\ufeff")) source=source.substring(1);
        }
        if(source.contains("<!DOCTYPE") || source.indexOf(0)>=0) throw new IOException("Неподдерживаемая разметка XML");
        return f.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(source)));
    }
    static List<Element> all(Node root,String name) {
        NodeList list=root instanceof Document ? ((Document)root).getElementsByTagNameNS("*",name) : ((Element)root).getElementsByTagNameNS("*",name);
        List<Element> result=new ArrayList<>();
        for(int i=0;i<list.getLength();i++) result.add((Element)list.item(i));
        return result;
    }
    static Element child(Node root,String name) {
        for(Node n=root.getFirstChild(); n!=null; n=n.getNextSibling())
            if(n instanceof Element && name.equals(n.getLocalName())) return (Element)n;
        return null;
    }
    private static String value(Node root,String name) {
        Element e=child(root,name);
        return e==null ? "" : e.getTextContent();
    }
    static boolean enabled(Element root,String name) {
        Element e=child(root,name);
        if(e==null) return false;
        String value=e.getAttributeNS(W,"val");
        return !Arrays.asList("0","false","off","none").contains(value);
    }
    static String texts(Node root) {
        StringBuilder b=new StringBuilder();
        for(Element t:all(root,"t")) b.append(t.getTextContent());
        return b.toString();
    }
    static String relationship(String id,String type,String target) {
        return "<Relationship Id=\""+id+"\" Type=\""+REL+"/"+type+"\" Target=\""+target+"\"/>";
    }
    static String relationships(String body) {
        return XML+"<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"+body+"</Relationships>";
    }
    static String override(String path,String type) {
        return "<Override PartName=\"/"+path+"\" ContentType=\""+CONTENT+type+"+xml\"/>";
    }
    static Map<String,byte[]> start(String main,String overrides) {
        Map<String,byte[]> files=new LinkedHashMap<>();
        put(files,"[Content_Types].xml",XML+"<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            +"<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            +"<Default Extension=\"xml\" ContentType=\"application/xml\"/>"+overrides+"</Types>");
        put(files,"_rels/.rels",relationships(relationship("rId1","officeDocument",main)));
        return files;
    }
    static Map<String,String> related(Map<String,byte[]> files,String source) throws Exception {
        int slash=source.lastIndexOf('/');
        String dir=source.substring(0,slash+1);
        String relPath=dir+"_rels/"+source.substring(slash+1)+".rels";
        Map<String,String> refs=new HashMap<>();
        for(Element r:all(parse(files,relPath),"Relationship")) {
            if("External".equals(r.getAttribute("TargetMode"))) continue;
            String target=r.getAttribute("Target");
            java.net.URI uri=new java.net.URI("/"+dir).resolve(target).normalize();
            String path=uri.getPath();
            if(uri.getScheme()==null && uri.getAuthority()==null && path!=null && path.startsWith("/"))
                refs.put(r.getAttribute("Id"),path.substring(1));
        }
        return refs;
    }
    static String ref(Element e) {
        String id=e.getAttributeNS(REL,"id");
        return id.isEmpty()?e.getAttributeNS("http://purl.oclc.org/ooxml/officeDocument/relationships","id"):id;
    }

    static List<Sheet> openBook(byte[] bytes) throws Exception {
        Map<String,byte[]> files=unpack(bytes);
        String path="xl/workbook.xml";
        Map<String,String> refs=related(files,path);
        List<String> strings=new ArrayList<>();
        if(files.containsKey("xl/sharedStrings.xml"))
            for(Element si:all(parse(files,"xl/sharedStrings.xml"),"si")) strings.add(texts(si));
        List<Sheet> sheets=new ArrayList<>();
        for(Element e:all(parse(files,path),"sheet")) {
            if(sheets.size()==30) throw new IOException("Поддерживается до 30 листов");
            Sheet sheet=new Sheet(e.getAttribute("name"));
            for(Element c:all(parse(files,refs.get(ref(e))),"c")) {
                String address=c.getAttribute("r");
                if(!address.matches("[A-Z]{1,3}[1-9][0-9]{0,6}")) throw new IOException("Неизвестный адрес ячейки");
                String val=value(c,"v");
                String formula=value(c,"f");
                if(!formula.isEmpty()) val="="+formula;
                else if("inlineStr".equals(c.getAttribute("t"))) val=literal(texts(c));
                else if("s".equals(c.getAttribute("t")) && !val.isEmpty()) val=literal(strings.get(Integer.parseInt(val)));
                else if("b".equals(c.getAttribute("t"))) val="1".equals(val)?"TRUE":"FALSE";
                if(val.isEmpty()) continue;
                int row=row(address), col=col(address);
                if(row>=MAX_ROWS || col>=MAX_COLS) throw new IOException("Данные выходят за пределы 500 строк или 52 столбцов");
                sheet.cells.put(address,val);
                sheet.rows=Math.max(sheet.rows,row+1);
                sheet.cols=Math.max(sheet.cols,col+1);
            }
            sheets.add(sheet);
        }
        if(sheets.isEmpty()) throw new IOException("В книге нет листов");
        return sheets;
    }
    static byte[] saveBook(List<Sheet> sheets) throws Exception {
        String path="xl/workbook.xml";
        StringBuilder overrides=new StringBuilder(override(path,"spreadsheetml.sheet.main"));
        StringBuilder book=new StringBuilder(XML+"<workbook xmlns=\""+S+"\" xmlns:r=\""+REL+"\"><sheets>");
        StringBuilder rels=new StringBuilder();
        for(int i=1;i<=sheets.size();i++) {
            overrides.append(override("xl/worksheets/sheet"+i+".xml","spreadsheetml.worksheet"));
            book.append("<sheet name=\"").append(xml(sheets.get(i-1).name)).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
            rels.append(relationship("rId"+i,"worksheet","worksheets/sheet"+i+".xml"));
        }
        Map<String,byte[]> files=start(path,overrides.toString());
        put(files,path,book.append("</sheets><calcPr calcMode=\"auto\" fullCalcOnLoad=\"1\"/></workbook>").toString());
        put(files,"xl/_rels/workbook.xml.rels",relationships(rels.toString()));
        for(int i=0;i<sheets.size();i++) {
            Sheet sheet=sheets.get(i);
            StringBuilder data=new StringBuilder(XML+"<worksheet xmlns=\""+S+"\"><sheetData>");
            Formula engine=new Formula(sheet.cells);
            for(int r=0;r<sheet.rows;r++) {
                StringBuilder cells=new StringBuilder();
                for(int c=0;c<sheet.cols;c++) {
                    String address=cellName(r,c);
                    String val=sheet.cells.get(address);
                    if(val==null || val.isEmpty()) continue;
                    cells.append("<c r=\"").append(address).append('"');
                    if(val.startsWith("=") && val.length()>1) {
                        String computed=engine.display(address);
                        cells.append("><f>").append(xml(val.substring(1))).append("</f>");
                        if(Formula.number(computed)) cells.append("<v>").append(computed).append("</v>");
                    } else if(Formula.number(val) && !val.matches("[+-]?0[0-9]+")) cells.append("><v>").append(val).append("</v>");
                    else cells.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(unquote(val))).append("</t></is>");
                    cells.append("</c>");
                }
                if(cells.length()>0) data.append("<row r=\"").append(r+1).append("\">").append(cells).append("</row>");
            }
            put(files,"xl/worksheets/sheet"+(i+1)+".xml",data.append("</sheetData></worksheet>").toString());
        }
        return pack(files);
    }

    static final int[] SLIDE_COLORS={0xff101d36,0xff0f413d,0xff402768,0xff752839};
    static List<Slide> openSlides(byte[] bytes) throws Exception {
        Map<String,byte[]> files=unpack(bytes);
        String path="ppt/presentation.xml";
        Map<String,String> refs=related(files,path);
        List<Slide> slides=new ArrayList<>();
        for(Element item:all(parse(files,path),"sldId")) {
            if(slides.size()==MAX_SLIDES) throw new IOException("Поддерживается до 100 слайдов");
            Document slide=parse(files,refs.get(ref(item)));
            List<String> shapes=new ArrayList<>();
            for(Element shape:all(slide,"sp")) {
                Element body=child(shape,"txBody");
                if(body==null) continue;
                List<String> lines=new ArrayList<>();
                for(Element p:all(body,"p")) lines.add(texts(p));
                shapes.add(String.join("\n",lines));
            }
            int color=SLIDE_COLORS[0];
            List<Element> bg=all(slide,"bg");
            if(!bg.isEmpty()) {
                List<Element> rgb=all(bg.get(0),"srgbClr");
                if(!rgb.isEmpty() && rgb.get(0).getAttribute("val").matches("[0-9a-fA-F]{6}"))
                    color=0xff000000|Integer.parseInt(rgb.get(0).getAttribute("val"),16);
            }
            slides.add(new Slide(shapes.isEmpty()?"":shapes.remove(0),String.join("\n",shapes),color));
        }
        if(slides.isEmpty()) throw new IOException("В файле нет слайдов");
        return slides;
    }
    static byte[] saveSlides(List<Slide> slides,byte[] template) throws Exception {
        Map<String,byte[]> files=unpack(template);
        String relPath="ppt/_rels/presentation.xml.rels";
        String slideBase=part(files,"ppt/slides/slide1.xml");
        String slideRels=relationships(relationship("rId1","slideLayout","../slideLayouts/slideLayout1.xml"));
        StringBuilder ids=new StringBuilder(), rels=new StringBuilder(), types=new StringBuilder();
        for(int i=0;i<slides.size();i++) {
            int number=i+1;
            Slide slide=slides.get(i);
            String path="ppt/slides/slide"+number+".xml";
            String id="rId"+(i+20);
            ids.append("<p:sldId id=\"").append(i+256).append("\" r:id=\"").append(id).append("\"/>");
            rels.append(relationship(id,"slide","slides/slide"+number+".xml"));
            types.append(override(path,"presentationml.slide"));
            String bg="<p:bg><p:bgPr><a:solidFill><a:srgbClr val=\""
                +String.format(Locale.ROOT,"%06X",slide.color&0xffffff)+"\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>";
            String content=slideBase.replace("<p:spTree>",bg+"<p:spTree>").replace("</p:spTree>",
                shape(2,slide.title,650000,4600,1350000)+shape(3,slide.body,2310000,2750,3650000)+"</p:spTree>");
            put(files,path,content);
            put(files,"ppt/slides/_rels/slide"+number+".xml.rels",slideRels);
        }
        put(files,"ppt/presentation.xml",part(files,"ppt/presentation.xml").replaceAll("<p:sldIdLst>.*?</p:sldIdLst>","<p:sldIdLst>"+ids+"</p:sldIdLst>"));
        put(files,relPath,part(files,relPath).replaceAll("<Relationship Id=\"rId2\"[^>]*/>",rels.toString()));
        String typePath="[Content_Types].xml";
        put(files,typePath,part(files,typePath).replace(override("ppt/slides/slide1.xml","presentationml.slide"),types.toString())
            .replace(override("ppt/notesSlides/notesSlide1.xml","presentationml.notesSlide"),""));
        files.remove("ppt/notesSlides/notesSlide1.xml");
        files.remove("ppt/notesSlides/_rels/notesSlide1.xml.rels");
        return pack(files);
    }
    private static String shape(int id,String text,int y,int font,int height) {
        StringBuilder body=new StringBuilder();
        for(String line:text.split("\n",-1))
            body.append("<a:p><a:r><a:rPr lang=\"ru-RU\" sz=\"").append(font).append("\" b=\"").append(id==2?1:0)
                .append("\"><a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill></a:rPr><a:t xml:space=\"preserve\">")
                .append(xml(line)).append("</a:t></a:r></a:p>");
        return "<p:sp><p:nvSpPr><p:cNvPr id=\""+id+"\" name=\"Text "+id+"\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>"
            +"<p:spPr><a:xfrm><a:off x=\"760000\" y=\""+y+"\"/><a:ext cx=\"10600000\" cy=\""+height+"\"/></a:xfrm>"
            +"<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>"
            +"<p:txBody><a:bodyPr wrap=\"square\"><a:normAutofit/></a:bodyPr><a:lstStyle/>"+body+"</p:txBody></p:sp>";
    }

    static List<Sheet> openCsv(String csv) throws IOException {
        if(csv.startsWith("\ufeff")) csv=csv.substring(1);
        char delimiter=',';
        boolean quoted=false;
        for(int i=0;i<csv.length();i++) {
            char c=csv.charAt(i);
            if(c=='"') quoted=!quoted;
            if(!quoted && (c=='\n' || c=='\r' || c==',')) break;
            if(!quoted && c==';') { delimiter=';'; break; }
        }
        Sheet sheet=new Sheet("Лист 1");
        int r=0,c=0;
        StringBuilder field=new StringBuilder();
        quoted=false;
        for(int i=0;i<=csv.length();i++) {
            boolean end=i==csv.length();
            char ch=end?'\n':csv.charAt(i);
            if(ch=='"' && !end) {
                if(quoted && i+1<csv.length() && csv.charAt(i+1)=='"') { field.append('"'); i++; }
                else if(quoted || field.length()==0) quoted=!quoted;
                else field.append(ch);
            } else if(!quoted && (ch==delimiter || ch=='\r' || ch=='\n')) {
                if(r>=MAX_ROWS || c>=MAX_COLS) {
                    if(end && field.length()==0 && c==0) break;
                    throw new IOException("CSV выходит за пределы 500 × 52");
                }
                if(field.length()>0) {
                    String text=field.toString();
                    sheet.cells.put(cellName(r,c),Formula.number(text)?text:literal(text));
                }
                sheet.rows=Math.max(sheet.rows,r+1);
                sheet.cols=Math.max(sheet.cols,c+1);
                field.setLength(0);
                if(ch==delimiter) c++;
                else { r++; c=0; if(ch=='\r' && i+1<csv.length() && csv.charAt(i+1)=='\n') i++; }
            } else if(!end) field.append(ch);
        }
        if(quoted) throw new IOException("Незакрытая кавычка в CSV");
        return new ArrayList<>(Collections.singletonList(sheet));
    }
    private static String literal(String value) {
        return value.startsWith("=") || value.startsWith("'") || Formula.number(value) ? "'"+value : value;
    }
    static String unquote(String value) { return value.startsWith("'")?value.substring(1):value; }
    static byte[] saveCsv(Sheet sheet) {
        int rows=0, cols=0;
        for(String name:sheet.cells.keySet()) { rows=Math.max(rows,row(name)+1); cols=Math.max(cols,col(name)+1); }
        StringBuilder csv=new StringBuilder("\ufeff");
        Formula engine=new Formula(sheet.cells);
        for(int r=0;r<rows;r++) {
            for(int c=0;c<cols;c++) {
                if(c>0) csv.append(',');
                String name=cellName(r,c);
                String value=engine.display(name);
                String trimmed=value.trim();
                if(!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0))>=0 && !Formula.number(trimmed)) value="'"+value;
                if(value.indexOf(',')>=0 || value.indexOf('"')>=0 || value.indexOf('\n')>=0 || value.indexOf('\r')>=0)
                    csv.append('"').append(value.replace("\"","\"\"")).append('"');
                else csv.append(value);
            }
            csv.append("\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

}
