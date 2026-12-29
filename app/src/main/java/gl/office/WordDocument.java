package gl.office;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import java.util.*;
import java.io.IOException;
import static gl.office.Formats.*;

final class WordDocument {
    static final int STRIKE=16, SUPER=32, SUB=64;
    static final char OBJECT='\ufffc';
    static final String PATH="word/document.xml";
    static final String NS=XML+"<w:";
    static final String WNS=" xmlns:w=\""+W+"\"";
    static final String DOC_NS=WNS+" xmlns:r=\""+REL+"\""
        +" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
        +" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
        +" xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"";
    static final int MAX_TEXT=1_000_000;
    static final class Style {
        static final Style DEFAULT=new Style(0,12,"","","","");
        final int flags, size;
        final String font, color, highlight, link;
        Style(int flags,int size,String font,String color,String highlight,String link) {
            this.flags=flags; this.size=size; this.font=font; this.color=color; this.highlight=highlight; this.link=link;
        }
        Style withFlags(int value) { return new Style(value,size,font,color,highlight,link); }
        Style withSize(int value) { return new Style(flags,value,font,color,highlight,link); }
        Style withFont(String value) { return new Style(flags,size,value,color,highlight,link); }
        Style withColor(String value) { return new Style(flags,size,font,value,highlight,link); }
        Style withHighlight(String value) { return new Style(flags,size,font,color,value,link); }
        Style withLink(String value) { return new Style(flags,size,font,color,highlight,value); }
        boolean same(Style other) { return flags==other.flags && size==other.size && font.equals(other.font)
            && color.equals(other.color) && highlight.equals(other.highlight) && link.equals(other.link); }
    }
    static final class ParagraphStyle {
        static final ParagraphStyle DEFAULT=new ParagraphStyle("left",240,0,0,0);
        final String align;
        final int spacing, indent, list, heading;
        ParagraphStyle(String align,int spacing,int indent,int list,int heading) {
            this.align=align; this.spacing=spacing; this.indent=indent; this.list=list; this.heading=heading;
        }
        ParagraphStyle align(String v) { return new ParagraphStyle(v,spacing,indent,list,heading); }
        ParagraphStyle spacing(int v) { return new ParagraphStyle(align,v,indent,list,heading); }
        ParagraphStyle indent(int v) { return new ParagraphStyle(align,spacing,v,list,heading); }
        ParagraphStyle list(int v) { return new ParagraphStyle(align,spacing,indent,v,heading); }
        ParagraphStyle heading(int v) { return new ParagraphStyle(align,spacing,indent,list,v); }
        boolean plain() { return "left".equals(align) && spacing==240 && indent==0 && list==0 && heading==0; }
    }
    enum Kind { IMAGE, TABLE, BREAK, BOOKMARK, COMMENT, FOOTNOTE, ENDNOTE, DELETION }
    static final class ObjectPart {
        final Kind kind;
        final String value, author;
        final byte[] bytes;
        final int width,height;
        final List<List<String>> rows;
        private ObjectPart(Kind kind,String value,String author,byte[] bytes,int width,int height,List<List<String>> rows) {
            this.kind=kind; this.value=value; this.author=author; this.bytes=bytes; this.width=width; this.height=height; this.rows=rows;
        }
        static ObjectPart text(Kind kind,String value) { return new ObjectPart(kind,value,"",null,0,0,null); }
        static ObjectPart note(Kind kind,String value,String author) { return new ObjectPart(kind,value,author,null,0,0,null); }
        static ObjectPart comment(String value,String author) { return note(Kind.COMMENT,value,author); }
        static ObjectPart image(byte[] bytes,int width,int height,String label) { return new ObjectPart(Kind.IMAGE,label,"",bytes,width,height,null); }
        static ObjectPart table(List<List<String>> rows) { return new ObjectPart(Kind.TABLE,"","",null,0,0,rows); }
    }
    static final class Piece {
        final String text;
        final Style style;
        final ObjectPart object;
        final String insertion;
        Piece(String text,Style style) { this(text,style,null); }
        Piece(String text,Style style,String insertion) { this.text=text; this.style=style; this.insertion=insertion; object=null; }
        Piece(ObjectPart object) { this.object=object; text=""; style=Style.DEFAULT; insertion=null; }
    }
    static final class Paragraph {
        final ParagraphStyle style;
        final List<Piece> pieces=new ArrayList<>();
        Paragraph(ParagraphStyle style) { this.style=style; }
    }
    final List<Paragraph> paragraphs=new ArrayList<>();
    int columns=1, columnMode;
    boolean landscape, pageNumbers, tracking;
    String header="", footer="";

