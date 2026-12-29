package gl.office;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.*;
import android.os.*;
import android.print.*;
import android.print.pdf.PrintedPdfDocument;
import android.widget.*;
import java.io.*;
import java.util.*;

final class OfficePrint {
    static void html(OfficeActivity a,String title,String body) {
        String html="<!doctype html><html><head><meta charset='UTF-8'><meta name='viewport' content='width=794'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; font-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'\"><style>@page{size:A4;margin:18mm}body{background:white;color:#111;font:12pt Arial,sans-serif;padding:18mm}table{border-collapse:collapse;width:100%;table-layout:fixed}td,th{border:1px solid #666;padding:5pt;overflow-wrap:anywhere}tr{break-inside:avoid}pre{white-space:pre-wrap;overflow-wrap:anywhere;font:11pt monospace}h1{font-size:20pt}@media print{body{padding:0}}</style></head><body>"+body+"<script>window.glReady=true;</script></body></html>";
        LinearLayout content=a.column();
        DocumentView viewer=new DocumentView(a);
        LinearLayout actions=a.toolRow(content); a.tool(actions,"print","Печать / PDF",OfficeActivity.BLUE,()->viewer.print(title));
        content.addView(viewer.web,new LinearLayout.LayoutParams(-1,0,1));
        Dialog dialog=new Dialog(a); dialog.setContentView(content); dialog.getWindow().setLayout(-1,-1);
        dialog.setOnDismissListener(d->viewer.close()); dialog.show(); dialog.getWindow().setLayout(-1,-1);
        viewer.show(new WordHtml.Document(null,html,false));
    }
    static void pdf(OfficeActivity a,String title,byte[] bytes) {
        PrintManager manager=(PrintManager)a.getSystemService(Context.PRINT_SERVICE);
        if(manager==null) { a.status("Служба печати недоступна"); return; }
        try {
            File file=File.createTempFile("office-print-",".pdf",a.getCacheDir());
            try(OutputStream out=new FileOutputStream(file)) { out.write(bytes); }
            PdfAdapter adapter=new PdfAdapter(a,file,title);
            try { manager.print(title,adapter,new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build()); }
            catch(Exception e) { adapter.onFinish(); throw e; }
        } catch(Exception e) { a.error(e); }
    }
    private static class PdfAdapter extends PrintDocumentAdapter {
        final OfficeActivity a; final File file; final String title;
        PrintAttributes attributes; int count;
        PdfAdapter(OfficeActivity a,File f,String t) { this.a=a;file=f;title=t; }
        @Override public void onLayout(PrintAttributes old,PrintAttributes next,CancellationSignal cancel,LayoutResultCallback cb,Bundle extras) {
            if(cancel.isCanceled()) { cb.onLayoutCancelled(); return; }
            try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY); PdfRenderer pdf=new PdfRenderer(fd)) {
                count=pdf.getPageCount(); attributes=next;
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(title).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build(),!next.equals(old));
            } catch(Exception e) { cb.onLayoutFailed("Не удалось прочитать PDF"); }
        }
        private boolean includes(PageRange[] ranges,int index) { for(PageRange range:ranges) if(index>=range.getStart() && index<=range.getEnd()) return true; return false; }
        @Override public void onWrite(PageRange[] ranges,ParcelFileDescriptor destination,CancellationSignal cancel,WriteResultCallback cb) {
            new Thread(()-> {
                List<PageRange> written=new ArrayList<>();
                PrintedPdfDocument output=new PrintedPdfDocument(a,attributes);
                try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer pdf=new PdfRenderer(fd);
                    OutputStream stream=new FileOutputStream(destination.getFileDescriptor())) {
                    for(int i=0;i<count;i++) if(includes(ranges,i)) {
                        if(cancel.isCanceled()) { a.runOnUiThread(cb::onWriteCancelled); return; }
                        try(PdfRenderer.Page source=pdf.openPage(i)) {
                            PdfDocument.Page page=output.startPage(i);
                            Rect area=page.getInfo().getContentRect();
                            float scale=Math.min(area.width()/(float)source.getWidth(),area.height()/(float)source.getHeight());
                            int width=Math.max(1,Math.round(source.getWidth()*2f)),height=Math.max(1,Math.round(source.getHeight()*2f));
                            if((long)width*height>12000000) { double shrink=Math.sqrt(12000000d/((double)width*height));width=(int)(width*shrink);height=(int)(height*shrink); }
                            Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                            try { bitmap.eraseColor(Color.WHITE); source.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                                float dw=source.getWidth()*scale,dh=source.getHeight()*scale;
                                RectF rect=new RectF(area.left+(area.width()-dw)/2,area.top+(area.height()-dh)/2,area.left+(area.width()+dw)/2,area.top+(area.height()+dh)/2);
                                page.getCanvas().drawBitmap(bitmap,null,rect,new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG));
                            } finally { bitmap.recycle(); }
                            output.finishPage(page); written.add(new PageRange(i,i));
                        }
                    }
                    if(cancel.isCanceled()) { a.runOnUiThread(cb::onWriteCancelled); return; }
                    output.writeTo(stream);
                    a.runOnUiThread(()->cb.onWriteFinished(written.toArray(new PageRange[0])));
                } catch(Exception e) { a.runOnUiThread(()-> { if(cancel.isCanceled()) cb.onWriteCancelled(); else cb.onWriteFailed("Не удалось подготовить PDF к печати"); }); } finally { output.close(); }
            },"GL-Office-print").start();
        }
        @Override public void onFinish() { file.delete(); }
    }
}
