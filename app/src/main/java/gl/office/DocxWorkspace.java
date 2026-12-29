package gl.office;

import android.app.AlertDialog;
import android.view.View;
import android.widget.*;

/** Preserve original DOCX for viewing/saving until the user explicitly edits a copy. */
final class DocxWorkspace {
    private final OfficeActivity a;
    private final LinearLayout editPane;
    private final DocumentView viewer;
    private final WordHtml.Document source;
    private boolean editing,closed,accepted;
    private int shownRevision=-1;
    private final int originalRevision;
    DocxWorkspace(OfficeActivity activity,LinearLayout parent,Object content) throws Exception {
        a=activity; originalRevision=a.currentRevision(); source=content instanceof WordHtml.Document?(WordHtml.Document)content:null;
        LinearLayout tools=a.toolRow(parent);
        a.tool(tools,"▱","Документ",OfficeActivity.BLUE,this::preview);
        a.tool(tools,"✎","Править",OfficeActivity.BLUE,this::edit);
        a.tool(tools,"print","Печать",OfficeActivity.BLUE,this::print);
        viewer=new DocumentView(a);
        parent.addView(viewer.web,new LinearLayout.LayoutParams(-1,0,1));
        editPane=a.column(); parent.addView(editPane,new LinearLayout.LayoutParams(-1,0,1));
        editPane.setVisibility(View.GONE);
        if(source!=null) { viewer.show(source); shownRevision=a.currentRevision(); }
        else {
            a.word=new WordEditor(a,editPane,content instanceof WordDocument?(WordDocument)content:new WordDocument());
            accepted=true; editing=true; editPane.setVisibility(View.VISIBLE); viewer.web.setVisibility(View.GONE);
        }
    }
    byte[] original() { return source!=null && a.currentRevision()==originalRevision?source.original:null; }
    private void edit() {
        if(closed || a.isBusy() || editing) return;
        if(source!=null && !accepted) {
            new OfficeDialogs(a).setTitle("Редактировать копию DOCX?")
                .setMessage("Просмотр сохраняет исходное оформление. Встроенный редактор пока упрощает сложные таблицы, стили и размещение объектов. Сохранение создаст отдельную копию; оригинал останется без изменений.")
                .setNegativeButton("Остаться в просмотре",null).setPositiveButton("Редактировать копию",(d,w)-> { accepted=true; startEditing(); }).show();
        } else startEditing();
    }
    private void startEditing() {
        if(a.word!=null) { showEditor(); return; }
        a.setBusy(true); a.status("Подготавливаю редактор…");
        a.work(()-> {
            try { WordDocument doc=WordDocument.read(source.original); a.runOnUiThread(()-> {
                a.setBusy(false); if(closed) return;
                a.word=new WordEditor(a,editPane,doc); showEditor();
            }); } catch(Exception e) { a.runOnUiThread(()->a.error(e)); }
        });
    }
    private void showEditor() { editing=true; viewer.web.setVisibility(View.GONE); editPane.setVisibility(View.VISIBLE); }
    void preview() { preview(false); }
    void print() { preview(true); }
    private void preview(boolean print) {
        if(closed || a.isBusy()) return;
        a.hideDocumentKeyboard();
        // An untouched imported package uses its original XML, not the simplified editor model.
        if(a.word==null || a.currentRevision()==shownRevision) { showPreview(); if(print) viewer.print(a.documentTitle()); return; }
        WordDocument current=a.word.snapshot(); final int revision=a.currentRevision(); a.setBusy(true);
        a.work(()-> {
            try { WordHtml.Document doc=WordHtml.read(WordDocument.write(current)); a.runOnUiThread(()-> {
                a.setBusy(false); if(closed) return; viewer.show(doc); shownRevision=revision; showPreview();
                if(print) viewer.print(a.documentTitle());
            }); } catch(Exception e) { a.runOnUiThread(()->a.error(e)); }
        });
    }
    private void showPreview() { editing=false; editPane.setVisibility(View.GONE); viewer.web.setVisibility(View.VISIBLE); }
    boolean back() { if(editing) { if(a.word!=null && a.word.back()) return true; preview(); return true; } return false; }
    void close() { closed=true; viewer.close(); }
}