    WordDocument layoutCopy() {
        WordDocument out=new WordDocument();
        out.columns=columns; out.columnMode=columnMode; out.landscape=landscape; out.pageNumbers=pageNumbers;
        out.header=header; out.footer=footer; out.tracking=tracking;
        return out;
    }
    private static String attr(Element node,String key) {
        return node==null?"":node.getAttributeNS(W,key);
    }
    private static String val(Element node,String key) { return attr(node==null?null:child(node,key),"val"); }
    private static int integer(String v,int fallback,int min,int max) {
        try { return Math.max(min,Math.min(max,Integer.parseInt(v))); }
        catch(NumberFormatException e) { return fallback; }
    }
    private static String rgb(String text) { return text.matches("[a-fA-F0-9]{6}")?text.toUpperCase(Locale.ROOT):""; }
    static boolean linkAllowed(String link) {
        try {
            java.net.URI uri=new java.net.URI(link);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost()!=null && link.length()<=2000;
        } catch(Exception e) { return false; }
    }
    private static final Map<String,String> HIGHLIGHTS=new LinkedHashMap<>();
    static {
        HIGHLIGHTS.put("yellow","FFFF00"); HIGHLIGHTS.put("green","00FF00"); HIGHLIGHTS.put("cyan","00FFFF");
        HIGHLIGHTS.put("magenta","FF00FF"); HIGHLIGHTS.put("red","FF0000"); HIGHLIGHTS.put("blue","0000FF");
    }
    static String highlightRgb(String name) { return HIGHLIGHTS.getOrDefault(name,""); }

