package gl.office;

import java.util.*;
import java.io.*;
import org.w3c.dom.*;
import static gl.office.Formats.*;

/** Offline OOXML presentation. Source package is never rewritten by viewing. */
final class WordHtml {
    static final class Document {
        final byte[] original; final String html; final boolean landscape; final double width,height;
        Document(byte[] bytes,String html,boolean landscape) { this(bytes,html,landscape?842:595,landscape?595:842); }
        Document(byte[] bytes,String html,double w,double h) { original=bytes; this.html=html; width=w; height=h; landscape=w>h; }
    }
    private final Map<String,byte[]> files;
    private final Map<String,Element> styles=new HashMap<>(), abstractNums=new HashMap<>();
    private final Map<String,String> nums=new HashMap<>(),theme=new HashMap<>();
    private final Map<String,int[]> counters=new HashMap<>();
    private Element defaults;
    private String defaultParagraph="",defaultTable="";
    private int nodes;
    private final Set<String> warnings=new LinkedHashSet<>();
    private WordHtml(byte[] bytes) throws Exception {
        files=unpack(bytes);
        if(files.containsKey("word/styles.xml")) {
            Element root=parse(files,"word/styles.xml").getDocumentElement(); defaults=child(root,"docDefaults");
            for(Element e:all(root,"style")) {
                styles.put(a(e,"styleId"),e);
                if("1".equals(a(e,"default"))) {
                    if("paragraph".equals(a(e,"type"))) defaultParagraph=a(e,"styleId");
                    if("table".equals(a(e,"type"))) defaultTable=a(e,"styleId");
                }
            }
        }
        if(files.containsKey("word/numbering.xml")) {
            Element root=parse(files,"word/numbering.xml").getDocumentElement();
            for(Element e:all(root,"abstractNum")) abstractNums.put(a(e,"abstractNumId"),e);
            for(Element e:all(root,"num")) nums.put(a(e,"numId"),v(e,"abstractNumId"));
        }
        if(files.containsKey("word/theme/theme1.xml")) {
            Element root=parse(files,"word/theme/theme1.xml").getDocumentElement();
            for(Element e:all(root,"clrScheme")) for(Element c:kids(e)) {
                List<Element> values=kids(c);
                if(!values.isEmpty()) { Element color=values.get(0); String val=color.getAttribute("val");
                    if("sysClr".equals(color.getLocalName())) val=color.getAttribute("lastClr");
                    if(val.matches("[a-fA-F0-9]{6}")) theme.put(c.getLocalName(),val);
                }
            }
        }
    }
    static Document read(byte[] bytes) throws Exception { return new WordHtml(bytes).render(bytes); }
    private static Element child(Node node,String name) { return node==null?null:Formats.child(node,name); }
    private static String a(Element e,String name) { return e==null?"":e.hasAttributeNS(W,name)?e.getAttributeNS(W,name):e.getAttributeNS("http://purl.oclc.org/ooxml/wordprocessingml/main",name); }
    private static String v(Element e,String name) { return a(child(e,name),"val"); }
    private static double number(String v,double fallback) { try { double n=Double.parseDouble(v); return Double.isFinite(n)?n:fallback; } catch(Exception e) { return fallback; } }
    private static String pt(String value,double fallback) { return String.format(Locale.ROOT,"%.2fpt",Math.max(-1000,Math.min(5000,number(value,fallback)/20))); }
    private static List<Element> kids(Element e) { List<Element> out=new ArrayList<>(); if(e!=null) for(Node n=e.getFirstChild();n!=null;n=n.getNextSibling()) if(n instanceof Element) out.add((Element)n); return out; }
    private static boolean on(Element e) { return e!=null && !Arrays.asList("0","false","off","none").contains(a(e,"val")); }
    private String color(Element e,String key) {
        String value=a(e,key); if(value.matches("[a-fA-F0-9]{6}")) return "#"+value;
        String t=a(e,"themeColor"); String mapped=theme.get(t);
        if(mapped!=null) return "#"+mapped;
        return "";
    }
    private List<Element> chain(String id) {
        LinkedList<Element> chain=new LinkedList<>(); Set<String> seen=new HashSet<>();
        while(styles.containsKey(id) && seen.add(id) && chain.size()<24) { Element s=styles.get(id); chain.addFirst(s); id=v(s,"basedOn"); }
        return chain;
    }
    private List<Element> properties(Element direct,String type,String fallback) {
        List<Element> out=new ArrayList<>();
        if(defaults!=null && !type.equals("rPr")) out.add(child(child(defaults,type+"Default"),type));
        String id=v(direct,type.equals("pPr")?"pStyle":type.equals("tblPr")?"tblStyle":"rStyle");
        if(id.isEmpty()) id=fallback;
        for(Element style:chain(id)) out.add(child(style,type));
        out.add(direct); return out;
    }
    private String runCss(Element e) {
        if(e==null) return ""; StringBuilder s=new StringBuilder();
        if(child(e,"b")!=null) s.append("font-weight:").append(on(child(e,"b"))?"bold":"normal").append(';');
        if(child(e,"i")!=null) s.append("font-style:").append(on(child(e,"i"))?"italic":"normal").append(';');
        if(child(e,"u")!=null || child(e,"strike")!=null) {
            String decoration=(on(child(e,"u"))?"underline ":"")+(on(child(e,"strike"))?"line-through":"");
            s.append("text-decoration:").append(decoration.isEmpty()?"none":decoration).append(';');
        }
        String size=v(e,"sz"); if(!size.isEmpty()) s.append("font-size:").append(Math.max(4,Math.min(200,number(size,22)/2))).append("pt;");
        String font=a(child(e,"rFonts"),"ascii"); if(font.isEmpty()) font=a(child(e,"rFonts"),"hAnsi");
        if(!font.isEmpty()) s.append("font-family:'").append(font.replaceAll("[^\\p{L}\\p{N} _-]","")).append("',serif;");
        String c=color(child(e,"color"),"val"); if(!c.isEmpty()) s.append("color:").append(c).append(';');
        String bg=color(child(e,"shd"),"fill"); String high=WordDocument.highlightRgb(v(e,"highlight"));
        if(!high.isEmpty()) bg="#"+high; if(!bg.isEmpty()) s.append("background-color:").append(bg).append(';');
        String vert=v(e,"vertAlign"); if(vert.equals("superscript") || vert.equals("subscript")) s.append("vertical-align:").append(vert.equals("superscript")?"super":"sub").append(";font-size:75%;");
        if(on(child(e,"caps"))) s.append("text-transform:uppercase;");
        if(on(child(e,"smallCaps"))) s.append("font-variant:small-caps;");
        if(on(child(e,"vanish"))) s.append("display:none;");
        String spacing=v(e,"spacing"); if(!spacing.isEmpty()) s.append("letter-spacing:").append(pt(spacing,0)).append(';');
        return s.toString();
    }
    private String paragraphCss(Element p) {
        StringBuilder s=new StringBuilder();
        for(Element e:properties(child(p,"pPr"),"pPr",defaultParagraph)) if(e!=null) {
            String align=v(e,"jc"); if(Arrays.asList("left","right","center","start","end","justify","both","distribute").contains(align)) s.append("text-align:").append(align.equals("both") || align.equals("distribute")?"justify":align).append(';');
            Element space=child(e,"spacing");
            for(String side:new String[]{"before","after"}) if(!a(space,side).isEmpty()) s.append(side.equals("before")?"margin-top:":"margin-bottom:").append(pt(a(space,side),0)).append(';');
            if(!a(space,"line").isEmpty()) { String rule=a(space,"lineRule"); s.append("line-height:").append(rule.equals("exact") || rule.equals("atLeast")?pt(a(space,"line"),240):Double.toString(number(a(space,"line"),240)/240)).append(';'); }
            Element ind=child(e,"ind");
            if(!a(ind,"left").isEmpty()) s.append("margin-left:").append(pt(a(ind,"left"),0)).append(';');
            if(!a(ind,"right").isEmpty()) s.append("margin-right:").append(pt(a(ind,"right"),0)).append(';');
            if(!a(ind,"firstLine").isEmpty()) s.append("text-indent:").append(pt(a(ind,"firstLine"),0)).append(';');
            if(!a(ind,"hanging").isEmpty()) s.append("text-indent:-").append(pt(a(ind,"hanging"),0)).append(';');
            if(on(child(e,"keepNext"))) s.append("break-after:avoid;");
            String bg=color(child(e,"shd"),"fill"); if(!bg.isEmpty()) s.append("background:").append(bg).append(';');
            if(on(child(e,"bidi"))) s.append("direction:rtl;");
        }
        for(Element e:chain(v(child(p,"pPr"),"pStyle").isEmpty()?defaultParagraph:v(child(p,"pPr"),"pStyle"))) s.append(runCss(child(e,"rPr")));
        return s.toString();
    }
    private String listLabel(Element p) {
        Element num=null;
        for(Element prop:properties(child(p,"pPr"),"pPr",defaultParagraph)) if(child(prop,"numPr")!=null) num=child(prop,"numPr");
        if(num==null) return "";
        String id=v(num,"numId"); if(id.equals("0")) return "";
        int level=(int)Math.max(0,Math.min(8,number(v(num,"ilvl"),0)));
        Element abs=abstractNums.get(nums.get(id)), lvl=null;
        for(Element e:kids(abs)) if(e.getLocalName().equals("lvl") && a(e,"ilvl").equals(Integer.toString(level))) lvl=e;
        int[] values=counters.computeIfAbsent(id,x->new int[9]); values[level]=values[level]==0?(int)number(v(lvl,"start"),1):values[level]+1; for(int i=level+1;i<9;i++) values[i]=0;
        String label=v(lvl,"lvlText"); if(label.isEmpty()) label="%"+(level+1)+".";
        if(v(lvl,"numFmt").equals("bullet")) label="•";
        else for(int i=0;i<=level;i++) label=label.replace("%"+(i+1),Integer.toString(Math.max(1,values[i])));
        return "<span class='list-label' style='margin-left:"+(level*18)+"pt'>"+xml(label)+"</span>";
    }
    private String blocks(Element parent,String part,int depth) throws Exception {
        if(depth>30) throw new IOException("Слишком глубокая структура DOCX");
        StringBuilder s=new StringBuilder();
        for(Element e:kids(parent)) {
            if(++nodes>120000) throw new IOException("Слишком сложный документ DOCX");
            String n=e.getLocalName();
            if("p".equals(n)) s.append(paragraph(e,part,depth+1));
            else if("tbl".equals(n)) s.append(table(e,part,depth+1));
            else if("sdt".equals(n)) s.append(blocks(child(e,"sdtContent"),part,depth+1));
            else if("altChunk".equals(n)) { warnings.add("Встроенные внешние документы не отображаются"); s.append("<p class='unsupported'>[Встроенный документ]</p>"); }
            else if(!Arrays.asList("sectPr","tcPr","trPr","tblPr","tblGrid").contains(n)) s.append(blocks(e,part,depth+1));
        }
        return s.toString();
    }
    private String paragraph(Element p,String part,int depth) throws Exception {
        String css=paragraphCss(p);
        if(on(child(child(p,"pPr"),"pageBreakBefore"))) css+="break-before:page;";
        StringBuilder s=new StringBuilder("<p style=\"").append(xml(css)).append("\">").append(listLabel(p));
        boolean field=false,hideCached=false; String instruction="";
        for(Element e:kids(p)) if(!"pPr".equals(e.getLocalName())) {
            List<Element> chars=all(e,"fldChar");
            if(!chars.isEmpty() && a(chars.get(0),"fldCharType").equals("begin")) { field=true;hideCached=false;instruction="";continue; }
            if(field) for(Element code:all(e,"instrText")) instruction+=code.getTextContent();
            if(field && !chars.isEmpty() && a(chars.get(0),"fldCharType").equals("separate")) {
                String code=instruction.trim().toUpperCase(Locale.ROOT);
                if(code.matches("PAGE(?:\\s.*)?")) { s.append("<span class='field-page'>1</span>"); hideCached=true; }
                else if(code.matches("NUMPAGES(?:\\s.*)?")) { s.append("<span class='field-pages'>1</span>"); hideCached=true; }
                continue;
            }
            if(!chars.isEmpty() && a(chars.get(0),"fldCharType").equals("end")) { field=false;hideCached=false;continue; }
            if(!hideCached) s.append(inline(e,part,depth));
        }
        if(s.charAt(s.length()-1)=='>') s.append("<span class='empty'>&#8203;</span>");
        return s.append("</p>").toString();
    }
    private String inline(Element e,String part,int depth) throws Exception {
        if(depth>40) return "";
        String n=e.getLocalName();
        if("t".equals(n) || "delText".equals(n)) return "delText".equals(n)?"":xml(e.getTextContent());
        if("instrText".equals(n) || "rPr".equals(n) || "del".equals(n) || "pPr".equals(n)) return "";
        if("tab".equals(n)) return "<span class='tab'>&#9;</span>";
        if("br".equals(n)) return "page".equals(a(e,"type"))?"<span class='page-break'></span>":"<br>";
        if("cr".equals(n)) return "<br>";
        if("noBreakHyphen".equals(n)) return "&#8209;";
        if("softHyphen".equals(n)) return "&shy;";
        if("drawing".equals(n) || "pict".equals(n)) return image(e,part);
        if("oMath".equals(n) || "oMathPara".equals(n)) { warnings.add("Формулы показаны упрощённо"); return "<span class='unsupported'>"+xml(e.getTextContent())+"</span>"; }
        StringBuilder s=new StringBuilder(); for(Element c:kids(e)) s.append(inline(c,part,depth+1));
        if("fldSimple".equals(n)) {
            String code=a(e,"instr").trim().toUpperCase(Locale.ROOT);
            if(code.matches("PAGE(?:\\s.*)?")) return "<span class='field-page'>1</span>";
            if(code.matches("NUMPAGES(?:\\s.*)?")) return "<span class='field-pages'>1</span>";
        }
        if("r".equals(n)) {
            StringBuilder css=new StringBuilder(); for(Element prop:properties(child(e,"rPr"),"rPr","")) css.append(runCss(prop));
            return "<span style=\""+xml(css.toString())+"\">"+s+"</span>";
        }
        if("hyperlink".equals(n)) {
            String target=relations(part).get(e.getAttributeNS(REL,"id"));
            if(WordDocument.linkAllowed(target==null?"":target)) return "<a href=\""+xml(target)+"\">"+s+"</a>";
        }
        if("footnoteReference".equals(n) || "endnoteReference".equals(n)) return "<sup>"+xml(a(e,"id"))+"</sup>";
        return s.toString();
    }
    private final Map<String,Map<String,String>> relationCache=new HashMap<>();
    private Map<String,String> relations(String part) throws Exception {
        if(relationCache.containsKey(part)) return relationCache.get(part);
        int slash=part.lastIndexOf('/'); String dir=part.substring(0,slash+1),path=dir+"_rels/"+part.substring(slash+1)+".rels";
        Map<String,String> r=new HashMap<>();
        if(files.containsKey(path)) for(Element e:all(parse(files,path).getDocumentElement(),"Relationship")) {
            String target=e.getAttribute("Target");
            if(!e.getAttribute("TargetMode").equals("External")) {
                java.net.URI base=new java.net.URI("/"+part); target=base.resolve(target).normalize().getPath();
                if(target.startsWith("/")) target=target.substring(1);
            }
            r.put(e.getAttribute("Id"),target);
        }
        relationCache.put(part,r); return r;
    }
    private String joinWarnings() { StringBuilder out=new StringBuilder(); for(String w:warnings) { if(out.length()>0) out.append(" · "); out.append(w); } return out.toString(); }
    static String base64(byte[] bytes) {
        final char[] alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
        StringBuilder out=new StringBuilder((bytes.length+2)/3*4);
        for(int i=0;i<bytes.length;i+=3) {
            int a=bytes[i]&255,b=i+1<bytes.length?bytes[i+1]&255:0,c=i+2<bytes.length?bytes[i+2]&255:0;
            out.append(alphabet[a>>>2]).append(alphabet[((a&3)<<4)|(b>>>4)])
               .append(i+1<bytes.length?alphabet[((b&15)<<2)|(c>>>6)]:'=')
               .append(i+2<bytes.length?alphabet[c&63]:'=');
        }
        return out.toString();
    }
    private String image(Element e,String part) throws Exception {
        List<Element> blips=all(e,"blip"); String id="";
        if(!blips.isEmpty()) id=blips.get(0).getAttributeNS(REL,"embed");
        if(id.isEmpty()) { List<Element> imgs=all(e,"imagedata"); if(!imgs.isEmpty()) id=imgs.get(0).getAttributeNS(REL,"id"); }
        String path=relations(part).get(id); byte[] bytes=files.get(path);
        if(bytes==null || path==null || !path.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|gif|webp|bmp)$")) {
            warnings.add("Некоторые фигуры, диаграммы или изображения не поддерживаются"); return "<span class='unsupported'>[Объект Word]</span>";
        }
        List<Element> extents=all(e,"extent"); String css="";
        if(!extents.isEmpty()) { Element ex=extents.get(0); double w=number(ex.getAttribute("cx"),0)/12700,h=number(ex.getAttribute("cy"),0)/12700;
            if(w>0 && h>0) css="width:"+w+"pt;height:"+h+"pt;";
        }
        String mime=path.toLowerCase(Locale.ROOT).endsWith("png")?"image/png":path.toLowerCase(Locale.ROOT).matches(".*\\.jpe?g$")?"image/jpeg":path.endsWith("gif")?"image/gif":path.endsWith("webp")?"image/webp":"image/bmp";
        return "<img alt='Изображение' style='"+css+"' src='data:"+mime+";base64,"+base64(bytes)+"'>";
    }
    private String border(Element e,String fallback) {
        if(e==null) return fallback;
        String val=a(e,"val"); if(val.equals("nil") || val.equals("none")) return "none";
        String c=color(e,"color");
        return Math.max(.25,Math.min(12,number(a(e,"sz"),4)/8))+"pt "+(val.equals("double")?"double":val.startsWith("dash")?"dashed":val.equals("dotted")?"dotted":"solid")+" "+(c.isEmpty()?"#333333":c);
    }
    private String cellStyle(Element cp) {
        if(cp==null) return "";
        StringBuilder css=new StringBuilder(); String bg=color(child(cp,"shd"),"fill");
        if(!bg.isEmpty()) css.append("background:").append(bg).append(';');
        Element borders=child(cp,"tcBorders");
        for(String side:new String[]{"top","right","bottom","left"}) if(child(borders,side)!=null)
            css.append("border-").append(side).append(':').append(border(child(borders,side),"none")).append(';');
        return css.toString();
    }
    private String table(Element tbl,String part,int depth) throws Exception {
        Element pr=child(tbl,"tblPr"), borders=null; String tableCss="",cellBase="",runBase="";
        for(Element e:properties(pr,"tblPr",defaultTable)) if(e!=null) { if(child(e,"tblBorders")!=null) borders=child(e,"tblBorders"); String bg=color(child(e,"shd"),"fill"); if(!bg.isEmpty()) tableCss+="background:"+bg+";"; }
        String styleId=v(pr,"tblStyle");
        for(Element st:chain(styleId.isEmpty()?defaultTable:styleId)) { runBase+=runCss(child(st,"rPr")); Element tc=child(st,"tcPr"); cellBase+=cellStyle(tc); }
        Element width=child(pr,"tblW"); String type=a(width,"type");
        if(type.equals("dxa")) tableCss+="width:"+pt(a(width,"w"),9000)+";";
        else if(type.equals("pct")) tableCss+="width:"+Math.max(1,Math.min(100,number(a(width,"w"),5000)/50))+"%;";
        else tableCss+="width:100%;";
        String align=v(pr,"jc"); if(align.equals("center")) tableCss+="margin-left:auto;margin-right:auto;"; else if(align.equals("right")) tableCss+="margin-left:auto;";
        List<Element> rows=new ArrayList<>(); for(Element e:kids(tbl)) if(e.getLocalName().equals("tr")) rows.add(e);
        List<List<Cell>> cells=new ArrayList<>(); Map<Integer,Cell> active=new HashMap<>();
        for(Element row:rows) {
            List<Cell> line=new ArrayList<>(); int col=(int)number(v(child(row,"trPr"),"gridBefore"),0);
            for(Element tc:kids(row)) if(tc.getLocalName().equals("tc")) {
                Element cp=child(tc,"tcPr"); int span=(int)Math.max(1,Math.min(256,number(v(cp,"gridSpan"),1))); Element vm=child(cp,"vMerge");
                if(vm!=null && !a(vm,"val").equals("restart") && active.containsKey(col)) { Cell previous=active.get(col); previous.rowspan++; col+=span; continue; }
                Cell cell=new Cell(tc,col,span); line.add(cell);
                for(int k=col;k<col+span;k++) { if(vm!=null) active.put(k,cell); else active.remove(k); }
                col+=span;
            }
            cells.add(line);
        }
        StringBuilder out=new StringBuilder("<table style=\"").append(xml(tableCss+runBase)).append("\"><colgroup>");
        for(Element col:kids(child(tbl,"tblGrid"))) out.append("<col style='width:").append(pt(a(col,"w"),1000)).append("'>");
        out.append("</colgroup><tbody>");
        for(int i=0;i<rows.size();i++) {
            boolean header=on(child(child(rows.get(i),"trPr"),"tblHeader"));
            String rowHeight=a(child(child(rows.get(i),"trPr"),"trHeight"),"val");
            out.append("<tr").append(header?" data-header='1'":"").append(rowHeight.isEmpty()?"":" style='height:"+pt(rowHeight,0)+"'").append(">");
            for(Cell cell:cells.get(i)) {
                Element cp=child(cell.node,"tcPr"),cb=child(cp,"tcBorders"); String css=cellBase;
                Element look=child(pr,"tblLook");
                for(Element st:chain(styleId.isEmpty()?defaultTable:styleId)) for(Element cond:kids(st)) if("tblStylePr".equals(cond.getLocalName())) {
                    String ctype=a(cond,"type");
                    boolean applies=ctype.equals("firstRow") && i==0 && !a(look,"firstRow").equals("0")
                        || ctype.equals("lastRow") && i==rows.size()-1 && a(look,"lastRow").equals("1")
                        || ctype.equals("firstCol") && cell.col==0 && a(look,"firstColumn").equals("1")
                        || ctype.equals("band1Horz") && i%2==1 && !a(look,"noHBand").equals("1")
                        || ctype.equals("band2Horz") && i%2==0 && i>0 && !a(look,"noHBand").equals("1");
                    if(applies) css+=cellStyle(child(cond,"tcPr"))+runCss(child(cond,"rPr"));
                }
                String bg=color(child(cp,"shd"),"fill"); if(!bg.isEmpty()) css+="background:"+bg+";";
                String va=v(cp,"vAlign"); if(Arrays.asList("center","bottom","top").contains(va)) css+="vertical-align:"+(va.equals("center")?"middle":va)+";";
                String[] sides={"top","right","bottom","left"}; for(String side:sides) {
                    Element b=child(cb,side); Element inherited=child(borders,side);
                    if(inherited==null) inherited=child(borders,side.equals("top") || side.equals("bottom")?"insideH":"insideV");
                    if(b!=null || inherited!=null) css+="border-"+side+":"+border(b,border(inherited,"none"))+";";
                }
                Element margins=child(cp,"tcMar"); if(margins==null) margins=child(pr,"tblCellMar");
                for(String side:sides) if(child(margins,side)!=null) css+="padding-"+side+":"+pt(a(child(margins,side),"w"),80)+";";
                out.append("<td colspan='").append(cell.span).append("' rowspan='").append(cell.rowspan).append("' style=\"").append(xml(css)).append("\">").append(blocks(cell.node,part,depth+1)).append("</td>");
            }
            out.append("</tr>");
        }
        return out.append("</tbody></table>").toString();
    }
    private static class Cell { final Element node; final int col,span; int rowspan=1; Cell(Element n,int c,int s) { node=n;col=c;span=s; } }
    private Document render(byte[] bytes) throws Exception {
        Element body=child(parse(files,"word/document.xml").getDocumentElement(),"body"); if(body==null) throw new IOException("В DOCX нет тела документа");
        Element sect=child(body,"sectPr"),size=child(sect,"pgSz"),margins=child(sect,"pgMar");
        double w=Math.max(200,Math.min(1500,number(a(size,"w"),11906)/20)),h=Math.max(200,Math.min(2000,number(a(size,"h"),16838)/20));
        double top=Math.max(0,Math.min(h/3,number(a(margins,"top"),1134)/20)),bottom=Math.max(0,Math.min(h/3,number(a(margins,"bottom"),1134)/20));
        double left=Math.max(0,Math.min(w/3,number(a(margins,"left"),1134)/20)),right=Math.max(0,Math.min(w/3,number(a(margins,"right"),1134)/20));
        String header="",footer="";
        for(Element e:kids(sect)) if(e.getLocalName().equals("headerReference") || e.getLocalName().equals("footerReference")) {
            String part=relations("word/document.xml").get(e.getAttributeNS(REL,"id"));
            if(files.containsKey(part)) { String content=blocks(parse(files,part).getDocumentElement(),part,0); if(e.getLocalName().equals("headerReference")) header=content; else footer=content; }
        }
        String content=blocks(body,"word/document.xml",0);
        for(String path:new String[]{"word/footnotes.xml","word/endnotes.xml"}) if(files.containsKey(path)) {
            for(Element note:kids(parse(files,path).getDocumentElement())) if(number(a(note,"id"),-1)>0) content+="<div class='note'><sup>"+xml(a(note,"id"))+"</sup>"+blocks(note,path,0)+"</div>";
        }
        if(all(body,"sectPr").size()>1) warnings.add("Документы с разными разделами показаны в размере последнего раздела");
        String defaultsCss=""; if(defaults!=null) defaultsCss=runCss(child(child(defaults,"rPrDefault"),"rPr"));
        String css="@page{size:"+w+"pt "+h+"pt;margin:0}body{margin:0;background:#202630;color:#111;font-family:Calibri,Arial,sans-serif;font-size:11pt;}*{box-sizing:border-box}.page{position:relative;background:white;width:"+w+"pt;min-height:"+h+"pt;margin:12pt auto;padding:"+top+"pt "+right+"pt "+bottom+"pt "+left+"pt;box-shadow:0 2pt 12pt #0005}.content{height:"+(h-top-bottom)+"pt;display:flow-root;"+defaultsCss+"}p{margin:0 0 8pt;line-height:1.15;white-space:pre-wrap;overflow-wrap:break-word;min-height:1em}table{border-collapse:collapse;table-layout:fixed;max-width:100%;margin:6pt 0}td{padding:4pt 5pt;vertical-align:top;overflow-wrap:break-word}td p{margin:0;min-height:1em}tr{break-inside:avoid}img{max-width:100%;object-fit:contain;vertical-align:middle}.tab{white-space:pre;tab-size:4}.list-label{display:inline-block;min-width:20pt;text-indent:0}.page-break{display:block;break-before:page}.header,.footer{position:absolute;left:"+left+"pt;right:"+right+"pt;font-size:9pt}.header{top:12pt}.footer{bottom:12pt}.note{font-size:9pt;border-top:.5pt solid #777;margin-top:8pt}.unsupported{color:#8c4b00;border-bottom:1pt dotted #c99}.warning{color:#c6d3e5;font:12px sans-serif;padding:10px 16px;max-width:"+w+"pt;margin:auto}.page-number{position:absolute;bottom:3pt;right:10pt;font:8pt sans-serif;color:#777}@media print{body{background:white}.warning,.page-number{display:none}.page{margin:0;box-shadow:none;break-after:page;height:"+h+"pt;min-height:0}.page:last-child{break-after:auto}.content{height:auto;min-height:"+(h-top-bottom)+"pt}}";
        StringBuilder html=new StringBuilder("<!doctype html><html><head><meta charset='UTF-8'><meta name='viewport' content='width=").append(Math.round(w*96/72)).append(", user-scalable=yes, minimum-scale=0.25, maximum-scale=5'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data:; font-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'\"><style>").append(css).append("</style></head><body>");
        if(!warnings.isEmpty()) html.append("<div class='warning'>").append(xml(joinWarnings())).append("</div>");
        html.append("<template id='head'>").append(header).append("</template><template id='foot'>").append(footer).append("</template><main id='source' style='display:none'>").append(content).append("</main><div id='pages'></div><script>").append(PAGINATION).append("</script></body></html>");
        if(html.length()>90*1024*1024) throw new IOException("Документ слишком велик для просмотра");
        return new Document(bytes,html.toString(),w,h);
    }
    // Trusted pagination code only. No document scripts, remote assets or native bridge.
    private static final String PAGINATION =
        "window.glReady=false;function paginate(){let source=document.getElementById('source'),pages=document.getElementById('pages'),page,box,count=0;"+
        "function next(){if(++count>1500)throw Error('Слишком много страниц');page=document.createElement('section');page.className='page';page.innerHTML='<header class=header>'+document.getElementById('head').innerHTML+'</header><div class=content></div><footer class=footer>'+document.getElementById('foot').innerHTML+'</footer><span class=page-number>'+count+'</span>';pages.append(page);box=page.querySelector('.content');}function over(){return box.scrollHeight>box.clientHeight+2}next();"+
        "function split(p,at){let walk=document.createTreeWalker(p,NodeFilter.SHOW_TEXT),n,left=at;while(n=walk.nextNode()){if(left<=n.length){let range=document.createRange();range.setStart(n,left);range.setEnd(p,p.childNodes.length);let tail=p.cloneNode(false);tail.append(range.extractContents());return tail;}left-=n.length;}return null;}"+
        "for(let br of Array.from(source.querySelectorAll('.page-break'))){let p=br.closest('p');if(!p)continue;let range=document.createRange();range.setStartAfter(br);range.setEnd(p,p.childNodes.length);let tail=p.cloneNode(false);tail.append(range.extractContents());tail.style.breakBefore='page';br.remove();p.after(tail);}"+
        "let queue=Array.from(source.children),guard=0;while(queue.length){if(++guard>150000)throw Error('Слишком сложный документ');let el=queue.shift();if(el.style.breakBefore==='page'&&box.children.length)next();el.style.breakBefore='auto';let had=box.children.length;box.append(el);if(!over())continue;"+
        "if(el.tagName==='TABLE'){let rows=Array.from(el.rows);if(rows.length>1&&!el.querySelector('[rowspan]:not([rowspan=\"1\"])')){let tail=el.cloneNode(false),cg=el.querySelector('colgroup');if(cg)tail.append(cg.cloneNode(true));let tb=document.createElement('tbody');tail.append(tb);while(over()&&el.rows.length>1)tb.prepend(el.rows[el.rows.length-1]);if(tb.rows.length){for(let r of rows.filter(r=>r.dataset.header==='1')){if(el.contains(r))tb.prepend(r.cloneNode(true));}queue.unshift(tail);}if(over()&&had){el.remove();next();box.append(el);}if(queue[0]===tail)next();continue;}}"+
        "if(el.tagName==='P'&&!el.querySelector('img,table,.page-break')&&el.textContent.length>80){let original=el.cloneNode(true),lo=1,hi=el.textContent.length-1,best=0;while(lo<=hi){let mid=(lo+hi)>>1,trial=original.cloneNode(true);el.replaceWith(trial);el=trial;split(el,mid);if(over())hi=mid-1;else{best=mid;lo=mid+1;}}el.replaceWith(original);el=original;if(best>0){let t=el.textContent;let boundary=t.lastIndexOf(' ',best);if(boundary>best/2)best=boundary+1;let tail=split(el,best);if(tail){tail.style.textIndent='0';queue.unshift(tail);next();continue;}}}"+
        "if(had){el.remove();next();queue.unshift(el);continue;}if(over()){box.style.height='auto';page.style.height='auto';page.dataset.oversize='1';}if(queue.length)next();}"+
        "for(let [i,p] of Array.from(pages.children).entries()){for(let n of p.querySelectorAll('.field-page'))n.textContent=i+1;for(let n of p.querySelectorAll('.field-pages'))n.textContent=count;}window.glReady=true;}window.addEventListener('load',()=>{(document.fonts?document.fonts.ready:Promise.resolve()).then(()=>{try{paginate()}catch(e){let src=document.getElementById('source');src.style.display='block';src.className='page';document.getElementById('pages').remove();let warn=document.createElement('div');warn.className='warning';warn.textContent='Не удалось разбить на страницы; показан непрерывный документ';document.body.prepend(warn);window.glReady=true;}})});";
}
