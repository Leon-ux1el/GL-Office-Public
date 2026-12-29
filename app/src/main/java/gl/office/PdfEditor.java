package gl.office;

import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;

final class PdfEditor {
    interface Success { void accept(byte[] bytes); }
    interface Failure { void accept(Exception e); }
    private static final class Page {
        final int index;
        int rotation;
        final List<List<float[]>> lines=new ArrayList<>();
        final List<JSONObject> texts=new ArrayList<>();
        final Map<String,JSONObject> changes=new LinkedHashMap<>();
        JSONArray blocks;
        boolean hasEdits() { return !texts.isEmpty() || !changes.isEmpty(); }
        Page(int index) { this.index=index; }
    }
    private final OfficeActivity activity;
    private final byte[] original;
    private final List<Page> pages=new ArrayList<>();
    private File temp;
    private PdfRenderer renderer;
    private int index;
    private enum Mode { VIEW, PEN, TEXT }
    private Mode mode=Mode.VIEW;
    private Page shown;
    private Bitmap bitmap;
    private LinearLayout target;
    private WebView engine;
    private boolean ready;
    private Job job;
    private static final class Job {
        final String command;
        final java.util.function.Consumer<String> complete;
        final Failure failure;
        Job(String command,java.util.function.Consumer<String> complete,Failure failure) {
            this.command=command; this.complete=complete; this.failure=failure;
        }
    }
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());

    PdfEditor(OfficeActivity activity,byte[] original) {
        this.activity=activity; this.original=original;
        if(original==null) { pages.add(new Page(0)); return; }
        try {
            temp=File.createTempFile("office-pdf-",".pdf",activity.getCacheDir());
            try(FileOutputStream out=new FileOutputStream(temp)) { out.write(original); }
            ParcelFileDescriptor fd=ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY);
            try { renderer=new PdfRenderer(fd); }
            catch(Exception e) { fd.close(); throw e; }
            int n=renderer.getPageCount();
            if(n<1 || n>500) throw new IOException("Поддерживаются PDF от 1 до 500 страниц");
            for(int i=0;i<n;i++) pages.add(new Page(i));
        } catch(Exception e) {
            close();
            throw new IllegalArgumentException(e instanceof SecurityException?"PDF защищён паролем":"Не удалось открыть PDF. Проверь формат и количество страниц.",e);
        }
    }
    void close() {
        closeEngine();
        if(renderer!=null) { renderer.close(); renderer=null; }
        if(bitmap!=null) { bitmap.recycle(); bitmap=null; }
        if(temp!=null) { temp.delete(); temp=null; }
    }
    private void closeEngine() {
        handler.removeCallbacksAndMessages(null);
        job=null; ready=false;
        if(engine!=null) {
            engine.removeJavascriptInterface("OfficePdf");
            engine.destroy();
            engine=null;
        }
    }
    void show(LinearLayout target) { this.target=target; update(); }
    private void update() {
        target.removeAllViews();
        LinearLayout bar=activity.toolRow(target);
        activity.tool(bar,"‹","Пред. стр.",OfficeActivity.RED,() -> move(-1));
        TextView position=activity.label((index+1)+" / "+pages.size(),15,OfficeActivity.RED);
        position.setGravity(Gravity.CENTER);
        bar.addView(position,new LinearLayout.LayoutParams(0,-2,1));
        activity.tool(bar,"›","След. стр.",OfficeActivity.RED,() -> move(1));
        Page model=pages.get(index);
        TextView tip=activity.label(mode==Mode.PEN?"Нарисуй пометку пальцем":
            mode==Mode.TEXT?"Коснись страницы там, где должен начаться текст":"Два пальца — масштаб и перемещение",12,OfficeActivity.MUTED);
        tip.setPadding(activity.dp(10),0,0,activity.dp(6));
        target.addView(tip);
        boolean refresh=shown!=model && model.hasEdits();
        if(shown!=model) {
            try { render(renderer,model.index); shown=model; }
            catch(Exception e) { activity.status("Не удалось показать страницу"); }
        }
        target.addView(new PinchFrame(activity,new CanvasView(model),mode==Mode.VIEW),new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout tools=activity.toolRow(target);
        activity.tool(tools,"T⁺","Текст",mode==Mode.TEXT?OfficeActivity.GREEN:OfficeActivity.RED,() -> {
            mode=mode==Mode.TEXT?Mode.VIEW:Mode.TEXT; update();
        });
        activity.tool(tools,"Aa","Править",OfficeActivity.RED,() -> editPage(model));
        activity.tool(tools,"✎","Перо",mode==Mode.PEN?OfficeActivity.GREEN:OfficeActivity.RED,() -> {
            mode=mode==Mode.PEN?Mode.VIEW:Mode.PEN; update();
        });
        activity.tool(tools,"⋯","Ещё",OfficeActivity.RED,this::pageTools);
        if(refresh) preview(model,() -> {},() -> {});
    }

    private void pageTools() {
        List<String> names=new ArrayList<>(Arrays.asList("Отменить последний штрих","Повернуть страницу","Сдвинуть влево","Сдвинуть вправо"));
        List<Runnable> actions=new ArrayList<>(Arrays.asList(
            () -> {
                List<List<float[]>> lines=pages.get(index).lines;
                if(!lines.isEmpty()) { lines.remove(lines.size()-1); activity.markDirty(); update(); }
            },
            () -> { Page p=pages.get(index); p.rotation=(p.rotation+90)%360; activity.markDirty(); update(); },
            () -> shift(-1), () -> shift(1)));
        if(original==null) {
            names.add("Добавить страницу");
            actions.add(() -> {
                if(pages.size()>=500) { activity.status("Лимит: 500 страниц"); return; }
                pages.add(++index,new Page(0)); activity.markDirty(); update();
            });
        }
        names.add("Удалить страницу");
        actions.add(() -> {
            if(pages.size()==1) { activity.status("Оставь хотя бы одну страницу"); return; }
            new OfficeDialogs(activity).setMessage("Удалить текущую страницу?")
                .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w) -> {
                    pages.remove(index); index=Math.min(index,pages.size()-1); activity.markDirty(); update();
                }).show();
        });
        activity.menu("Инструменты PDF",names.toArray(new String[0]),actions.toArray(new Runnable[0]));
    }

    private void render(PdfRenderer source,int index) {
        Bitmap next=null;
        if(source!=null) {
            try(PdfRenderer.Page page=source.openPage(index)) {
                double scale=1400.0/Math.max(page.getWidth(),page.getHeight());
                next=Bitmap.createBitmap(Math.max(1,(int)(page.getWidth()*scale)),Math.max(1,(int)(page.getHeight()*scale)),Bitmap.Config.ARGB_8888);
                next.eraseColor(Color.WHITE);
                page.render(next,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            } catch(RuntimeException e) {
                if(next!=null) next.recycle();
                throw e;
            }
        }
        if(bitmap!=null) bitmap.recycle();
        bitmap=next;
    }

    private void renderPreview(byte[] bytes) throws IOException {
        File file=File.createTempFile("office-preview-",".pdf",activity.getCacheDir());
        try {
            try(FileOutputStream out=new FileOutputStream(file)) { out.write(bytes); }
            ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer preview;
            try { preview=new PdfRenderer(fd); }
            catch(Exception e) { fd.close(); throw e; }
            try(PdfRenderer source=preview) { render(source,0); }
        } finally { file.delete(); }
    }

    private void preview(Page page,Runnable success,Runnable rollback) {
        activity.setBusy(true);
        Failure failure=e -> { rollback.run(); activity.error(e); };
        try {
            String command="savePdf("+new JSONArray().put(pageSpec(page,true))+",true)";
            runJob(command,value -> {
                try {
                    renderPreview(pdfBytes(value));
                    shown=page;
                    activity.setBusy(false);
                    success.run();
                    update();
                } catch(Exception e) { failure.accept(e); }
            },failure);
        } catch(Exception e) { failure.accept(e); }
    }

    private void editPage(Page page) {
        mode=Mode.VIEW;
        update();
        if(original==null || page.blocks!=null) { chooseText(page); return; }
        activity.setBusy(true);
        runJob("inspectPdf("+page.index+")",value -> {
            activity.setBusy(false);
            try {
                page.blocks=new JSONArray(value);
                chooseText(page);
            } catch(JSONException e) { activity.error(e); }
        },activity::error);
    }

    private void chooseText(Page page) {
        List<String> names=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        for(int i=0;i<page.texts.size();i++) {
            final int at=i;
            JSONObject item=page.texts.get(i);
            names.add("Добавлено · "+shortText(item.optString("text")));
            actions.add(() -> textDialog(page,at,(float)item.optDouble("x"),(float)item.optDouble("y")));
        }
        if(page.blocks!=null) for(int i=0;i<page.blocks.length();i++) {
            JSONObject item=page.blocks.optJSONObject(i);
            if(item==null) continue;
            String id=item.optString("id");
            JSONObject change=page.changes.get(id);
            String text=change==null?item.optString("text"):change.optString("value");
            names.add(text.isEmpty()?"Удалённый блок":shortText(text));
            actions.add(() -> replaceDialog(page,id,item.optString("text"),text));
        }
        if(names.isEmpty()) {
            new OfficeDialogs(activity).setTitle("Править текст")
                .setMessage("На странице нет поддерживаемых текстовых блоков. Кнопка «Текст» добавляет новую надпись.")
                .setPositiveButton("Закрыть",null).show();
            return;
        }
        activity.menu("Текст на этой странице",names.toArray(new String[0]),actions.toArray(new Runnable[0]));
    }
    private static String shortText(String value) {
        String line=value.replace('\n',' ');
        return line.length()>75?line.substring(0,75)+"…":line;
    }
    private void replaceDialog(Page page,String id,String originalText,String current) {
        EditText field=activity.field("Текст блока",true);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(500)});
        field.setText(current);
        field.setSelectAllOnFocus(true);
        new OfficeDialogs(activity).setTitle("Править текст")
            .setMessage("Пустое поле удаляет текст блока.")
            .setView(field).setNegativeButton("Отмена",null).setPositiveButton("Применить",(d,w) -> {
                String value=field.getText().toString();
                if(value.equals(current)) return;
                JSONObject previous=page.changes.get(id);
                try {
                    if(value.equals(originalText)) page.changes.remove(id);
                    else page.changes.put(id,new JSONObject().put("id",id).put("original",originalText).put("value",value));
                    preview(page,activity::markDirty,() -> {
                        if(previous==null) page.changes.remove(id); else page.changes.put(id,previous);
                    });
                } catch(JSONException e) { activity.error(e); }
            }).show();
    }
    private void textDialog(Page page,int at,float x,float y) {
        JSONObject previous=at>=0?page.texts.get(at):null;
        LinearLayout form=activity.column();
        form.setPadding(activity.dp(16),activity.dp(8),activity.dp(16),0);
        EditText field=activity.field("Введи текст",false);
        field.setMinLines(3);
        field.setMaxLines(6);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(1000)});
        form.addView(field,new LinearLayout.LayoutParams(-1,-2));
        int[] sizes={10,12,14,18,24,32};
        String[] captions={"10 pt","12 pt","14 pt","18 pt","24 pt","32 pt"};
        Spinner size=spinner(captions,previous==null?2:previous.optInt("sizeIndex",2));
        Spinner color=spinner(new String[]{"Чёрный","Синий","Красный"},previous==null?0:previous.optInt("color",0));
        LinearLayout styles=activity.row();
        styles.addView(size,new LinearLayout.LayoutParams(0,-2,1));
        styles.addView(color,new LinearLayout.LayoutParams(0,-2,1));
        form.addView(styles);
        if(previous!=null) field.setText(previous.optString("text"));
        android.app.AlertDialog.Builder dialog=new OfficeDialogs(activity)
            .setTitle(previous==null?"Добавить текст":"Править добавленный текст").setView(form)
            .setNegativeButton("Отмена",null).setPositiveButton("Применить",(d,w) -> {
                String text=field.getText().toString().replace("\r","").replace("\t","    ");
                if(text.trim().isEmpty()) { activity.status("Введи текст"); return; }
                if(previous==null && page.texts.size()>=100) { activity.status("Лимит: 100 надписей на странице"); return; }
                int sizeIndex=size.getSelectedItemPosition();
                try {
                    JSONObject item=new JSONObject().put("text",text).put("x",x).put("y",y)
                        .put("size",sizes[sizeIndex]).put("sizeIndex",sizeIndex).put("color",color.getSelectedItemPosition());
                    if(previous==null) page.texts.add(item); else page.texts.set(at,item);
                    preview(page,() -> { mode=Mode.VIEW; activity.markDirty(); },() -> {
                        if(previous==null) page.texts.remove(item); else page.texts.set(at,previous);
                    });
                } catch(JSONException e) { activity.error(e); }
            });
        if(previous!=null) dialog.setNeutralButton("Удалить",(d,w) -> {
            page.texts.remove(at);
            preview(page,activity::markDirty,() -> page.texts.add(at,previous));
        });
        dialog.show();
    }
    private Spinner spinner(String[] values,int selected) {
        Spinner spinner=new Spinner(activity);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        return spinner;
    }
    private void move(int delta) {
        int next=index+delta;
        if(next>=0 && next<pages.size()) { index=next; update(); }
    }
    private void shift(int delta) {
        int next=index+delta;
        if(next>=0 && next<pages.size()) {
            Collections.swap(pages,index,next); index=next; activity.markDirty(); update();
        }
    }
    private final class CanvasView extends View {
        private final Page model;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final RectF rect=new RectF();
        private final Matrix transform=new Matrix(), inverse=new Matrix();
        private List<float[]> line;
        private final float bw=bitmap==null?595:bitmap.getWidth(), bh=bitmap==null?842:bitmap.getHeight();
        CanvasView(Page model) { super(activity); this.model=model; setContentDescription("Страница "+(index+1)); }
        @Override protected void onSizeChanged(int w,int h,int ow,int oh) {
            int pad=activity.dp(10);
            boolean turned=model.rotation%180!=0;
            float scale=Math.max(0,Math.min((w-2f*pad)/(turned?bh:bw),(h-2f*pad)/(turned?bw:bh)));
            rect.set(0,0,bw,bh);
            transform.reset();
            transform.postTranslate(-bw/2,-bh/2);
            transform.postRotate(model.rotation);
            transform.postScale(scale,scale);
            transform.postTranslate(w/2f,h/2f);
            transform.invert(inverse);
        }
        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.concat(transform);
            paint.setColor(Color.WHITE);
            canvas.drawRect(rect,paint);
            if(bitmap!=null && !bitmap.isRecycled()) canvas.drawBitmap(bitmap,null,rect,paint);
            paint.setColor(0xffe82138); paint.setStrokeWidth(Math.min(bw,bh)*0.0045f); paint.setStrokeCap(Paint.Cap.ROUND);
            for(List<float[]> path:model.lines) {
                if(path.size()==1) canvas.drawCircle(path.get(0)[0]*bw,path.get(0)[1]*bh,paint.getStrokeWidth()/2,paint);
                for(int i=1;i<path.size();i++) {
                    float[] a=path.get(i-1), b=path.get(i);
                    canvas.drawLine(a[0]*bw,a[1]*bh,b[0]*bw,b[1]*bh,paint);
                }
            }
            canvas.restore();
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if(mode==Mode.VIEW || activity.isBusy()) return false;
            int action=event.getActionMasked();
            float[] point={event.getX(),event.getY()};
            inverse.mapPoints(point);
            if(mode==Mode.TEXT) {
                if(action==MotionEvent.ACTION_DOWN) return rect.contains(point[0],point[1]);
                if(action==MotionEvent.ACTION_UP && rect.contains(point[0],point[1])) {
                    performClick();
                    textDialog(model,-1,point[0]/bw,point[1]/bh);
                }
                return true;
            }
            if(action==MotionEvent.ACTION_DOWN) {
                if(!rect.contains(point[0],point[1])) return false;
                if(model.lines.size()>=500) { activity.status("Лимит: 500 штрихов на странице"); return false; }
                line=new ArrayList<>();
                model.lines.add(line);
            }
            if(line==null) return false;
            if(action==MotionEvent.ACTION_CANCEL) { model.lines.remove(line); line=null; invalidate(); return true; }
            if(line.size()<2000) {
                point[0]=Math.min(1,Math.max(0,point[0]/bw));
                point[1]=Math.min(1,Math.max(0,point[1]/bh));
                line.add(point);
            }
            if(action==MotionEvent.ACTION_UP) { line=null; activity.markDirty(); performClick(); }
            invalidate(); return true;
        }
        @Override public boolean performClick() { return super.performClick(); }
    }
    private JSONObject pageSpec(Page page,boolean preview) throws JSONException {
        JSONObject item=new JSONObject().put("index",page.index).put("rotation",page.rotation)
            .put("texts",new JSONArray(page.texts)).put("changes",new JSONArray(page.changes.values()));
        JSONArray lines=new JSONArray();
        if(!preview) for(List<float[]> line:page.lines) {
            JSONArray points=new JSONArray();
            for(float[] point:line) points.put(new JSONArray().put(point[0]).put(point[1]));
            lines.put(points);
        }
        return item.put("lines",lines);
    }

    void export(Success success,Failure failure) {
        try {
            JSONArray spec=new JSONArray();
            for(Page page:pages) spec.put(pageSpec(page,false));
            String command="savePdf("+spec+")";
            if(command.length()>3_000_000) throw new IOException("Слишком много правок для одного экспорта");
            runJob(command,value -> {
                try { success.accept(pdfBytes(value)); }
                catch(Exception e) { failure.accept(e); }
            },failure);
        } catch(Exception e) { failure.accept(e); }
    }

    private byte[] pdfBytes(String value) throws IOException {
        byte[] bytes=Base64.decode(value,Base64.DEFAULT);
        if(bytes.length<5 || !new String(bytes,0,5,java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"))
            throw new IOException("Некорректный результат PDF");
        return bytes;
    }

    private void runJob(String command,java.util.function.Consumer<String> complete,Failure failure) {
        if(job!=null) { failure.accept(new IOException("PDF уже обрабатывается")); return; }
        job=new Job(command,complete,failure);
        Job pending=job;
        handler.postDelayed(() -> {
            if(job==pending) {
                closeEngine();
                pending.failure.accept(new IOException("Истекло время обработки PDF"));
            }
        },60000);
        try {
            if(engine==null) initEngine();
            else if(ready) engine.evaluateJavascript(command,null);
        } catch(Exception e) {
            closeEngine();
            failure.accept(e);
        }
    }

    private void initEngine() {
        engine=new WebView(activity);
        engine.getSettings().setJavaScriptEnabled(true);
        engine.getSettings().setBlockNetworkLoads(true);
        engine.getSettings().setAllowFileAccess(false);
        engine.getSettings().setAllowContentAccess(false);
        WebView current=engine;
        current.addJavascriptInterface(new Object() {
            private final StringBuilder data=new StringBuilder();
            private boolean tooLarge;
            @JavascriptInterface public synchronized void chunk(String s) {
                if(data.length()+s.length()<=48_000_000 && !tooLarge) data.append(s); else tooLarge=true;
            }
            @JavascriptInterface public synchronized void done() {
                String result=tooLarge?null:data.toString();
                data.setLength(0);
                tooLarge=false;
                if(result==null) error("Результат превышает лимит размера"); else finish(current,result,null);
            }
            @JavascriptInterface public void inspected(String s) { finish(current,s,null); }
            @JavascriptInterface public synchronized void error(String message) {
                data.setLength(0); tooLarge=false;
                finish(current,null,new IOException("PDF: "+message));
            }
        },"OfficePdf");
        current.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request) { return true; }
            @Override public void onPageFinished(WebView view,String url) {
                if(engine!=current || ready || !"file:///android_asset/pdf.html".equals(url)) return;
                ready=true;
                if(original!=null) {
                    int step=48*1024;
                    for(int offset=0;offset<original.length;offset+=step) {
                        String chunk=Base64.encodeToString(original,offset,Math.min(step,original.length-offset),Base64.NO_WRAP);
                        view.evaluateJavascript("pushPart('"+chunk+"')",null);
                    }
                }
                if(job!=null) view.evaluateJavascript(job.command,null);
            }
        });
        current.loadUrl("file:///android_asset/pdf.html");
    }
    private void finish(WebView current,String value,Exception error) {
        activity.runOnUiThread(() -> {
            if(engine!=current || job==null) return;
            Job pending=job;
            job=null;
            handler.removeCallbacksAndMessages(null);
            if(error==null) pending.complete.accept(value); else pending.failure.accept(error);
        });
    }
}