    static WordDocument read(byte[] bytes) throws Exception {
        Map<String,byte[]> files=unpack(bytes);
        Element body=child(parse(files,PATH).getDocumentElement(),"body");
        if(body==null) throw new IOException("В DOCX нет тела документа");
        return new Reader(files).read(body);
    }
    private static final class Reader {
        final Map<String,byte[]> files;
        final Map<String,String> refs,links=new HashMap<>(), lists=new HashMap<>();
        final Map<String,Element> comments,footnotes,endnotes;
        int size, objects;
        Reader(Map<String,byte[]> files) throws Exception {
            this.files=files;
            String relPath="word/_rels/document.xml.rels";
            refs=files.containsKey(relPath)?related(files,PATH):Collections.emptyMap();
            if(files.containsKey(relPath)) for(Element r:all(parse(files,relPath),"Relationship")) {
                String url=r.getAttribute("Target");
                if(r.getAttribute("Type").endsWith("/hyperlink") && linkAllowed(url)) links.put(r.getAttribute("Id"),url);
            }
            comments=notes(partPath("comments.xml"),"comment");
            footnotes=notes(partPath("footnotes.xml"),"footnote");
            endnotes=notes(partPath("endnotes.xml"),"endnote");
            String numbering=partPath("numbering.xml");
            if(files.containsKey(numbering)) {
                Element root=parse(files,numbering).getDocumentElement();
                Map<String,String> formats=new HashMap<>();
                for(Element n:all(root,"abstractNum")) formats.put(attr(n,"abstractNumId"),val(child(n,"lvl"),"numFmt"));
                for(Element n:all(root,"num")) lists.put(attr(n,"numId"),formats.get(val(n,"abstractNumId")));
            }
        }
        private String partPath(String fallback) {
            for(String path:refs.values()) if(path.endsWith("/"+fallback)) return path;
            return "word/"+fallback;
        }
        private Map<String,Element> notes(String path,String name) throws Exception {
            Map<String,Element> map=new HashMap<>();
            if(files.containsKey(path)) for(Element e:all(parse(files,path),name)) map.put(attr(e,"id"),e);
            return map;
        }
        WordDocument read(Element body) throws Exception {
            WordDocument doc=new WordDocument();
            String settings=partPath("settings.xml");
            if(files.containsKey(settings)) doc.tracking=enabled(parse(files,settings).getDocumentElement(),"trackRevisions");
            for(Node n=body.getFirstChild();n!=null;n=n.getNextSibling()) {
                if(!(n instanceof Element)) continue;
                Element e=(Element)n;
                switch(e.getLocalName()) {
                    case "p":
                        Paragraph p=new Paragraph(paragraphStyle(child(e,"pPr")));
                        collect(e,p,"",0);
                        doc.paragraphs.add(p); size++;
                        break;
                    case "tbl":
                        List<List<String>> rows=new ArrayList<>();
                        for(Element tr:all(e,"tr")) {
                            if(tr.getParentNode()!=e) continue;
                            List<String> cells=new ArrayList<>();
                            for(Element tc:all(tr,"tc")) if(tc.getParentNode()==tr) cells.add(texts(tc));
                            if(!cells.isEmpty()) rows.add(cells);
                        }
                        if(!rows.isEmpty()) {
                            Paragraph table=new Paragraph(ParagraphStyle.DEFAULT);
                            add(table,ObjectPart.table(rows)); doc.paragraphs.add(table);
                        }
                        break;
                    case "sectPr":
                        doc.landscape="landscape".equals(attr(child(e,"pgSz"),"orient"));
                        Element columns=child(e,"cols");
                        doc.columns=integer(attr(columns,"num"),1,1,3);
                        if(columns!=null && "0".equals(attr(columns,"equalWidth"))) {
                            List<Element> cs=all(columns,"col");
                            if(cs.size()>=2) doc.columnMode=integer(attr(cs.get(0),"w"),0,0,30000)<integer(attr(cs.get(1),"w"),0,0,30000)?1:2;
                        }
                        doc.header=headerFooter(child(e,"headerReference"),doc);
                        doc.footer=headerFooter(child(e,"footerReference"),doc);
                        break;
                    default: break;
                }
                if(size>MAX_TEXT) throw new IOException("Документ превышает 1 000 000 символов");
            }
            return doc;
        }
        private String headerFooter(Element ref,WordDocument doc) throws Exception {
            if(ref==null || !files.containsKey(refs.get(Formats.ref(ref)))) return "";
            Element root=parse(files,refs.get(Formats.ref(ref))).getDocumentElement();
            for(Element f:all(root,"fldSimple")) if(attr(f,"instr").trim().equalsIgnoreCase("PAGE")) doc.pageNumbers=true;
            StringBuilder text=new StringBuilder();
            for(Element t:all(root,"t")) {
                if(t.getParentNode() instanceof Element && ((Element)t.getParentNode()).getParentNode() instanceof Element
                    && "fldSimple".equals(((Element)((Element)t.getParentNode()).getParentNode()).getLocalName())) continue;
                text.append(t.getTextContent());
            }
            return text.toString().trim();
        }
        private ParagraphStyle paragraphStyle(Element e) {
            if(e==null) return ParagraphStyle.DEFAULT;
            String align=val(e,"jc");
            if(!Arrays.asList("center","right","both").contains(align)) align="left";
            int spacing=integer(attr(child(e,"spacing"),"line"),240,120,960);
            int indent=integer(attr(child(e,"ind"),"left"),0,0,5000);
            String fmt=lists.get(val(child(e,"numPr"),"numId"));
            int list="bullet".equals(fmt)?1:"decimal".equals(fmt)?2:0;
            String id=val(e,"pStyle");
            int heading=id.matches("Heading[123]")?id.charAt(7)-'0':0;
            return new ParagraphStyle(align,spacing,indent,list,heading);
        }
        private void collect(Element parent,Paragraph p,String link,int depth) throws IOException {
            if(depth>16) return;
            for(Node n=parent.getFirstChild();n!=null;n=n.getNextSibling()) {
                if(!(n instanceof Element)) continue;
                Element e=(Element)n;
                switch(e.getLocalName()) {
                    case "hyperlink": collect(e,p,links.getOrDefault(Formats.ref(e),""),depth+1); break;
                    case "ins":
                        int start=p.pieces.size();
                        collect(e,p,link,depth+1);
                        for(int at=start;at<p.pieces.size();at++) {
                            Piece piece=p.pieces.get(at);
                            if(piece.object==null) p.pieces.set(at,new Piece(piece.text,piece.style,attr(e,"author")));
                        }
                        break;
                    case "del":
                        StringBuilder deleted=new StringBuilder();
                        for(Element item:all(e,"delText")) deleted.append(item.getTextContent());
                        if(deleted.length()>0) add(p,ObjectPart.note(Kind.DELETION,deleted.toString(),attr(e,"author")));
                        break;
                    case "smartTag": case "sdt": case "sdtContent": collect(e,p,link,depth+1); break;
                    case "bookmarkStart":
                        if(!attr(e,"name").startsWith("_")) add(p,ObjectPart.text(Kind.BOOKMARK,attr(e,"name")));
                        break;
                    case "r": readRun(e,p,link); break;
                    default: break;
                }
            }
        }
        private void readRun(Element run,Paragraph p,String link) throws IOException {
            Element r=child(run,"rPr");
            int mask=0;
            if(r!=null) {
                if(enabled(r,"b")) mask|=BOLD; if(enabled(r,"i")) mask|=ITALIC;
                if(enabled(r,"u")) mask|=UNDERLINE; if(enabled(r,"strike")) mask|=STRIKE;
                if("superscript".equals(val(r,"vertAlign"))) mask|=SUPER;
                if("subscript".equals(val(r,"vertAlign"))) mask|=SUB;
            }
            int fallback=p.style.heading==1?22:p.style.heading==2?18:p.style.heading==3?15:12;
            if(p.style.heading>0 && (r==null || child(r,"b")==null)) mask|=BOLD;
            Style style=new Style(mask,integer(val(r,"sz"),fallback*2,12,192)/2,attr(r==null?null:child(r,"rFonts"),"ascii"),
                rgb(val(r,"color")),val(r,"highlight"),link);
            for(Node n=run.getFirstChild();n!=null;n=n.getNextSibling()) {
                if(!(n instanceof Element)) continue;
                Element e=(Element)n;
                switch(e.getLocalName()) {
                    case "t": addText(p,e.getTextContent(),style); break;
                    case "tab": addText(p,"\t",style); break;
                    case "br": case "cr":
                        if("page".equals(attr(e,"type"))) add(p,ObjectPart.text(Kind.BREAK,"")); else addText(p,"\u000b",style);
                        break;
                    case "drawing":
                        List<Element> pictures=all(e,"blip");
                        if(pictures.isEmpty()) break;
                        String id=pictures.get(0).getAttributeNS(REL,"embed");
                        byte[] image=files.get(refs.get(id));
                        if(image==null || image.length>8*1024*1024 || imageType(image).isEmpty()) break;
                        List<Element> extent=all(e,"extent");
                        int w=420,h=260;
                        if(!extent.isEmpty()) {
                            w=integer(extent.get(0).getAttribute("cx"),4000500,9525,19050000)/9525;
                            h=integer(extent.get(0).getAttribute("cy"),2476500,9525,19050000)/9525;
                        }
                        add(p,ObjectPart.image(image,w,h,"Рисунок"));
                        break;
                    case "commentReference":
                        Element comment=comments.get(attr(e,"id"));
                        if(comment!=null) add(p,ObjectPart.comment(noteText(comment),attr(comment,"author")));
                        break;
                    case "footnoteReference": case "endnoteReference":
                        boolean foot="footnoteReference".equals(e.getLocalName());
                        Element note=(foot?footnotes:endnotes).get(attr(e,"id"));
                        if(note!=null) add(p,ObjectPart.text(foot?Kind.FOOTNOTE:Kind.ENDNOTE,noteText(note)));
                        break;
                    default: break;
                }
            }
        }
        private String noteText(Element e) {
            List<String> lines=new ArrayList<>();
            for(Element p:all(e,"p")) lines.add(texts(p));
            return String.join("\n",lines);
        }
        private void addText(Paragraph p,String value,Style style) throws IOException {
            size+=value.length();
            if(size>MAX_TEXT) throw new IOException("Документ превышает 1 000 000 символов");
            if(!value.isEmpty()) p.pieces.add(new Piece(value,style));
        }
        private void add(Paragraph p,ObjectPart object) throws IOException {
            if(++objects>500) throw new IOException("В документе больше 500 встроенных объектов");
            p.pieces.add(new Piece(object)); size++;
        }
    }

