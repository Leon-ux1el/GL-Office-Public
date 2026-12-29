package gl.office;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.print.*;
import android.webkit.*;
import android.widget.*;

/** A local, isolated document canvas; no file access or native Javascript bridge. */
final class DocumentView {
    final WebView web;
    private final OfficeActivity activity;
    private boolean ready,closed,printing,destroyAfterPrint;
    private WordHtml.Document document;
    private int generation;
    private String pendingPrint;
    private static String fontCss;
    DocumentView(OfficeActivity a) {
        activity=a; web=new ZoomWebView(a); web.setBackgroundColor(OfficeActivity.BG);
        WebSettings s=web.getSettings();
        s.setJavaScriptEnabled(true); // Trusted pagination code, document contents are escaped.
        s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true); s.setDomStorageEnabled(false);
        s.setSupportZoom(true); s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true);
        s.setDefaultTextEncodingName("UTF-8");
        if(Build.VERSION.SDK_INT>=29) s.setForceDark(WebSettings.FORCE_DARK_OFF);
        if(Build.VERSION.SDK_INT>=33) s.setAlgorithmicDarkeningAllowed(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request) {
                String url=request.getUrl().toString();
                if(request.hasGesture() && WordDocument.linkAllowed(url)) new OfficeDialogs(a)
                    .setTitle("Открыть ссылку?").setMessage(url).setNegativeButton("Отмена",null)
                    .setPositiveButton("Открыть",(d,w)-> { try { a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url))); } catch(Exception e) { a.error(e); } }).show();
                return true;
            }
            @Override public void onPageFinished(WebView view,String url) { if(!closed) checkReady(0,generation); }
        });
    }
    void show(WordHtml.Document doc) {
        document=doc; ready=false; generation++; pendingPrint=null;
        String html=doc.html.replace("color:#c6d3e5",String.format(java.util.Locale.ROOT,"color:#%06x",OfficeActivity.MUTED & 0xffffff)).replace("background:#202630",String.format(java.util.Locale.ROOT,"background:#%06x",OfficeActivity.BG & 0xffffff));
        try {
            if(fontCss==null) try(java.io.InputStream in=activity.getAssets().open("fonts/office-fonts.css")) { fontCss=new String(Formats.read(in,3*1024*1024),java.nio.charset.StandardCharsets.UTF_8); }
            html=html.replace("<style>","<style>"+fontCss);
        } catch(Exception e) { activity.status("Используются системные шрифты"); }
        web.loadDataWithBaseURL("https://gl.office.invalid/",html,"text/html","UTF-8",null);
    }
    private void checkReady(int attempt,int token) {
        if(closed || generation!=token) return;
        web.evaluateJavascript("window.glReady===true",result -> {
            if(closed || generation!=token) return;
            if("true".equals(result)) { ready=true; if(pendingPrint!=null) { String name=pendingPrint; pendingPrint=null; print(name); } return; }
            if(attempt<100) web.postDelayed(()->checkReady(attempt+1,token),100);
            else activity.status("Документ ещё подготавливается. Дождись отображения страниц.");
        });
    }
    void print(String name) {
        if(closed || document==null) return;
        if(!ready) { pendingPrint=name; activity.status("Подготавливаю страницы к печати…"); return; }
        PrintManager manager=(PrintManager)activity.getSystemService(Context.PRINT_SERVICE);
        if(manager==null) { activity.status("Служба печати недоступна"); return; }
        if(printing) { activity.status("Окно печати уже открыто"); return; }
        PrintDocumentAdapter delegate=web.createPrintDocumentAdapter(name);
        PrintDocumentAdapter adapter=new PrintDocumentAdapter() {
            @Override public void onStart() { delegate.onStart(); }
            @Override public void onLayout(PrintAttributes oldA,PrintAttributes newA,CancellationSignal cancel,LayoutResultCallback cb,Bundle extras) { delegate.onLayout(oldA,newA,cancel,cb,extras); }
            @Override public void onWrite(PageRange[] ranges,ParcelFileDescriptor destination,CancellationSignal cancel,WriteResultCallback cb) { delegate.onWrite(ranges,destination,cancel,cb); }
            @Override public void onFinish() { delegate.onFinish(); printing=false; if(destroyAfterPrint) destroy(); }
        };
        PrintAttributes.MediaSize paper=new PrintAttributes.MediaSize("GL_DOCUMENT","Размер документа",(int)Math.round(document.width*1000/72),(int)Math.round(document.height*1000/72));
        PrintAttributes attrs=new PrintAttributes.Builder().setMediaSize(paper)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build();
        printing=true;
        try { manager.print(name,adapter,attrs); } catch(Exception e) { printing=false; activity.error(e); }
    }
    void close() { if(printing) { destroyAfterPrint=true; return; } destroy(); }
    private void destroy() { if(closed) return; closed=true; web.stopLoading(); web.setWebViewClient(new WebViewClient()); web.destroy(); document=null; }
}
