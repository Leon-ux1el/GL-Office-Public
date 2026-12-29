package gl.office;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class OfficeActivity extends Activity {
    static int BG=0xff080b10, PANEL=0xff151b25, EDGE=0xff293547, TEXT=0xffe6edf5,
        MUTED=0xff9aa9bc, BLUE=0xff368ff5, GREEN=0xff48c9a0, RED=0xffef6874, ORANGE=0xffe7ad62, PURPLE=0xff368ff5;
    private static final int OPEN=10,SAVE=11,WORD_IMAGE=12,WORD_TEXT=13;
    private enum Kind {
        DOC("DOCX","Документ",BLUE,"application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        BOOK("XLSX","Таблица",GREEN,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        SLIDES("PPTX","Презентация",ORANGE,"application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        PDF("PDF","PDF",RED,"application/pdf"),
        TXT("TXT","Текст",PURPLE,"text/plain");
        final String extension,title,mime;
        int tint;
        Kind(String extension,String title,int tint,String mime) { this.extension=extension; this.title=title; this.tint=tint; this.mime=mime; }
    }

    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout root, area;
    private Kind kind;
    private String title;
    private boolean dirty,busy,imported,showing;
    private int revision, savedRevision;
    private String originalExtension;
    private EditText editor,slideTitle,slideBody;
    private List<Formats.Sheet> sheets;
    private List<Formats.Slide> slides;
    private int index,rowStart,colStart;
    private PdfEditor pdf;
    WordEditor word;
    private DocxWorkspace docx;
    private VaultUi vault;
    private String waitingName;
    private File waitingFile;

    @Override public void onCreate(Bundle state) {
        boolean light=getPreferences(0).getBoolean("light-theme",false);
        palette(light);
        int themeId=getResources().getIdentifier(light?"OfficeLightTheme":"OfficeTheme","style",getPackageName());
        if(themeId==0) themeId=getResources().getIdentifier(light?"OfficeLightTheme":"OfficeTheme","style","gl.office");
        if(themeId!=0) setTheme(themeId);
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if(state!=null && state.containsKey("waiting")) {
            waitingFile=new File(getCacheDir(),state.getString("waiting"));
            waitingName=state.getString("name");
        }
        vault=new VaultUi(this,state);
        home();
        if(state==null) openFromIntent(getIntent());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openFromIntent(intent);
    }
    private void openFromIntent(Intent intent) {
        if(intent==null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri uri=intent.getData();
        if(uri==null || !("content".equals(uri.getScheme()) || "file".equals(uri.getScheme()))) {
            status("Android не передал доступный файл");
            return;
        }
        if(busy) { status("Дождись завершения операции и снова открой файл"); return; }
        if(!dirty) { open(uri,intent.getType()); return; }
        new OfficeDialogs(this).setTitle("Есть несохранённые изменения")
            .setMessage("Открыть другой файл и сбросить текущие правки?")
            .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(d,w) -> open(uri,intent.getType())).show();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        vault.saveState(state);
        if(waitingFile!=null) { state.putString("waiting",waitingFile.getName()); state.putString("name",waitingName); }
    }
    @Override protected void onDestroy() {
        if(pdf!=null) pdf.close();
        if(word!=null) word.close();
        if(docx!=null) docx.close();
        worker.shutdown();
        super.onDestroy();
    }

    int dp(float value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    GradientDrawable frame(int color,int stroke,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius==0?0:Math.max(radius,12)));
        if(stroke!=0) bg.setStroke(dp(1),stroke);
        return bg;
    }
    android.graphics.drawable.Drawable flat() {
        return new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x30368ff5),frame(PANEL,0,14),frame(0xffffffff,0,14));
    }
    TextView label(String s,int size,int color) {
        TextView v=new TextView(this);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        return v;
    }
    LinearLayout column() {
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    LinearLayout row() {
        LinearLayout layout=new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }
    TextView button(String s,int tint,Runnable action) {
        TextView v=label(s,14,tint);
        v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(44));
        v.setPadding(dp(12),dp(5),dp(12),dp(5));
        v.setBackground(flat());
        v.setOnClickListener(w -> { if(!busy) action.run(); });
        return v;
    }
    void addButton(LinearLayout line,String s,int color,Runnable action) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
        lp.setMargins(0,0,dp(6),0);
        line.addView(button(s,color,action),lp);
    }
    LinearLayout bar(LinearLayout parent) {
        HorizontalScrollView scroller=new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        LinearLayout line=row();
        line.setPadding(dp(10),dp(5),dp(4),dp(5));
        scroller.setBackgroundColor(PANEL);
        scroller.addView(line);
        parent.addView(scroller,new LinearLayout.LayoutParams(-1,-2));
        return line;
    }
    LinearLayout toolRow(LinearLayout parent) {
        LinearLayout line=row();
        line.setPadding(dp(6),dp(4),dp(6),dp(4));
        line.setBackground(frame(PANEL,0,18));
        LinearLayout.LayoutParams panelParams=new LinearLayout.LayoutParams(-1,-2);
        panelParams.setMargins(dp(8),dp(4),dp(8),dp(6));
        parent.addView(line,panelParams);
        return line;
    }
    void tool(LinearLayout line,String glyph,String caption,int tint,Runnable action) {
        LinearLayout control=column();
        control.setGravity(Gravity.CENTER);
        control.setMinimumHeight(dp(52));
        control.setPadding(dp(2),dp(5),dp(2),dp(5));
        control.setBackground(flat());
        if(ToolIcon.supports(glyph)) {
            FrameLayout slot=new FrameLayout(this);
            slot.addView(new ToolIcon(this,glyph,tint),new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER));
            control.addView(slot,new LinearLayout.LayoutParams(-1,dp(25)));
        } else {
            TextView icon=label(glyph,21,tint);
            icon.setGravity(Gravity.CENTER);
            icon.setIncludeFontPadding(false);
            control.addView(icon,new LinearLayout.LayoutParams(-1,dp(25)));
        }
        TextView hint=label(caption,10,MUTED);
        hint.setGravity(Gravity.CENTER);
        hint.setIncludeFontPadding(false);
        control.addView(hint,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams slotParams=new LinearLayout.LayoutParams(0,-2,1);
        slotParams.setMargins(dp(3),0,dp(3),0);
        line.addView(control,slotParams);
        control.setContentDescription(caption);
        control.setOnClickListener(v -> { if(!busy) action.run(); });
    }
    void menu(String title,String[] labels,Runnable... actions) { showMenu(title,labels,false,actions); }
    void secureMenu(String title,String[] labels,Runnable... actions) { showMenu(title,labels,true,actions); }
    private void showMenu(String title,String[] labels,boolean secure,Runnable... actions) {
        Dialog dialog=new Dialog(this);
        SheetLayout body=new SheetLayout(this,dialog); body.setPadding(dp(16),dp(12),dp(16),dp(12));
        body.setBackground(frame(PANEL,0,24));
        View grip=new View(this); grip.setBackground(frame(MUTED,0,3));
        LinearLayout.LayoutParams gripParams=new LinearLayout.LayoutParams(dp(32),dp(4));
        gripParams.gravity=Gravity.CENTER; gripParams.bottomMargin=dp(14); body.addView(grip,gripParams);
        TextView heading=label(title,20,TEXT); heading.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        heading.setPadding(dp(6),0,dp(6),dp(12)); body.addView(heading);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(false); body.scroll=scroll; scroll.setVerticalScrollBarEnabled(true);
        LinearLayout list=column(); scroll.addView(list);
        for(int i=0;i<labels.length;i++) {
            final int action=i;
            LinearLayout item=row(); item.setMinimumHeight(dp(52)); item.setPadding(dp(12),dp(8),dp(12),dp(8));
            item.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x30368ff5),frame(BG,0,14),null));
            String glyph=menuGlyph(labels[i]);
            FrameLayout icon=new FrameLayout(this);
            if(ToolIcon.supports(glyph)) icon.addView(new ToolIcon(this,glyph,BLUE),new FrameLayout.LayoutParams(dp(21),dp(21),Gravity.CENTER));
            else { TextView symbol=label(glyph,19,BLUE); symbol.setGravity(Gravity.CENTER); icon.addView(symbol,new FrameLayout.LayoutParams(-1,-1)); }
            item.addView(icon,new LinearLayout.LayoutParams(dp(28),dp(32)));
            TextView caption=label(labels[i],15,TEXT); caption.setPadding(dp(12),0,dp(8),0);
            item.addView(caption,new LinearLayout.LayoutParams(0,-2,1));
            LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2); rowParams.bottomMargin=dp(7); list.addView(item,rowParams);
            item.setOnClickListener(v -> { dialog.dismiss(); if(action<actions.length && !busy) actions[action].run(); });
        }
        int maxHeight=Math.round(getResources().getDisplayMetrics().heightPixels*0.55f);
        list.measure(View.MeasureSpec.makeMeasureSpec(getResources().getDisplayMetrics().widthPixels-dp(64),View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        body.addView(scroll,new LinearLayout.LayoutParams(-1,Math.min(list.getMeasuredHeight(),maxHeight)));
        TextView close=button("Закрыть",BLUE,dialog::dismiss); body.addView(close,new LinearLayout.LayoutParams(-1,dp(44)));
        dialog.setContentView(body); dialog.setCanceledOnTouchOutside(true);
        android.view.Window window=dialog.getWindow();
        if(window!=null) { window.setBackgroundDrawableResource(android.R.color.transparent); window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); window.setDimAmount(0.5f); if(secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE); }
        dialog.show();
        if(window!=null) { window.setGravity(Gravity.BOTTOM); window.setLayout(Math.min(dp(560),getResources().getDisplayMetrics().widthPixels-dp(20)),-2); }

    }

    private void palette(boolean light) {
        BG=light?0xffedf2f8:0xff080b10; PANEL=light?0xffffffff:0xff151b25;
        EDGE=light?0xffcfdae8:0xff293547; TEXT=light?0xff182638:0xffe6edf5;
        MUTED=light?0xff53657b:0xff9aa9bc; BLUE=light?0xff1468ca:0xff368ff5;
        GREEN=light?0xff137456:0xff48c9a0; RED=light?0xffbc3246:0xffef6874;
        ORANGE=light?0xff956016:0xffe7ad62; PURPLE=BLUE;
        Kind.DOC.tint=BLUE; Kind.BOOK.tint=GREEN; Kind.PDF.tint=RED; Kind.SLIDES.tint=ORANGE; Kind.TXT.tint=BLUE;
    }
    private void themeMenu() {
        menu("Оформление",new String[]{"Тёмная · Kali Linux","Светлая · Чистый лист"},
            () -> chooseTheme(false),() -> chooseTheme(true));
    }
    private void chooseTheme(boolean light) {
        getPreferences(0).edit().putBoolean("light-theme",light).apply(); recreate();
    }
    private String menuGlyph(String label) {
        String text=label.toLowerCase(java.util.Locale.ROOT);
        if(text.contains("печат")) return "print";
        if(text.contains("удал")) return "×";
        if(text.contains("отмен")) return "↶";
        if(text.contains("повтор")) return "↷";
        if(text.contains("добав") || text.contains("созда")) return "+";
        if(text.contains("формул") || text.contains("справ")) return "?";
        if(text.contains("влев")) return "‹";
        if(text.contains("вправ")) return "›";
        if(text.contains("найт")) return "⌕";
        if(text.contains("сохран")) return "↓";
        if(text.contains("тем") || text.contains("фон")) return "◐";
        if(text.contains("копир") || text.contains("выдел")) return "▤";
        return "▱";
    }
    private void formulaHelp() { FormulaHelp.show(this); }

    void setBusy(boolean value) { busy=value; }
    void work(Runnable task) { worker.execute(task); }
    boolean isBusy() { return busy; }
    void status(String message) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
    void error(Exception e) {
        busy=false;
        if(isFinishing() || isDestroyed()) return;
        String message=e.getMessage();
        new OfficeDialogs(this).setTitle("Операция не завершена")
            .setMessage(message==null || message.isEmpty()?"Проверь файл и попробуй снова.":message)
            .setPositiveButton("Закрыть",null).show();
    }
    private void shell() {
        root=column();
        root.setBackgroundColor(BG);
        root.setFocusableInTouchMode(true);
        setContentView(root);
    }
    private void home() {
        if(pdf!=null) { pdf.close(); pdf=null; }
        if(word!=null) { word.close(); word=null; }
        if(docx!=null) { docx.close(); docx=null; }
        kind=null; editor=null; slideTitle=null; slideBody=null; sheets=null; slides=null; showing=false; dirty=false;
        shell();
        ScrollView scroll=new ScrollView(this);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,-1));
        LinearLayout list=column();
        list.setPadding(dp(18),dp(18),dp(18),dp(14));
        scroll.addView(list);
        TextView name=label("GL Office",30,TEXT);
        name.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        list.addView(name);
        LinearLayout themeBar=row();
        TextView theme=button(getPreferences(0).getBoolean("light-theme",false)?"☀  Светлая тема":"◐  Тёмная тема",BLUE,this::themeMenu);
        themeBar.addView(theme,new LinearLayout.LayoutParams(-1,-2)); list.addView(themeBar);
        TextView desc=label("Документы, таблицы, слайды и PDF",14,MUTED);
        desc.setPadding(0,0,0,dp(15));
        list.addView(desc);
        TextView open=button("▰  Открыть файл",BLUE,this::chooseOpen);
        open.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        open.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x30368ff5),frame(PANEL,0,7),null));
        LinearLayout quick=row();
        quick.addView(open,new LinearLayout.LayoutParams(0,dp(47),1));
        LinearLayout safe=row();
        tool(safe,"eye-off","Скрыть",BLUE,vault::show);
        quick.addView(safe,new LinearLayout.LayoutParams(dp(68),-2));
        list.addView(quick,new LinearLayout.LayoutParams(-1,-2));
        TextView create=label("СОЗДАТЬ ФАЙЛ",12,MUTED);
        create.setTypeface(Typeface.MONOSPACE);
        create.setPadding(0,dp(17),0,dp(6));
        list.addView(create);
        tile(list,Kind.DOC,"Текст и форматирование");
        tile(list,Kind.BOOK,"Ячейки, формулы и листы · CSV");
        tile(list,Kind.SLIDES,"Слайды и режим показа");
        tile(list,Kind.PDF,"Пометки и порядок страниц");
        tile(list,Kind.TXT,"Обычный текст UTF-8");
        TextView footer=label("GANS + LEON  ·  0.1.10",11,MUTED);
        footer.setTypeface(Typeface.MONOSPACE);
        footer.setPadding(0,dp(10),0,0);
        list.addView(footer);
    }
    private void tile(LinearLayout list,Kind k,String detail) {
        LinearLayout tile=row();
        tile.setPadding(dp(10),dp(7),dp(10),dp(7));
        tile.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x30368ff5),frame(PANEL,0,4),null));
        View icon=new FileIcon(k);
        tile.addView(icon,new LinearLayout.LayoutParams(dp(47),dp(42)));
        LinearLayout words=column();
        words.setPadding(dp(10),0,0,0);
        TextView main=label(k.title+"  ·  "+k.extension,15,TEXT);
        main.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        words.addView(main);
        words.addView(label(detail,12,MUTED));
        tile.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        tile.addView(label("+",22,k.tint));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(57));
        lp.bottomMargin=dp(6);
        list.addView(tile,lp);
        View rule=new View(this);
        rule.setBackgroundColor(EDGE);
        list.addView(rule,new LinearLayout.LayoutParams(-1,dp(1)));
        tile.setContentDescription("Создать "+k.title+" "+k.extension);
        tile.setOnClickListener(v -> { if(!busy) create(k); });
    }
    private final class FileIcon extends View {
        private final Kind type;
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path page=new android.graphics.Path(), corner=new android.graphics.Path();
        FileIcon(Kind type) {
            super(OfficeActivity.this);
            this.type=type;
            page.moveTo(7,2); page.lineTo(28,2); page.lineTo(38,12); page.lineTo(38,39);
            page.lineTo(7,39); page.close();
            corner.moveTo(28,2); corner.lineTo(38,12); corner.lineTo(28,12); corner.close();
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            canvas.save();
            canvas.scale(getWidth()/47f,getHeight()/42f);
            paint.setColor(0x55000000);
            canvas.drawRoundRect(9,4,40,41,3,3,paint);
            paint.setColor(type.tint);
            canvas.drawPath(page,paint);
            paint.setColor(0x90ffffff);
            canvas.drawPath(corner,paint);
            paint.setColor(BG);
            paint.setTextSize(8);
            paint.setTypeface(Typeface.create("monospace",Typeface.BOLD));
            paint.setTextAlign(android.graphics.Paint.Align.CENTER);
            canvas.drawText(type.extension,22.5f,26,paint);
            canvas.drawRect(13,31,32,33,paint);
            canvas.restore();
        }
    }
    private void create(Kind type) {
        kind=type;
        title=type.title;
        imported=false; originalExtension=null; dirty=false; index=0; rowStart=0; colStart=0;
        if(type==Kind.BOOK) sheets=new ArrayList<>(Collections.singletonList(new Formats.Sheet("Лист 1")));
        if(type==Kind.SLIDES) slides=new ArrayList<>(Collections.singletonList(new Formats.Slide("","",Formats.SLIDE_COLORS[0])));
        if(type==Kind.PDF) pdf=new PdfEditor(this,null);
        edit(null);
    }
    private void chooseOpen() {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(intent,OPEN); } catch(ActivityNotFoundException e) { error(e); }
    }
    private String fileName(Uri uri) {
        if("file".equals(uri.getScheme()) && uri.getLastPathSegment()!=null) return uri.getLastPathSegment();
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c!=null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        }
        return uri.getLastPathSegment()==null?"Файл":uri.getLastPathSegment();
    }
    private static String extensionForMime(String mime) {
        for(Kind k:Kind.values()) if(k.mime.equals(mime)) return k.extension.toLowerCase(Locale.ROOT);
        if(Arrays.asList("text/csv","application/csv","text/comma-separated-values").contains(mime)) return "csv";
        if("text/markdown".equals(mime) || "text/x-markdown".equals(mime)) return "md";
        return "";
    }
    private void open(Uri uri,String mime) {
        busy=true;
        worker.execute(() -> {
            try {
                String name=fileName(uri);
                String extension=name.lastIndexOf('.')<0?"":name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
                if(!Arrays.asList("docx","xlsx","pptx","pdf","txt","md","log","csv","doc","xls","ppt").contains(extension)) {
                    extension=extensionForMime(mime);
                    if(extension.isEmpty()) extension=extensionForMime(getContentResolver().getType(uri));
                }
                final String openedExtension=extension;
                byte[] bytes;
                try(InputStream in=getContentResolver().openInputStream(uri)) { bytes=Formats.read(in,Formats.MAX_FILE); }
                Kind type;
                Object content;
                switch(extension) {
                    case "txt": case "md": case "log":
                        type=Kind.TXT; content=readText(bytes); break;
                    case "docx": type=Kind.DOC; content=WordHtml.read(bytes); break;
                    case "xlsx": type=Kind.BOOK; content=Formats.openBook(bytes); break;
                    case "csv": type=Kind.BOOK; content=Formats.openCsv(readText(bytes)); break;
                    case "pptx": type=Kind.SLIDES; content=Formats.openSlides(bytes); break;
                    case "pdf": type=Kind.PDF; content=bytes; break;
                    case "doc": case "xls": case "ppt":
                        throw new IOException("Для этого файла нужна копия в DOCX, XLSX или PPTX.");
                    default: throw new IOException("Поддерживаются TXT, MD, LOG, DOCX, XLSX, CSV, PPTX и PDF.");
                }
                runOnUiThread(() -> openEditor(type,name,openedExtension,content));
            } catch(Exception e) { runOnUiThread(() -> error(e)); }
        });
    }
    private static String readText(byte[] bytes) throws IOException {
        if(bytes.length>2*1024*1024) throw new IOException("Текстовый файл превышает 2 МБ");
        String s=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        if(s.length()>1_000_000) throw new IOException("Текст превышает 1 000 000 символов");
        return s.startsWith("\ufeff")?s.substring(1):s;
    }
    @SuppressWarnings("unchecked")
    private void openEditor(Kind type,String name,String extension,Object content) {
        if(isFinishing() || isDestroyed()) return;
        busy=false;
        try {
            if(pdf!=null) { pdf.close(); pdf=null; }
            if(word!=null) { word.close(); word=null; }
        if(docx!=null) { docx.close(); docx=null; }
            if(type==Kind.PDF) pdf=new PdfEditor(this,(byte[])content);
            if(type==Kind.BOOK) sheets=(List<Formats.Sheet>)content;
            if(type==Kind.SLIDES) slides=(List<Formats.Slide>)content;
            kind=type; imported=true; originalExtension=extension; dirty=false; index=0; rowStart=0; colStart=0;
            title=name.lastIndexOf('.')>0 ? name.substring(0,name.lastIndexOf('.')) : name;
            edit(content);
        } catch(Exception e) { home(); error(e); }
    }
    private void edit(Object content) throws RuntimeException {
        shell();
        LinearLayout top=row();
        top.setPadding(dp(9),dp(5),dp(9),dp(5));
        LinearLayout back=row();
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(47),-2));
        tool(back,"‹","Назад",MUTED,this::leaveEditor);
        top.addView(back);
        TextView name=label(title,16,TEXT);
        name.setPadding(dp(9),0,dp(6),0);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        if(kind!=Kind.DOC) {
            LinearLayout printControl=row();
            tool(printControl,"print","Печать",BLUE,this::printCurrent);
            top.addView(printControl,new LinearLayout.LayoutParams(dp(54),-2));
        }
        LinearLayout saveControl=row();
        tool(saveControl,"↓","Сохранить",kind.tint,this::save);
        top.addView(saveControl,new LinearLayout.LayoutParams(dp(68),-2));
        root.addView(top);
        if(imported && (kind==Kind.DOC || kind==Kind.BOOK || kind==Kind.SLIDES || kind==Kind.PDF)) {
            TextView note=label(kind==Kind.PDF?"Сохранение в новую копию PDF":kind==Kind.DOC?"DOCX · просмотр страниц · масштаб двумя пальцами":"Упрощённый импорт · сохранение в новую копию",11,MUTED);
            note.setPadding(dp(12),0,0,dp(3));
            root.addView(note);
        }
        area=column();
        root.addView(area,new LinearLayout.LayoutParams(-1,0,1));
        switch(kind) {
            case DOC: try { docx=new DocxWorkspace(this,area,content); } catch(Exception e) { error(e); } break;
            case TXT: textEditor(content); break;
            case BOOK: book(); break;
            case SLIDES: presentation(); break;
            case PDF: pdf.show(area); break;
        }
        root.requestFocus();
    }
    EditText field(String hint,boolean single) {
        EditText value=new ZoomEditText(this);
        value.setTextColor(TEXT); value.setHintTextColor(MUTED);
        value.setTextSize(16);
        value.setPadding(dp(12),dp(9),dp(12),dp(9));
        value.setHint(hint);
        value.setSingleLine(single);
        if(!single) { value.setGravity(Gravity.TOP|Gravity.START); value.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); }
        value.setBackground(frame(PANEL,0,4));
        value.setHighlightColor(0x66368ff5);
        return value;
    }
    private void changed(EditText input,Runnable callback) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int st,int count,int after) { }
            public void onTextChanged(CharSequence s,int st,int before,int count) { markDirty(); if(callback!=null) callback.run(); }
            public void afterTextChanged(Editable e) { }
        });
    }
    void markDirty() { dirty=true; revision++; }
    private void textEditor(Object content) {
        editor=field("Начни писать текст…",false);
        editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1_000_000)});
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextColor(TEXT);
        editor.setHintTextColor(MUTED);
        editor.setBackground(frame(PANEL,0,4));
        editor.setPadding(dp(16),dp(15),dp(16),dp(15));
        if(content instanceof String) editor.setText((String)content);
        changed(editor,null);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1);
        lp.setMargins(dp(10),dp(5),dp(10),dp(10));
        area.addView(editor,lp);
        LinearLayout tools=toolRow(area);
        tool(tools,"⌕","Найти",PURPLE,() -> findText(false));
        tool(tools,"⇄","Заменить",PURPLE,() -> findText(true));
        tool(tools,"↶","Отменить",PURPLE,() -> editor.onTextContextMenuItem(android.R.id.undo));
        tool(tools,"⋯","Ещё",PURPLE,() -> menu("Инструменты текста",new String[]{"Выделить всё","Повторить ввод"},
            () -> { editor.requestFocus(); editor.selectAll(); },() -> editor.onTextContextMenuItem(android.R.id.redo)));
    }
    private void findText(boolean replace) {
        LinearLayout inputs=column();
        inputs.setPadding(dp(16),dp(8),dp(16),0);
        EditText search=field("Что найти",true);
        inputs.addView(search);
        EditText replacement=field("На что заменить",true);
        if(replace) inputs.addView(replacement);
        new OfficeDialogs(this).setTitle(replace?"Найти и заменить":"Найти")
            .setView(inputs).setNegativeButton("Отмена",null).setPositiveButton(replace?"Заменить одно":"Найти дальше",(d,w) -> {
                String query=search.getText().toString();
                if(query.isEmpty()) { status("Введи текст для поиска"); return; }
                Editable content=editor.getText();
                String text=content.toString();
                int hit=text.indexOf(query,Math.max(0,editor.getSelectionEnd()));
                if(hit<0) hit=text.indexOf(query);
                if(hit<0) { status("Совпадений нет"); return; }
                editor.requestFocus();
                editor.setSelection(hit,hit+query.length());
                if(replace) content.replace(hit,hit+query.length(),replacement.getText());
            }).show();
    }
    private void book() {
        area.removeAllViews();
        Formats.Sheet sheet=sheets.get(index);
        LinearLayout tabs=bar(area);
        for(int i=0;i<sheets.size();i++) {
            final int next=i;
            addButton(tabs,sheets.get(i).name,i==index?GREEN:MUTED,() -> { index=next; rowStart=colStart=0; book(); });
        }
        LinearLayout paging=toolRow(area);
        tool(paging,"↑","Вверх",GREEN,() -> { rowStart=Math.max(0,rowStart-25); book(); });
        tool(paging,"page-down","Вниз",GREEN,() -> { if(rowStart+25<sheet.rows) rowStart+=25; book(); });
        tool(paging,"←","Влево",GREEN,() -> { colStart=Math.max(0,colStart-8); book(); });
        tool(paging,"→","Вправо",GREEN,() -> { if(colStart+8<sheet.cols) colStart+=8; book(); });
        TextView hint=label("Два пальца — масштаб · Нажми ячейку для ввода",12,MUTED);
        hint.setPadding(dp(10),dp(4),0,dp(6)); area.addView(hint);
        ScrollView vertical=new ScrollView(this);
        area.addView(new PinchFrame(this,vertical),new LinearLayout.LayoutParams(-1,0,1));
        HorizontalScrollView horizontal=new HorizontalScrollView(this);
        vertical.addView(horizontal);
        LinearLayout grid=column();
        horizontal.addView(grid);
        Formula engine=new Formula(sheet.cells);
        int columns=Math.min(sheet.cols,colStart+8), rows=Math.min(sheet.rows,rowStart+25);
        for(int r=rowStart-1;r<rows;r++) {
            LinearLayout line=row();
            grid.addView(line);
            for(int c=colStart-1;c<columns;c++) {
                boolean header=r==rowStart-1 || c==colStart-1;
                String name=header?"":Formats.cellName(r,c);
                String value=header ? (r==rowStart-1?(c==colStart-1?"#":Formats.cellName(0,c).replace("1","")):Integer.toString(r+1)) : engine.display(name);
                boolean formula=sheet.cells.getOrDefault(name,"").startsWith("=");
                TextView cell=label(value,14,header||formula?GREEN:TEXT);
                cell.setGravity(header?Gravity.CENTER:Gravity.CENTER_VERTICAL);
                cell.setPadding(dp(6),0,dp(6),0);
                cell.setSingleLine();
                cell.setEllipsize(TextUtils.TruncateAt.END);
                cell.setBackground(frame(header?PANEL:BG,EDGE,0));
                line.addView(cell,new LinearLayout.LayoutParams(dp(c==colStart-1?40:94),dp(42)));
                if(!header) {
                    cell.setContentDescription(name+" "+value);
                    cell.setOnClickListener(v -> changeCell(sheet,name));
                }
            }
        }
        LinearLayout tools=toolRow(area);
        tool(tools,"⊕","Лист",GREEN,this::newSheet);
        tool(tools,"⊞","Ячейка",GREEN,() -> goToCell(sheet));
        tool(tools,"⋯","Ещё",GREEN,() -> menu("Инструменты таблицы",
            new String[]{"Добавить строки","Добавить столбцы","Справка по формулам"},
            () -> { sheet.rows=Math.min(Formats.MAX_ROWS,sheet.rows+25); book(); },
            () -> { sheet.cols=Math.min(Formats.MAX_COLS,sheet.cols+8); book(); },
            this::formulaHelp));
    }
    private void goToCell(Formats.Sheet sheet) {
        EditText field=field("Например, B12",true);
        new OfficeDialogs(this).setTitle("Перейти к ячейке").setView(field)
            .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(d,w) -> {
                String name=field.getText().toString().trim().toUpperCase(Locale.ROOT);
                if(!name.matches("[A-Z]{1,2}[1-9][0-9]{0,2}") || Formats.row(name)>=Formats.MAX_ROWS || Formats.col(name)>=Formats.MAX_COLS) {
                    status("Укажи адрес от A1 до AZ500"); return;
                }
                int row=Formats.row(name), col=Formats.col(name);
                sheet.rows=Math.max(sheet.rows,row+1); sheet.cols=Math.max(sheet.cols,col+1);
                rowStart=row/25*25; colStart=col/8*8;
                book();
                changeCell(sheet,name);
            }).show();
    }
    private void newSheet() {
        if(sheets.size()>=30) { status("Лимит: 30 листов"); return; }
        EditText name=field("Название листа",true);
        int n=sheets.size()+1;
        while(hasSheet("Лист "+n)) n++;
        name.setText("Лист "+n);
        new OfficeDialogs(this).setTitle("Новый лист").setView(name)
            .setNegativeButton("Отмена",null).setPositiveButton("Добавить",(d,w) -> {
                String label=name.getText().toString().trim();
                if(label.isEmpty() || label.length()>31 || label.matches(".*[\\\\/:?*\\[\\]].*") ||
                    label.startsWith("'") || label.endsWith("'") || hasSheet(label)) { status("Укажи уникальное название до 31 символа"); return; }
                sheets.add(new Formats.Sheet(label)); index=sheets.size()-1; rowStart=colStart=0; dirty=true; book();
            }).show();
    }
    private boolean hasSheet(String name) {
        for(Formats.Sheet sheet:sheets) if(sheet.name.equalsIgnoreCase(name)) return true;
        return false;
    }
    private void changeCell(Formats.Sheet sheet,String name) {
        if(busy) return;
        EditText value=field("Текст, число или формула",true);
        value.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1024)});
        value.setText(sheet.cells.getOrDefault(name,""));
        value.setSelection(value.length());
        AlertDialog dialog=new OfficeDialogs(this).setTitle("Ячейка "+name).setView(value)
            .setNegativeButton("Отмена",null).setPositiveButton("Применить",(d,w) -> {
                String input=value.getText().toString();
                if(input.isEmpty()) sheet.cells.remove(name); else sheet.cells.put(name,input);
                dirty=true; book();
            }).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        value.requestFocus();
        dialog.show();
    }

    private void presentation() {
        area.removeAllViews();
        Formats.Slide slide=slides.get(index);
        LinearLayout controls=toolRow(area);
        tool(controls,"‹","Пред. слайд",ORANGE,() -> moveSlide(-1));
        TextView position=label((index+1)+" / "+slides.size(),15,ORANGE);
        position.setGravity(Gravity.CENTER);
        controls.addView(position,new LinearLayout.LayoutParams(0,-2,1));
        tool(controls,"›","След. слайд",ORANGE,() -> moveSlide(1));
        ScrollView scroll=new ScrollView(this);
        area.addView(showing?new PinchFrame(this,scroll):scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout layout=column();
        layout.setPadding(dp(10),dp(10),dp(10),dp(10));
        scroll.addView(layout);
        LinearLayout card=column();
        card.setBackground(frame(slide.color,EDGE,10));
        card.setPadding(dp(16),dp(16),dp(16),dp(16));
        card.setMinimumHeight(dp(210));
        layout.addView(card,new LinearLayout.LayoutParams(-1,-2));
        if(showing) {
            TextView heading=label(slide.title,25,Color.WHITE);
            heading.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
            card.addView(heading);
            TextView body=label(slide.body,17,Color.WHITE);
            body.setPadding(0,dp(14),0,0); card.addView(body);
        } else {
            slideTitle=field("Заголовок слайда",false);
            slideTitle.setTextSize(22); slideTitle.setText(slide.title);
            slideTitle.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
            card.addView(slideTitle);
            changed(slideTitle,() -> slide.title=slideTitle.getText().toString());
            slideBody=field("Текст слайда",false);
            slideBody.setMinLines(5); slideBody.setText(slide.body);
            slideBody.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2500)});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(8);
            card.addView(slideBody,lp);
            changed(slideBody,() -> slide.body=slideBody.getText().toString());
        }
        LinearLayout tools=toolRow(area);
        if(showing) {
            tool(tools,"✎","Редактор",ORANGE,() -> { showing=false; presentation(); });
        } else {
            tool(tools,"⊕","Слайд",ORANGE,() -> {
                if(slides.size()>=Formats.MAX_SLIDES) { status("Лимит: 100 слайдов"); return; }
                slides.add(++index,new Formats.Slide("","",slide.color)); markDirty(); presentation();
            });
            tool(tools,"◐","Фон",ORANGE,() -> {
                String[] names={"Ночной синий","Тёмно-зелёный","Фиолетовый","Бордовый"};
                new OfficeDialogs(this).setTitle("Фон слайда").setItems(names,(dialog,which) -> {
                    slide.color=Formats.SLIDE_COLORS[which]; markDirty(); presentation();
                }).show();
            });
            tool(tools,"▷","Показ",ORANGE,() -> { hideKeyboard(); showing=true; presentation(); });
            tool(tools,"×","Удалить",RED,() -> {
                if(slides.size()==1) { status("Оставь хотя бы один слайд"); return; }
                new OfficeDialogs(this).setMessage("Удалить этот слайд?").setNegativeButton("Отмена",null)
                    .setPositiveButton("Удалить",(d,w) -> { slides.remove(index); index=Math.min(index,slides.size()-1); markDirty(); presentation(); }).show();
            });
        }
    }
    private void moveSlide(int delta) {
        int next=index+delta;
        if(next<0 || next>=slides.size()) return;
        hideKeyboard(); index=next; presentation();
    }
    void hideKeyboard() {
        View focus=getCurrentFocus();
        if(focus!=null) ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(),0);
    }
    private void leaveEditor() {
        if(busy) return;
        if(showing) { showing=false; presentation(); return; }
        hideKeyboard();
        if(!dirty) { home(); return; }
        new OfficeDialogs(this).setTitle("Есть несохранённые изменения")
            .setNegativeButton("Продолжить",null)
            .setNeutralButton("Выйти",(d,w) -> home())
            .setPositiveButton("Сохранить",(d,w) -> save()).show();
    }
    @Override public void onBackPressed() {
        if(!busy && docx!=null && docx.back()) return;
        if(!busy && docx==null && word!=null && word.back()) return;
        if(kind!=null) leaveEditor(); else if(!busy) super.onBackPressed();
    }
    @Override public boolean onKeyDown(int code,KeyEvent event) {
        return word!=null && word.volume(code) || super.onKeyDown(code,event);
    }
    void chooseWordImage() { chooseWordPart(WORD_IMAGE,"image/*"); }
    void chooseWordText() { chooseWordPart(WORD_TEXT,"text/*"); }
    private void chooseWordPart(int request,String mime) {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(intent,request); } catch(ActivityNotFoundException e) { error(e); }
    }
    private void readWordPart(Uri uri,boolean image) {
        WordEditor active=word;
        if(active==null) return;
        busy=true;
        worker.execute(() -> {
            try(InputStream input=getContentResolver().openInputStream(uri)) {
                if(image) {
                    WordDocument.ObjectPart part=WordEditor.readImage(input);
                    runOnUiThread(() -> { busy=false; if(word==active && !isDestroyed()) active.insertImage(part); });
                } else {
                    String value=readText(Formats.read(input,2*1024*1024));
                    runOnUiThread(() -> { busy=false; if(word==active && !isDestroyed()) active.insertText(value); });
                }
            } catch(Exception e) { runOnUiThread(() -> error(e)); }
        });
    }
    int currentRevision() { return revision; }
    String documentTitle() { return title; }
    void hideDocumentKeyboard() { hideKeyboard(); }
    private void printCurrent() {
        if(busy || kind==null) return;
        hideKeyboard();
        if(kind==Kind.DOC && docx!=null) { docx.print(); return; }
        if(kind==Kind.PDF) {
            busy=true;
            pdf.export(bytes -> { busy=false; OfficePrint.pdf(this,title,bytes); },this::error);
            return;
        }
        StringBuilder body=new StringBuilder();
        if(kind==Kind.TXT) body.append("<pre>").append(Formats.xml(editor.getText().toString())).append("</pre>");
        else if(kind==Kind.BOOK) {
            Formats.Sheet sheet=sheets.get(index);
            body.append("<h1>").append(Formats.xml(sheet.name)).append("</h1><table>");
            int lastRow=0,lastCol=0;
            for(String ref:sheet.cells.keySet()) { lastRow=Math.max(lastRow,Formats.row(ref)); lastCol=Math.max(lastCol,Formats.col(ref)); }
            for(int r=0;r<=lastRow;r++) { body.append("<tr>"); for(int c=0;c<=lastCol;c++) body.append("<td>").append(Formats.xml(sheet.cells.getOrDefault(Formats.cellName(r,c),""))).append("</td>"); body.append("</tr>"); }
            body.append("</table>");
        } else if(kind==Kind.SLIDES) {
            for(Formats.Slide slide:slides) body.append("<section style='break-after:page'><h1>").append(Formats.xml(slide.title)).append("</h1><pre>").append(Formats.xml(slide.body)).append("</pre></section>");
        }
        OfficePrint.html(this,title,body.toString());
    }
    private interface Export { byte[] build() throws Exception; }
    private void save() {
        if(busy) return;
        if(kind==Kind.BOOK && "csv".equals(originalExtension)) {
            new OfficeDialogs(this).setTitle("Формат сохранения")
                .setItems(new String[]{"XLSX · вся книга","CSV · текущий лист"},(d,w) -> saveAs(w==1)).show();
            return;
        }
        saveAs(false);
    }
    private void saveAs(boolean csv) {
        hideKeyboard();
        busy=true;
        savedRevision=revision;
        status("Готовлю файл…");
        final Kind saving=kind;
        final String extension=csv?"csv":saving==Kind.TXT && originalExtension!=null
            ?originalExtension:saving.extension.toLowerCase(Locale.ROOT);
        final String mime=csv?"text/csv":saving.mime;
        final String name=title+(imported?" — GL":"")+"."+extension;
        if(saving==Kind.PDF) {
            pdf.export(bytes -> prepareSave(mime,name,() -> bytes),this::error);
            return;
        }
        Export task;
        if(saving==Kind.TXT) {
            String value=editor.getText().toString(); task=() -> value.getBytes(StandardCharsets.UTF_8);
        } else if(saving==Kind.DOC) {
            byte[] original=docx==null?null:docx.original();
            if(original!=null) task=() -> original;
            else { WordDocument content=word.snapshot(); task=() -> WordDocument.write(content); }
        } else if(saving==Kind.BOOK) {
            List<Formats.Sheet> content=sheets;
            Formats.Sheet current=sheets.get(index);
            task=csv?() -> Formats.saveCsv(current):() -> Formats.saveBook(content);
        } else {
            List<Formats.Slide> content=new ArrayList<>();
            for(Formats.Slide slide:slides) content.add(new Formats.Slide(slide.title,slide.body,slide.color));
            task=() -> {
                try(InputStream in=getAssets().open("slide-template.pptx")) { return Formats.saveSlides(content,Formats.read(in,1000000)); }
            };
        }
        prepareSave(mime,name,task);
    }
    private void prepareSave(String mime,String name,Export task) {
        worker.execute(() -> {
            File temp=null;
            try {
                byte[] data=task.build();
                temp=File.createTempFile("office-save-",".bin",getCacheDir());
                try(OutputStream out=new FileOutputStream(temp)) { out.write(data); }
                final File result=temp;
                runOnUiThread(() -> {
                    if(isFinishing() || isDestroyed()) { result.delete(); return; }
                    waitingFile=result; waitingName=name;
                    Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime)
                        .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,name);
                    try { startActivityForResult(intent,SAVE); }
                    catch(ActivityNotFoundException e) { waitingFile.delete(); waitingFile=null; error(e); }
                });
            } catch(Exception e) {
                if(temp!=null) temp.delete();
                runOnUiThread(() -> error(e));
            }
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(vault.result(request,result,data)) return;
        Uri uri=data==null?null:data.getData();
        if(request==OPEN && result==RESULT_OK && uri!=null) open(uri,data.getType());
        if((request==WORD_IMAGE || request==WORD_TEXT) && result==RESULT_OK && uri!=null) readWordPart(uri,request==WORD_IMAGE);
        if(request!=SAVE) return;
        File temp=waitingFile; waitingFile=null;
        String name=waitingName; waitingName=null;
        if(temp==null || result!=RESULT_OK || uri==null) {
            if(temp!=null) temp.delete();
            busy=false; return;
        }
        busy=true;
        worker.execute(() -> {
            try(InputStream in=new FileInputStream(temp); OutputStream out=getContentResolver().openOutputStream(uri,"wt")) {
                if(out==null) throw new IOException("Не удалось открыть выбранное место для записи");
                byte[] buffer=new byte[8192];
                for(int n;(n=in.read(buffer))!=-1;) out.write(buffer,0,n);
            } catch(Exception e) { runOnUiThread(() -> error(e)); return; }
            finally { temp.delete(); }
            runOnUiThread(() -> { busy=false; if(revision==savedRevision) dirty=false; status("Сохранено: "+name); });
        });
    }
}