    private static String imageType(byte[] bytes) {
        if(bytes.length>=8 && (bytes[0]&255)==137 && bytes[1]==80 && bytes[2]==78 && bytes[3]==71) return "png";
        if(bytes.length>=3 && (bytes[0]&255)==255 && (bytes[1]&255)==216 && (bytes[2]&255)==255) return "jpeg";
        return "";
    }
    static byte[] write(WordDocument doc) throws Exception { return new Writer(doc).write(); }
    private static final class Writer {
        final WordDocument doc;
        final Map<String,byte[]> parts=new LinkedHashMap<>();
        final StringBuilder rels=new StringBuilder(), types=new StringBuilder(), comments=new StringBuilder(),
            footnotes=new StringBuilder(), endnotes=new StringBuilder();
        final Set<String> bookmarkNames=new HashSet<>();
        int id, comment, foot, end, bookmark, image, revision;
        boolean numbered, headings;
        Writer(WordDocument doc) { this.doc=doc; }
        String rel(String kind,String target) {
            String key="rId"+(++id);
            rels.append(relationship(key,kind,target));
            return key;
        }
        void part(String name,String kind,String content) {
            String path="word/"+name+".xml";
            types.append(override(path,"wordprocessingml."+kind));
            put(parts,path,content);
        }
        byte[] write() throws Exception {
            StringBuilder body=new StringBuilder(NS+"document"+DOC_NS+"><w:body>");
            for(Paragraph p:doc.paragraphs) paragraph(body,p);
            if(doc.paragraphs.isEmpty()) body.append("<w:p/>");
            section(body);
            if(doc.tracking) {
                rel("settings","settings.xml");
                part("settings","settings",NS+"settings"+WNS+"><w:trackRevisions/></w:settings>");
            }
            if(headings) { rel("styles","styles.xml"); part("styles","styles",styles()); }
            if(numbered) { rel("numbering","numbering.xml"); part("numbering","numbering",numbering()); }
            if(comment>0) { rel("comments","comments.xml"); part("comments","comments",NS+"comments"+WNS+">"+comments+"</w:comments>"); }
            if(foot>0) addNotes("footnote",footnotes);
            if(end>0) addNotes("endnote",endnotes);
            String media=image>0?"<Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>":"";
            Map<String,byte[]> files=start(PATH,override(PATH,"wordprocessingml.document.main")+types+media);
            put(files,PATH,body.append("</w:body></w:document>").toString());
            if(rels.length()>0) put(files,"word/_rels/document.xml.rels",relationships(rels.toString()));
            files.putAll(parts);
            byte[] out=pack(files);
            if(out.length>MAX_FILE) throw new IOException("DOCX превышает 24 МБ");
            return out;
        }
        private void paragraph(StringBuilder body,Paragraph p) {
            if(p.pieces.size()==1 && p.pieces.get(0).object!=null && p.pieces.get(0).object.kind==Kind.TABLE) {
                table(body,p.pieces.get(0).object); return;
            }
            body.append("<w:p>").append(properties(p.style));
            for(Piece piece:p.pieces) {
                if(piece.object==null) appendText(body,piece);
                else if(piece.object.kind==Kind.TABLE) {
                    body.append("</w:p>"); table(body,piece.object); body.append("<w:p>").append(properties(p.style));
                } else object(body,piece.object);
            }
            body.append("</w:p>");
        }
        private String properties(ParagraphStyle s) {
            if(s.plain()) return "";
            StringBuilder prop=new StringBuilder("<w:pPr>");
            if(s.heading>0) { headings=true; prop.append("<w:pStyle w:val=\"Heading").append(s.heading).append("\"/>"); }
            if(s.list>0) { numbered=true; prop.append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"").append(s.list).append("\"/></w:numPr>"); }
            if(s.spacing!=240) prop.append("<w:spacing w:line=\"").append(s.spacing).append("\" w:lineRule=\"auto\"/>");
            if(s.indent>0) prop.append("<w:ind w:left=\"").append(s.indent).append("\"/>");
            if(!"left".equals(s.align)) prop.append("<w:jc w:val=\"").append(s.align).append("\"/>");
            return prop.append("</w:pPr>").toString();
        }
        private void appendText(StringBuilder body,Piece piece) {
            Style s=piece.style;
            boolean linked=linkAllowed(s.link);
            if(piece.insertion!=null) beginRevision(body,"ins",piece.insertion);
            if(linked) {
                String key="rId"+(++id);
                rels.append("<Relationship Id=\"").append(key).append("\" Type=\"").append(REL)
                    .append("/hyperlink\" Target=\"").append(xml(s.link)).append("\" TargetMode=\"External\"/>");
                body.append("<w:hyperlink r:id=\"").append(key).append("\">");
            }
            body.append("<w:r><w:rPr>");
            if(!s.font.isEmpty()) body.append("<w:rFonts w:ascii=\"").append(xml(s.font)).append("\" w:hAnsi=\"").append(xml(s.font)).append("\"/>");
            if((s.flags&BOLD)!=0) body.append("<w:b/>");
            if((s.flags&ITALIC)!=0) body.append("<w:i/>");
            if((s.flags&STRIKE)!=0) body.append("<w:strike/>");
            if(!s.color.isEmpty() || linked) body.append("<w:color w:val=\"").append(s.color.isEmpty()?"0563C1":rgb(s.color)).append("\"/>");
            body.append("<w:sz w:val=\"").append(s.size*2).append("\"/>");
            if(HIGHLIGHTS.containsKey(s.highlight)) body.append("<w:highlight w:val=\"").append(s.highlight).append("\"/>");
            if((s.flags&UNDERLINE)!=0 || linked) body.append("<w:u w:val=\"single\"/>");
            if((s.flags&(SUPER|SUB))!=0) body.append("<w:vertAlign w:val=\"").append((s.flags&SUPER)!=0?"superscript":"subscript").append("\"/>");
            body.append("</w:rPr>").append(wordText(piece.text)).append("</w:r>");
            if(linked) body.append("</w:hyperlink>");
            if(piece.insertion!=null) body.append("</w:ins>");
        }
        private void beginRevision(StringBuilder out,String kind,String author) {
            out.append("<w:").append(kind).append(" w:id=\"").append(++revision).append("\" w:author=\"")
                .append(xml(author)).append("\">");
        }
        private void object(StringBuilder body,ObjectPart p) {
            switch(p.kind) {
                case BREAK: body.append("<w:r><w:br w:type=\"page\"/></w:r>"); break;
                case DELETION:
                    beginRevision(body,"del",p.author);
                    body.append("<w:r><w:delText xml:space=\"preserve\">").append(xml(p.value)).append("</w:delText></w:r></w:del>");
                    break;
                case IMAGE: picture(body,p); break;
                case BOOKMARK:
                    String name=p.value.replaceAll("[^\\p{L}\\p{N}_]","_");
                    if(name.isEmpty() || !Character.isLetter(name.charAt(0))) name="GL_"+name;
                    if(name.length()>32) name=name.substring(0,32);
                    int no=++bookmark;
                    while(!bookmarkNames.add(name)) name="GL_"+(++bookmark)+"_"+name.substring(0,Math.min(24,name.length()));
                    body.append("<w:bookmarkStart w:id=\"").append(no).append("\" w:name=\"").append(xml(name))
                        .append("\"/><w:bookmarkEnd w:id=\"").append(no).append("\"/>");
                    break;
                case COMMENT:
                    int note=comment++;
                    comments.append("<w:comment w:id=\"").append(note).append("\" w:author=\"").append(xml(p.author)).append("\">")
                        .append(noteParagraphs(p.value)).append("</w:comment>");
                    body.append("<w:r><w:commentReference w:id=\"").append(note).append("\"/></w:r>");
                    break;
                case FOOTNOTE: case ENDNOTE:
                    boolean f=p.kind==Kind.FOOTNOTE;
                    String type=f?"footnote":"endnote";
                    int index=f?++foot:++end;
                    (f?footnotes:endnotes).append("<w:").append(type).append(" w:id=\"").append(index).append("\"><w:p><w:r><w:")
                        .append(type).append("Ref/></w:r><w:r>").append(wordText(" "+p.value)).append("</w:r></w:p></w:").append(type).append(">");
                    body.append("<w:r><w:").append(type).append("Reference w:id=\"").append(index).append("\"/></w:r>");
                    break;
                default: break;
            }
        }
        private void picture(StringBuilder body,ObjectPart p) {
            String ext=imageType(p.bytes);
            if(ext.isEmpty()) return;
            String target="media/gl-image"+(++image)+"."+ext;
            String rid=rel("image",target);
            parts.put("word/"+target,p.bytes);
            double scale=Math.min(1,Math.min(520.0/Math.max(1,p.width),650.0/Math.max(1,p.height)));
            int cx=Math.max(9525,(int)(p.width*scale*9525)), cy=Math.max(9525,(int)(p.height*scale*9525));
            String label=xml(p.value);
            body.append("<w:r><w:drawing><wp:inline><wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy)
                .append("\"/><wp:docPr id=\"").append(image).append("\" name=\"").append(label)
                .append("\"/><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>")
                .append("<pic:nvPicPr><pic:cNvPr id=\"0\" name=\"").append(label).append("\"/><pic:cNvPicPr/></pic:nvPicPr>")
                .append("<pic:blipFill><a:blip r:embed=\"").append(rid).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy)
                .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
                .append("</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>");
        }
        private void table(StringBuilder body,ObjectPart p) {
            int count=1;
            for(List<String> row:p.rows) count=Math.max(count,row.size());
            body.append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>");
            for(String edge:Arrays.asList("top","left","bottom","right","insideH","insideV"))
                body.append("<w:").append(edge).append(" w:val=\"single\" w:sz=\"4\" w:color=\"537769\"/>");
            body.append("</w:tblBorders></w:tblPr><w:tblGrid>");
            for(int i=0;i<count;i++) body.append("<w:gridCol w:w=\"").append(9000/count).append("\"/>");
            body.append("</w:tblGrid>");
            for(List<String> row:p.rows) {
                body.append("<w:tr>");
                for(int i=0;i<count;i++) body.append("<w:tc><w:p><w:r>").append(wordText(i<row.size()?row.get(i):"")).append("</w:r></w:p></w:tc>");
                body.append("</w:tr>");
            }
            body.append("</w:tbl>");
        }
        private void section(StringBuilder body) {
            body.append("<w:sectPr>");
            if(!doc.header.isEmpty()) headerFooter(body,true);
            if(!doc.footer.isEmpty() || doc.pageNumbers) headerFooter(body,false);
            body.append(doc.landscape?"<w:pgSz w:w=\"16838\" w:h=\"11906\" w:orient=\"landscape\"/>":"<w:pgSz w:w=\"11906\" w:h=\"16838\"/>");
            body.append("<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/>");
            if(doc.columns==2 && doc.columnMode!=0) {
                int width=(doc.landscape?16838:11906)-2268-560;
                int narrow=width/3, wide=width-narrow;
                body.append("<w:cols w:num=\"2\" w:equalWidth=\"0\"><w:col w:w=\"")
                    .append(doc.columnMode==1?narrow:wide).append("\" w:space=\"560\"/><w:col w:w=\"")
                    .append(doc.columnMode==1?wide:narrow).append("\"/></w:cols>");
            } else if(doc.columns>1) body.append("<w:cols w:num=\"").append(doc.columns).append("\" w:space=\"560\"/>");
            body.append("</w:sectPr>");
        }
        private void headerFooter(StringBuilder body,boolean header) {
            String kind=header?"header":"footer", tag=header?"hdr":"ftr";
            String rid=rel(kind,kind+"1.xml");
            body.append("<w:").append(kind).append("Reference w:type=\"default\" r:id=\"").append(rid).append("\"/>");
            String field=!header && doc.pageNumbers?"<w:fldSimple w:instr=\" PAGE \"><w:r><w:t>1</w:t></w:r></w:fldSimple>":"";
            String text=header?doc.header:doc.footer;
            part(kind+"1",kind,NS+tag+WNS+"><w:p><w:r>"+wordText(text+(text.isEmpty()||field.isEmpty()?"":"  "))+"</w:r>"+field+"</w:p></w:"+tag+">");
        }
        private void addNotes(String kind,StringBuilder content) {
            String plural=kind+"s";
            rel(plural,plural+".xml");
            part(plural,plural,NS+plural+WNS+"><w:"+kind+" w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p></w:"+kind
                +"><w:"+kind+" w:type=\"continuationSeparator\" w:id=\"0\"><w:p><w:r><w:continuationSeparator/></w:r></w:p></w:"+kind+">"+content+"</w:"+plural+">");
        }
        private String styles() {
            StringBuilder s=new StringBuilder(NS+"styles"+WNS+">");
            for(int i=1;i<=3;i++) s.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading").append(i)
                .append("\"><w:name w:val=\"heading ").append(i).append("\"/><w:pPr><w:keepNext/><w:outlineLvl w:val=\"")
                .append(i-1).append("\"/></w:pPr></w:style>");
            return s.append("</w:styles>").toString();
        }
        private String numbering() {
            StringBuilder out=new StringBuilder(NS+"numbering"+WNS+">");
            for(int i=1;i<=2;i++) out.append("<w:abstractNum w:abstractNumId=\"").append(i)
                .append("\"><w:multiLevelType w:val=\"singleLevel\"/><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"")
                .append(i==1?"bullet":"decimal").append("\"/><w:lvlText w:val=\"").append(i==1?"•":"%1.")
                .append("\"/><w:lvlJc w:val=\"left\"/><w:pPr><w:ind w:left=\"420\" w:hanging=\"260\"/></w:pPr></w:lvl></w:abstractNum>");
            for(int i=1;i<=2;i++) out.append("<w:num w:numId=\"").append(i).append("\"><w:abstractNumId w:val=\"").append(i).append("\"/></w:num>");
            return out.append("</w:numbering>").toString();
        }
    }

    private static String wordText(String value) {
        return "<w:t xml:space=\"preserve\">"+xml(value.replace('\u000b','\n')).replace("\t","</w:t><w:tab/><w:t xml:space=\"preserve\">")
            .replace("\n","</w:t><w:br/><w:t xml:space=\"preserve\">")+"</w:t>";
    }
    private static String noteParagraphs(String value) {
        StringBuilder p=new StringBuilder();
        for(String line:value.split("\n",-1)) p.append("<w:p><w:r>").append(wordText(line)).append("</w:r></w:p>");
        return p.toString();
    }
}
