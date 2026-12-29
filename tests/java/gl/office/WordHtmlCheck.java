package gl.office;
import java.nio.file.*;
public class WordHtmlCheck {
 public static void main(String[] args) throws Exception {
  for(int size=0;size<257;size++) {
   byte[] data=new byte[size];new java.util.Random(size).nextBytes(data);
   if(!WordHtml.base64(data).equals(java.util.Base64.getEncoder().encodeToString(data))) throw new AssertionError("base64");
  }
  byte[] minimal=WordDocument.write(new WordDocument());
  if(!WordHtml.read(minimal).html.contains("id='pages'")) throw new AssertionError("minimal package");
  java.util.Map<String,byte[]> bad=Formats.unpack(minimal);
  Formats.put(bad,"word/document.xml","<!DOCTYPE test [<!ENTITY bad SYSTEM 'file:///etc/passwd'>]><test>&bad;</test>");
  try { WordHtml.read(Formats.pack(bad)); throw new AssertionError("DTD accepted"); } catch(java.io.IOException expected) { }
  for(String name:new String[]{"complex","escaping","landscape"}) {
   byte[] b=Files.readAllBytes(Paths.get(args[0]+"/"+name+".docx"));
   WordHtml.Document doc=WordHtml.read(b);
   if(!java.util.Arrays.equals(b,doc.original)) throw new AssertionError("source bytes");
   if(name.equals("complex") && (!doc.html.contains("rowspan='2'") || !doc.html.contains("colspan='4'") || !doc.html.contains("data:image/png;base64,") || !doc.html.contains("#DBEAFE") || !doc.html.contains("border-top:0.5pt solid") || !doc.html.contains("font-size:14.0pt") || !doc.html.contains("class='field-page'") || !doc.html.contains("class='field-pages'"))) throw new AssertionError("rich elements");
   if(name.equals("escaping") && doc.html.contains("<script>window.HACKED")) throw new AssertionError("HTML escape");
   if(name.equals("landscape") && !doc.landscape) throw new AssertionError("orientation");
   Files.write(Paths.get(args[0]+"/"+name+".html"),doc.html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
   System.out.println(name+": OOXML checks passed");
  }
 }
}
