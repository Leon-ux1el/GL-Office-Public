package gl.office;

import android.app.AlertDialog;
import android.graphics.*;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.*;
import android.text.style.AlignmentSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.BreakIterator;
import java.util.*;
import java.util.function.UnaryOperator;
import static gl.office.Formats.*;
import static gl.office.WordDocument.*;

final class WordEditor {
    private static final String[] TABS={"Текст","Вставка","Вид","Проверка","Рисовать"};
    private static final String[] FONT_NAMES={"По умолчанию","Arial","Times New Roman","Courier New","Georgia"};
    private static final String[] FONT_VALUES={"","Arial","Times New Roman","Courier New","Georgia"};
    private static final String[] COLOR_NAMES={"По умолчанию","Чёрный","Красный","Золотой","Зелёный","Синий","Белый"};
    private static final String[] COLORS={"","000000","CF3737","C2860F","17804E","2366CA","FFFFFF"};
    private static final String[] MARKER_NAMES={"Без выделения","Жёлтый","Зелёный","Бирюзовый","Розовый","Красный","Синий"};
    private static final String[] MARKERS={"","yellow","green","cyan","magenta","red","blue"};
    private final OfficeActivity a;
    private final WordDocument layout;
    private final EditText text;
    private final LinearLayout ribbon;
    private ScrollView ribbonScroll;
    private int availableHeight;
    private final Deque<State> undo=new ArrayDeque<>(), redo=new ArrayDeque<>();
    private int tab=-1, surface, zoom=100, pendingAt=-1;
    private boolean reading, volume, suppress, closing, showChanges=true;
    private String removedText="";
    private final android.util.LruCache<ObjectPart,Bitmap> thumbnails=new android.util.LruCache<ObjectPart,Bitmap>(10*1024*1024) {
        @Override protected int sizeOf(ObjectPart object,Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };
    private int insertedAt, insertedCount;
    private Style pending, typingStyle, copied;
    private TextToSpeech speech;
    private boolean voiceReady;
    private String author;
    private String queuedSpeech;

    WordEditor(OfficeActivity activity,LinearLayout parent,WordDocument doc) {
        a=activity;
        layout=doc.layoutCopy();
        author=a.getPreferences(0).getString("word-author","LEON");
        text=a.field("Начни писать документ…",false);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_TEXT)});
        text.setPadding(a.dp(20),a.dp(20),a.dp(20),a.dp(18));
        applyView();
        SpannableStringBuilder initial=new SpannableStringBuilder();
        for(int i=0;i<doc.paragraphs.size();i++) {
            Paragraph p=doc.paragraphs.get(i);
            int start=initial.length();
            for(Piece piece:p.pieces) {
                if(piece.object!=null) {
                    int at=initial.length(); initial.append(OBJECT);
                    initial.setSpan(new Embedded(piece.object),at,at+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else {
                    int at=initial.length(); initial.append(piece.text.replace('\u000b','\u2028'));
                    if(initial.length()>at && !piece.style.same(Style.DEFAULT))
                        initial.setSpan(new CharacterStyle(piece.style),at,initial.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if(initial.length()>at && piece.insertion!=null) addRevision(initial,at,initial.length(),piece.insertion);
                }
            }
            if(i+1<doc.paragraphs.size()) initial.append('\n');
            setParagraph(initial,start,initial.length(),p.style);
        }
        text.setText(initial);
        text.setSelection(0);
        text.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {
                if(suppress) return;
                remember();
                typingStyle=pending!=null && pendingAt==end()?pending:styleAt(text.getText(),start);
                removedText=layout.tracking && count>0?removedForTracking(text.getText(),start,start+count):"";
            }
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                insertedAt=start; insertedCount=count;
            }
            public void afterTextChanged(Editable e) {
                if(suppress) return;
                int at=insertedAt,count=insertedCount;
                if(count>0 && typingStyle!=null) applyRange(e,at,at+count,old->typingStyle);
                if(layout.tracking) trackEdit(e,at,count);
                if(pending!=null) {
                    if(pending==typingStyle) pendingAt=end();
                    else pending=null;
                }
                a.markDirty();
            }
        });
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1);
        lp.setMargins(a.dp(9),a.dp(4),a.dp(9),a.dp(5));
        parent.addView(text,lp);
        ribbon=a.column();
        ribbon.setBackgroundColor(OfficeActivity.PANEL);
        parent.addView(ribbon,new LinearLayout.LayoutParams(-1,-2));
        refreshRibbon();
        parent.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int height=b-t;
            if(height==availableHeight || height<=0) return;
            availableHeight=height;
            if(ribbonScroll!=null && ribbonScroll.getLayoutParams().height!=panelHeight()) {
                ribbonScroll.getLayoutParams().height=panelHeight();
                ribbonScroll.requestLayout();
            }
        });
    }

    void close() { closing=true; thumbnails.evictAll(); if(speech!=null) { speech.stop(); speech.shutdown(); speech=null; } }
    boolean back() { if(tab<0) return false; tab=-1; refreshRibbon(); return true; }
    boolean volume(int key) {
        if(!volume || key!=KeyEvent.KEYCODE_VOLUME_UP && key!=KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        int content=Math.max(0,text.getLayout()==null?0:text.getLayout().getHeight()-text.getHeight()+text.getPaddingTop()+text.getPaddingBottom());
        int direction=key==KeyEvent.KEYCODE_VOLUME_UP?-1:1;
        text.scrollTo(0,Math.max(0,Math.min(content,text.getScrollY()+direction*text.getHeight()*4/5)));
        return true;
    }
    private int start() { return Math.max(0,Math.min(text.getSelectionStart(),text.getSelectionEnd())); }
    private int end() { return Math.max(0,Math.max(text.getSelectionStart(),text.getSelectionEnd())); }
    private void select(int start,int end) {
        text.requestFocus();
        text.setSelection(Math.min(start,text.length()),Math.min(end,text.length()));
        text.bringPointIntoView(Math.min(start,text.length()));
    }
    private void applyView() {
        int[] paper={OfficeActivity.PANEL,0xfffffdf7,0xfff2e2c5,0xff07090d};
        text.setBackground(a.frame(paper[surface],0,4));
        text.setTextColor(light()?0xff202734:OfficeActivity.TEXT);
        text.setHintTextColor(light()?0xff526276:OfficeActivity.MUTED);
        text.setTextSize(16f*zoom/100);
        text.invalidate();
    }
    private boolean light() { return surface==1 || surface==2 || surface==0 && a.getPreferences(0).getBoolean("light-theme",false); }
    private void divider(LinearLayout parent) {
        View line=new View(a);
        line.setBackgroundColor(OfficeActivity.EDGE);
        parent.addView(line,new LinearLayout.LayoutParams(-1,a.dp(1)));
    }
    private int panelHeight() {
        int height=availableHeight>0?availableHeight:a.dp(a.getResources().getConfiguration().screenHeightDp);
        return Math.min(a.dp(242),Math.max(a.dp(78),height/3));
    }
    private void refreshRibbon() {
        ribbon.removeAllViews();
        ribbonScroll=null;
        divider(ribbon);
        LinearLayout tabs=a.row();
        ribbon.addView(tabs,new LinearLayout.LayoutParams(-1,-2));
        String[] symbols={"Aa","+","◐","✓","✎"};
        for(int i=0;i<TABS.length;i++) {
            final int which=i;
            a.tool(tabs,symbols[i],TABS[i],tab==i?OfficeActivity.BLUE:OfficeActivity.MUTED,() -> {
                a.hideKeyboard(); tab=tab==which?-1:which; refreshRibbon();
            });
        }
        if(tab<0) return;
        divider(ribbon);
        ScrollView scroll=new ScrollView(a);
        scroll.setFillViewport(false);
        ribbonScroll=scroll;
        ribbon.addView(scroll,new LinearLayout.LayoutParams(-1,panelHeight()));
        LinearLayout menu=a.column();
        menu.setPadding(a.dp(9),a.dp(4),a.dp(9),a.dp(6));
        scroll.addView(menu);
        switch(tab) {
            case 0: textPanel(menu); break;
            case 1: insertPanel(menu); break;
            case 2: viewPanel(menu); break;
            case 3: reviewPanel(menu); break;
            case 4: drawPanel(menu); break;
            default: break;
        }
    }
    private void heading(LinearLayout panel,String title) {
        TextView label=a.label(title,11,OfficeActivity.MUTED);
        label.setPadding(a.dp(10),a.dp(10),0,a.dp(3));
        panel.addView(label);
    }
    private void command(LinearLayout panel,String icon,String caption,Runnable task) {
        LinearLayout item=a.row();
        item.setMinimumHeight(a.dp(43));
        item.setPadding(a.dp(8),0,a.dp(8),0);
        item.setBackground(a.flat());
        FrameLayout slot=new FrameLayout(a);
        if(ToolIcon.supports(icon)) slot.addView(new ToolIcon(a,icon,OfficeActivity.BLUE),new FrameLayout.LayoutParams(a.dp(21),a.dp(21),Gravity.CENTER));
        else {
            TextView symbol=a.label(icon,18,OfficeActivity.BLUE);
            symbol.setGravity(Gravity.CENTER);
            slot.addView(symbol,new FrameLayout.LayoutParams(-1,-1));
        }
        item.addView(slot,new LinearLayout.LayoutParams(a.dp(30),a.dp(30)));
        item.addView(a.label(caption,14,OfficeActivity.TEXT),new LinearLayout.LayoutParams(0,-2,1));
        item.addView(a.label("›",18,OfficeActivity.MUTED));
        item.setOnClickListener(v -> { if(!a.isBusy()) task.run(); });
        panel.addView(item,new LinearLayout.LayoutParams(-1,-2));
    }
    private void textPanel(LinearLayout p) {
        heading(p,"ШРИФТ");
        LinearLayout quick=a.toolRow(p);
        a.tool(quick,"B","Жирный",OfficeActivity.BLUE,() -> toggle(BOLD));
        a.tool(quick,"𝘐","Курсив",OfficeActivity.BLUE,() -> toggle(ITALIC));
        a.tool(quick,"U̲","Подчерк.",OfficeActivity.BLUE,() -> toggle(UNDERLINE));
        a.tool(quick,"a̶b̶","Зачерк.",OfficeActivity.BLUE,() -> toggle(STRIKE));
        a.tool(quick,"x²","Индекс",OfficeActivity.BLUE,() -> a.menu("Индекс",
            new String[]{"Верхний","Нижний","Обычный"},() -> script(SUPER),() -> script(SUB),() -> script(0)));
        command(p,"Aa","Гарнитура",() -> choices("Шрифт",FONT_NAMES,i -> style(s->s.withFont(FONT_VALUES[i]))));
        command(p,"↕","Размер шрифта",() -> choices("Размер, пт",new String[]{"8","10","11","12","14","16","18","20","22","24","28","32","36","48","72"},
            i -> { int[] values={8,10,11,12,14,16,18,20,22,24,28,32,36,48,72}; style(s->s.withSize(values[i])); }));
        command(p,"A","Цвет текста",() -> choices("Цвет текста",COLOR_NAMES,i -> style(s->s.withColor(COLORS[i]))));
        command(p,"▰","Выделение маркером",() -> choices("Цвет выделения",MARKER_NAMES,i -> style(s->s.withHighlight(MARKERS[i]))));
        command(p,"▤","Копировать или применить формат",() -> a.menu("Формат по образцу",new String[]{"Копировать формат","Применить формат","Сбросить формат"},
            () -> { copied=styleAt(text.getText(),start()); a.status("Формат скопирован"); },
            () -> { if(copied==null) a.status("Сначала скопируй формат"); else style(s->copied.withLink(s.link)); },
            () -> style(s->Style.DEFAULT)));
        heading(p,"АБЗАЦ");
        LinearLayout align=a.toolRow(p);
        a.tool(align,"align-left","Влево",OfficeActivity.BLUE,() -> paragraphs(s->s.align("left")));
        a.tool(align,"align-center","Центр",OfficeActivity.BLUE,() -> paragraphs(s->s.align("center")));
        a.tool(align,"align-right","Вправо",OfficeActivity.BLUE,() -> paragraphs(s->s.align("right")));
        a.tool(align,"align-justify","Ширина",OfficeActivity.BLUE,() -> paragraphs(s->s.align("both")));
        command(p,"H","Обычный текст и заголовки",() -> choices("Стиль абзаца",new String[]{"Обычный","Заголовок 1","Заголовок 2","Заголовок 3"},this::setHeading));
        command(p,"↕","Межстрочный интервал",() -> choices("Интервал",new String[]{"1,0","1,15","1,5","2,0"},i -> {
            int[] values={240,276,360,480}; paragraphs(s->s.spacing(values[i]));
        }));
        command(p,"⇥","Отступ абзаца",() -> choices("Отступ",new String[]{"Без отступа","Малый","Средний","Большой"},i -> paragraphs(s->s.indent(i*360))));
        command(p,"☷","Маркеры и нумерация",() -> choices("Список",new String[]{"Без списка","Маркированный","Нумерованный"},i -> paragraphs(s->s.list(i))));
        command(p,"▥","Колонки документа",() -> choices("Колонки при экспорте",new String[]{"Одна","Две","Три","Узкая слева","Узкая справа"},i -> {
            if(!editable()) return;
            remember(); layout.columns=i<3?i+1:2; layout.columnMode=i<3?0:i-2; a.markDirty();
        }));
        heading(p,"РЕДАКТИРОВАНИЕ");
        LinearLayout edits=a.toolRow(p);
        a.tool(edits,"↶","Отменить",OfficeActivity.BLUE,() -> restore(undo,redo));
        a.tool(edits,"↷","Повторить",OfficeActivity.BLUE,() -> restore(redo,undo));
        a.tool(edits,"▧","Выделить",OfficeActivity.BLUE,() -> select(0,text.length()));
    }
    private void insertPanel(LinearLayout p) {
        heading(p,"ОБЪЕКТЫ");
        LinearLayout quick=a.toolRow(p);
        a.tool(quick,"▧","Рисунок",OfficeActivity.BLUE,a::chooseWordImage);
        a.tool(quick,"⊞","Таблица",OfficeActivity.BLUE,() -> editTable(null,-1));
        a.tool(quick,"▱","Страница",OfficeActivity.BLUE,this::blankPage);
        a.tool(quick,"⊕","Заметка",OfficeActivity.BLUE,() -> note(Kind.COMMENT));
        command(p,"◇","Фигура",() -> choices("Фигура",new String[]{"Прямоугольник","Овал","Линия"},this::insertShape));
        command(p,"▣","Надпись",() -> prompt("Вставить надпись","Текст", "",false,value -> {
            if(value.trim().isEmpty()) return;
            int at=start(); insertText(value);
            select(at,at+value.length()); style(s->s.withFlags(s.flags|BOLD).withSize(18));
        }));
        command(p,"⊞","Изменить таблицу",this::tables);
        command(p,"▧","Вставить текст из файла",a::chooseWordText);
        command(p,"▤","Вставить из буфера",() -> {
            if(!editable()) return;
            android.content.ClipboardManager clip=(android.content.ClipboardManager)a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            android.content.ClipData data=clip==null?null:clip.getPrimaryClip();
            CharSequence value=data==null || data.getItemCount()==0?null:data.getItemAt(0).getText();
            if(value==null) a.status("В буфере нет текста"); else insertText(value.toString());
        });
        heading(p,"СТРАНИЦА И ССЫЛКИ");
        command(p,"↵","Разрыв строки",() -> insertText("\u2028"));
        command(p,"▱","Разрыв страницы",() -> insertObject(ObjectPart.text(Kind.BREAK,""),false));
        command(p,"▱","Ориентация листа",() -> choices("Ориентация при экспорте",new String[]{"Книжная","Альбомная"},i -> {
            if(!editable()) return;
            remember(); layout.landscape=i==1; a.markDirty();
        }));
        command(p,"№",layout.pageNumbers?"Убрать номера страниц":"Включить номера страниц",() -> {
            if(!editable()) return;
            remember(); layout.pageNumbers=!layout.pageNumbers; a.markDirty(); refreshRibbon();
        });
        command(p,"▤","Верхний и нижний колонтитулы",() -> a.menu("Колонтитулы",new String[]{"Верхний","Нижний"},
            () -> prompt("Верхний колонтитул","Текст",layout.header,false,s -> { if(editable()) { remember(); layout.header=s; a.markDirty(); } }),
            () -> prompt("Нижний колонтитул","Текст",layout.footer,false,s -> { if(editable()) { remember(); layout.footer=s; a.markDirty(); } })));
        command(p,"ⁱ","Сноска",() -> note(Kind.FOOTNOTE));
        command(p,"ᵉ","Концевая сноска",() -> note(Kind.ENDNOTE));
        command(p,"◷","Дата и время",() -> choices("Дата и время",new String[]{"Дата","Дата и время"},i -> {
            java.text.DateFormat f=i==0?java.text.DateFormat.getDateInstance():java.text.DateFormat.getDateTimeInstance();
            insertText(f.format(new Date()));
        }));
        command(p,"∞","Гиперссылка",this::hyperlink);
        command(p,"⚑","Вставить закладку",() -> note(Kind.BOOKMARK));
        command(p,"A","Буквица",() -> {
            Editable e=text.getText();
            int at=paraStart(e,start());
            if(at>=e.length() || Character.isWhitespace(e.charAt(at)) || e.charAt(at)==OBJECT) { a.status("В начале абзаца нет буквы"); return; }
            int stop=at+Character.charCount(Character.codePointAt(e,at));
            select(at,stop); style(s->s.withSize(36).withFlags(s.flags|BOLD));
        });
    }
    private void viewPanel(LinearLayout p) {
        heading(p,"ЭКРАН");
        LinearLayout quick=a.toolRow(p);
        a.tool(quick,"⌕","Найти",OfficeActivity.BLUE,() -> find(false));
        a.tool(quick,"⇄","Заменить",OfficeActivity.BLUE,() -> find(true));
        a.tool(quick,"◐","Фон",OfficeActivity.BLUE,() -> choices("Фон только на экране",new String[]{"Тёмный Linux","Светлый лист","Тёплый лист","AMOLED"},i -> { surface=i; applyView(); }));
        a.tool(quick,"↔","Масштаб",OfficeActivity.BLUE,() -> choices("Масштаб текста",new String[]{"75%","90%","100%","125%","150%"},i -> {
            int[] values={75,90,100,125,150}; zoom=values[i]; applyView();
        }));
        command(p,"⌑",reading?"Вернуться к редактированию":"Режим чтения",() -> {
            reading=!reading;
            if(reading) { a.hideKeyboard(); text.setShowSoftInputOnFocus(false); text.setKeyListener(null); text.setTextIsSelectable(true); }
            else {
                text.setTextIsSelectable(false);
                text.setShowSoftInputOnFocus(true);
                text.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                text.setGravity(Gravity.TOP|Gravity.START);
            }
            refreshRibbon();
        });
        command(p,"↕",volume?"Отключить прокрутку громкостью":"Прокрутка кнопками громкости",() -> { volume=!volume; refreshRibbon(); });
        heading(p,"НАВИГАЦИЯ");
        command(p,"↕","Позиция в документе",this::position);
        command(p,"⚑","Закладки",() -> navigate(Kind.BOOKMARK,"Закладки"));
        command(p,"☰","Оглавление",this::outline);
    }
    private void reviewPanel(LinearLayout p) {
        heading(p,"ПРОВЕРКА");
        LinearLayout quick=a.toolRow(p);
        a.tool(quick,"123","Статистика",OfficeActivity.BLUE,this::wordCount);
        a.tool(quick,"◖","Читать",OfficeActivity.BLUE,this::readAloud);
        a.tool(quick,"■","Стоп",OfficeActivity.BLUE,() -> { queuedSpeech=null; if(speech!=null) speech.stop(); });
        command(p,"⊕","Создать примечание",() -> note(Kind.COMMENT));
        command(p,"☷","Комментарии",() -> navigate(Kind.COMMENT,"Комментарии"));
        command(p,"ⁱ","Сноски",() -> navigate(Kind.FOOTNOTE,"Сноски"));
        command(p,"ᵉ","Концевые сноски",() -> navigate(Kind.ENDNOTE,"Концевые сноски"));
        command(p,"±",layout.tracking?"Отключить запись исправлений":"Включить запись исправлений",() -> {
            if(!editable()) return;
            remember(); layout.tracking=!layout.tracking; a.markDirty(); refreshRibbon();
        });
        command(p,"◉",showChanges?"Скрыть исправления":"Показать исправления",() -> {
            showChanges=!showChanges;
            text.setTextSize(16f*zoom/100+0.001f);
            text.setTextSize(16f*zoom/100);
            text.invalidate();
            refreshRibbon();
        });
        command(p,"✓","Принять или отклонить исправления",this::resolveChanges);
        command(p,"@","Имя автора примечаний",() -> prompt("Имя автора","Имя",author,true,s -> {
            if(!s.trim().isEmpty()) { author=s.trim(); a.getPreferences(0).edit().putString("word-author",author).apply(); }
        }));
    }
    private void drawPanel(LinearLayout p) {
        heading(p,"РИСОВАНИЕ");
        command(p,"✎","Открыть полотно",() -> draw(false));
        command(p,"✓","Нарисовать подпись",() -> draw(true));
    }

    private void choices(String title,String[] items,java.util.function.IntConsumer action) {
        Runnable[] choices=new Runnable[items.length];
        for(int i=0;i<items.length;i++) { final int at=i; choices[i]=()->action.accept(at); }
        a.menu(title,items,choices);
    }
    private void prompt(String title,String hint,String initial,boolean single,java.util.function.Consumer<String> action) {
        EditText input=a.field(hint,single);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(single?2000:10000)});
        input.setText(initial);
        if(!single) { input.setMinLines(3); input.setMaxLines(7); }
        new OfficeDialogs(a).setTitle(title).setView(input).setNegativeButton("Отмена",null)
            .setPositiveButton("Применить",(d,w)->action.accept(input.getText().toString())).show();
    }
    private boolean editable() {
        if(reading) { a.status("Сначала выйди из режима чтения"); return false; }
        return !a.isBusy();
    }
    private static final class State {
        final SpannableString content;
        final WordDocument layout;
        final int start,end;
        State(SpannableString content,WordDocument layout,int start,int end) {
            this.content=content; this.layout=layout; this.start=start; this.end=end;
        }
    }
    private State capture() { return new State(new SpannableString(text.getText()),layout.layoutCopy(),start(),end()); }
    private void remember() { push(undo,capture()); redo.clear(); }
    private void push(Deque<State> stack,State value) {
        stack.addLast(value);
        long count=0;
        for(State item:stack) count+=item.content.length();
        while(stack.size()>30 || count>2_000_000 && stack.size()>1) count-=stack.removeFirst().content.length();
    }
    private void restore(Deque<State> from,Deque<State> to) {
        if(!editable()) return;
        if(from.isEmpty()) { a.status("Нет изменений"); return; }
        push(to,capture());
        State state=from.removeLast();
        layout.columns=state.layout.columns; layout.columnMode=state.layout.columnMode; layout.landscape=state.layout.landscape;
        layout.pageNumbers=state.layout.pageNumbers; layout.header=state.layout.header; layout.footer=state.layout.footer;
        layout.tracking=state.layout.tracking;
        suppress=true;
        text.setText(state.content);
        select(state.start,state.end);
        suppress=false;
        pending=null;
        a.markDirty();
        refreshRibbon();
    }

    private final class CharacterStyle extends MetricAffectingSpan {
        final Style value;
        CharacterStyle(Style value) { this.value=value; }
        @Override public void updateMeasureState(TextPaint p) { metrics(p); }
        @Override public void updateDrawState(TextPaint p) {
            metrics(p);
            p.setUnderlineText((value.flags&UNDERLINE)!=0 || !value.link.isEmpty());
            p.setStrikeThruText((value.flags&STRIKE)!=0);
            String fill=highlightRgb(value.highlight);
            if(!fill.isEmpty()) p.bgColor=Color.parseColor("#"+fill);
            if(!value.color.isEmpty()) {
                int color=Color.parseColor("#"+value.color);
                if(!light() && luminance(color)<0.31f) color=mix(color,Color.WHITE,0.51f);
                if(light() && luminance(color)>0.80f) color=mix(color,Color.BLACK,0.44f);
                p.setColor(color);
            } else if(!value.link.isEmpty()) p.setColor(light()?0xff1459ad:OfficeActivity.BLUE);
            else if(!fill.isEmpty()) p.setColor(luminance(p.bgColor)>0.48f?0xff102117:Color.WHITE);
        }
        private void metrics(TextPaint p) {
            String font=value.font.toLowerCase(Locale.ROOT);
            String family=font.contains("times") || font.contains("georgia") || font.equals("serif")?"serif":
                font.contains("courier") || font.contains("mono")?"monospace":"sans-serif";
            int mask=((value.flags&BOLD)!=0?Typeface.BOLD:0)|((value.flags&ITALIC)!=0?Typeface.ITALIC:0);
            p.setTypeface(Typeface.create(family,mask));
            p.setTextSize(p.getTextSize()*value.size/12f);
            if((value.flags&(SUPER|SUB))!=0) {
                p.baselineShift+=(value.flags&SUPER)!=0?(int)(p.ascent()*0.4f):(int)(-p.ascent()*0.25f);
                p.setTextSize(p.getTextSize()*0.72f);
            }
        }
    }
    private static float luminance(int color) { return (0.2126f*Color.red(color)+0.7152f*Color.green(color)+0.0722f*Color.blue(color))/255; }
    private static int mix(int a,int b,float v) { return Color.rgb((int)(Color.red(a)*(1-v)+Color.red(b)*v),(int)(Color.green(a)*(1-v)+Color.green(b)*v),(int)(Color.blue(a)*(1-v)+Color.blue(b)*v)); }
    private Style styleAt(Spanned e,int point) {
        if(e.length()==0) return Style.DEFAULT;
        int at=point>=e.length()?e.length()-1:point;
        if(at<0) return Style.DEFAULT;
        for(CharacterStyle s:e.getSpans(at,at+1,CharacterStyle.class))
            if(e.getSpanStart(s)<=at && e.getSpanEnd(s)>at) return s.value;
        return Style.DEFAULT;
    }
    private void style(UnaryOperator<Style> change) {
        if(!editable()) return;
        Editable e=text.getText();
        int from=start(), to=end();
        if(from==to) {
            Style base=pending!=null && pendingAt==to?pending:styleAt(e,from);
            pending=change.apply(base); pendingAt=to;
            a.status("Формат будет применён к новому тексту");
            return;
        }
        remember();
        applyRange(e,from,to,change);
        pending=null;
        a.markDirty();
    }
    private void toggle(int bit) {
        Style current=pending!=null && pendingAt==end() && start()==end()?pending:styleAt(text.getText(),start());
        boolean on=(current.flags&bit)==0;
        style(s->s.withFlags(on?s.flags|bit:s.flags&~bit));
    }
    private void script(int flag) { style(s->s.withFlags((s.flags&~(SUPER|SUB))|flag)); }
    private void applyRange(Editable e,int start,int end,UnaryOperator<Style> change) {
        List<Style> styles=new ArrayList<>();
        List<Integer> positions=new ArrayList<>();
        positions.add(start);
        for(int at=start;at<end;) {
            int next=e.nextSpanTransition(at,end,CharacterStyle.class);
            styles.add(change.apply(styleAt(e,at))); positions.add(next); at=next;
        }
        for(CharacterStyle span:e.getSpans(start,end,CharacterStyle.class)) {
            int left=e.getSpanStart(span),right=e.getSpanEnd(span);
            if(left>=end || right<=start) continue;
            e.removeSpan(span);
            if(left<start) addCharacter(e,left,start,span.value);
            if(right>end) addCharacter(e,end,right,span.value);
        }
        for(int i=0;i<styles.size();i++) addCharacter(e,positions.get(i),positions.get(i+1),styles.get(i));
    }
    private void addCharacter(Spannable e,int start,int end,Style s) {
        if(end>start && !s.same(Style.DEFAULT)) e.setSpan(new CharacterStyle(s),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private final class ParagraphFormat implements AlignmentSpan,LeadingMarginSpan,LineHeightSpan {
        final ParagraphStyle value;
        ParagraphFormat(ParagraphStyle value) { this.value=value; }
        public Layout.Alignment getAlignment() {
            return value.align.equals("center")?Layout.Alignment.ALIGN_CENTER:
                value.align.equals("right")?Layout.Alignment.ALIGN_OPPOSITE:Layout.Alignment.ALIGN_NORMAL;
        }
        public int getLeadingMargin(boolean first) { return a.dp(value.indent/15f+(value.list==0?0:25)); }
        public void drawLeadingMargin(Canvas c,Paint p,int x,int dir,int top,int baseline,int bottom,
                CharSequence content,int start,int end,boolean first,Layout layout) {
            if(!first || value.list==0) return;
            String mark=value.list==1?"•":number(content,start)+".";
            c.drawText(mark,x+dir*a.dp(value.indent/15f+3),baseline,p);
        }
        public void chooseHeight(CharSequence text,int start,int end,int spanStartV,int v,Paint.FontMetricsInt fm) {
            int gap=Math.round((fm.descent-fm.ascent)*(value.spacing/240f-1));
            fm.descent+=gap; fm.bottom+=gap;
        }
    }
    private int number(CharSequence source,int at) {
        Spanned sp=(Spanned)source;
        int count=1, current=paraStart(source,at);
        while(current>0 && count<999) {
            current=paraStart(source,current-1);
            if(paragraphAt(sp,current).list!=2) break;
            count++;
        }
        return count;
    }
    private static int paraStart(CharSequence source,int at) {
        while(at>0 && source.charAt(at-1)!='\n') at--;
        return at;
    }
    private static int paraEnd(CharSequence source,int at) {
        while(at<source.length() && source.charAt(at++)!='\n') { }
        return at;
    }
    private ParagraphStyle paragraphAt(Spanned e,int point) {
        for(ParagraphFormat s:e.getSpans(point,Math.min(point+1,e.length()),ParagraphFormat.class)) {
            int start=e.getSpanStart(s),end=e.getSpanEnd(s);
            if(start<=point && (end>point || end==point && point==e.length())) return s.value;
        }
        return ParagraphStyle.DEFAULT;
    }
    private void setParagraph(Spannable e,int start,int end,ParagraphStyle style) {
        if(!style.plain()) e.setSpan(new ParagraphFormat(style),start,end,
            end==e.length()?Spanned.SPAN_INCLUSIVE_INCLUSIVE:Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
    }
    private void paragraphs(UnaryOperator<ParagraphStyle> change) {
        if(!editable()) return;
        remember();
        paragraphRange(change);
        a.markDirty();
    }
    private void paragraphRange(UnaryOperator<ParagraphStyle> change) {
        Editable e=text.getText();
        int left=paraStart(e,start()),last=paraStart(e,Math.max(start(),end()-1));
        int right=paraEnd(e,last);
        List<ParagraphStyle> values=new ArrayList<>();
        List<Integer> starts=new ArrayList<>();
        for(int at=left;;) {
            starts.add(at); values.add(change.apply(paragraphAt(e,at)));
            if(at>=last) break;
            at=paraEnd(e,at);
        }
        for(ParagraphFormat span:e.getSpans(left,right,ParagraphFormat.class)) {
            int begin=e.getSpanStart(span),end=e.getSpanEnd(span);
            if(begin>=right && begin!=left || end<=left && end!=begin) continue;
            e.removeSpan(span);
            if(begin<left) setParagraph(e,begin,left,span.value);
            if(end>right) setParagraph(e,right,end,span.value);
        }
        for(int i=0;i<values.size();i++) setParagraph(e,starts.get(i),i+1<starts.size()?starts.get(i+1):right,values.get(i));
        if(android.os.Build.VERSION.SDK_INT>=26)
            text.setJustificationMode(paragraphAt(e,left).align.equals("both")?1:0);
        text.requestLayout(); text.invalidate();
    }
    private void setHeading(int index) {
        if(!editable()) return;
        remember();
        paragraphRange(s->s.heading(index));
        Editable e=text.getText();
        int from=paraStart(e,start()),to=paraEnd(e,Math.max(start(),end()-1));
        int[] sizes={12,22,18,15};
        UnaryOperator<Style> h=s->s.withSize(sizes[index]).withFlags(index==0?s.flags&~BOLD:s.flags|BOLD);
        if(from<to) applyRange(e,from,to,h);
        else { pending=h.apply(Style.DEFAULT); pendingAt=start(); }
        a.markDirty();
    }

    private final class RevisionSpan extends android.text.style.CharacterStyle implements android.text.style.UpdateAppearance {
        final String author;
        RevisionSpan(String author) { this.author=author; }
        @Override public void updateDrawState(TextPaint p) {
            if(showChanges) { p.setUnderlineText(true); p.setColor(light()?0xff1b6e49:OfficeActivity.GREEN); }
        }
    }
    private void addRevision(Spannable text,int left,int right,String author) {
        text.setSpan(new RevisionSpan(author),left,right,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    private RevisionSpan revisionAt(Spanned source,int index) {
        for(RevisionSpan span:source.getSpans(index,index+1,RevisionSpan.class))
            if(source.getSpanStart(span)<=index && source.getSpanEnd(span)>index) return span;
        return null;
    }
    private String removedForTracking(Spanned source,int left,int right) {
        String deleted=source.subSequence(left,right).toString();
        if(deleted.indexOf('\n')>=0 || deleted.indexOf(OBJECT)>=0 || deleted.indexOf('\u2028')>=0 || deleted.length()>20_000) return "";
        StringBuilder out=new StringBuilder();
        for(int at=left;at<right;) {
            int next=source.nextSpanTransition(at,right,RevisionSpan.class);
            RevisionSpan span=revisionAt(source,at);
            if(span==null || !author.equals(span.author)) out.append(source,at,next);
            at=next;
        }
        return out.toString();
    }
    private void trackEdit(Editable source,int at,int count) {
        int end=at+count;
        if(count>0 && source.subSequence(at,end).toString().indexOf(OBJECT)<0) {
            for(RevisionSpan span:source.getSpans(at,end,RevisionSpan.class)) {
                int left=source.getSpanStart(span),right=source.getSpanEnd(span);
                if(left>=end || right<=at) continue;
                source.removeSpan(span);
                if(left<at) addRevision(source,left,at,span.author);
                if(right>end) addRevision(source,end,right,span.author);
            }
            for(int left=at;left<end;) {
                int stop=left;
                while(stop<end && source.charAt(stop)!='\n') stop++;
                if(stop>left) addRevision(source,left,stop,author);
                left=stop+1;
            }
        }
        if(!removedText.isEmpty() && source.length()<MAX_TEXT && source.getSpans(0,source.length(),Embedded.class).length<500) {
            suppress=true;
            source.insert(at,Character.toString(OBJECT));
            source.setSpan(new Embedded(ObjectPart.note(Kind.DELETION,removedText,author)),at,at+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if(text.getSelectionStart()>=0 && end+1<=source.length()) text.setSelection(end+1);
            suppress=false;
        }
    }
    private void resolveChanges() {
        if(!editable()) return;
        Editable e=text.getText();
        int insertions=e.getSpans(0,e.length(),RevisionSpan.class).length, deletions=objects(e,Kind.DELETION).size();
        if(insertions+deletions==0) { a.status("В документе нет исправлений"); return; }
        a.menu("Исправления · вставки "+insertions+", удаления "+deletions,new String[]{"Принять все","Отклонить все"},
            () -> resolve(true),() -> resolve(false));
    }
    private void resolve(boolean accept) {
        if(!editable()) return;
        Editable e=text.getText();
        RevisionSpan[] insertions=e.getSpans(0,e.length(),RevisionSpan.class);
        List<Embedded> deletions=objects(e,Kind.DELETION);
        if(!accept) {
            long length=e.length();
            for(RevisionSpan span:insertions) length-=e.getSpanEnd(span)-e.getSpanStart(span);
            for(Embedded span:deletions) length+=span.object.value.length()-1L;
            if(length>MAX_TEXT) { a.status("Восстановленный текст превышает лимит документа"); return; }
        }
        remember();
        suppress=true;
        Arrays.sort(insertions,Comparator.comparingInt(e::getSpanStart).reversed());
        for(RevisionSpan span:insertions) {
            int start=e.getSpanStart(span),end=e.getSpanEnd(span);
            e.removeSpan(span);
            if(!accept && start>=0 && end>start) e.delete(start,end);
        }
        for(int i=deletions.size()-1;i>=0;i--) {
            Embedded span=deletions.get(i);
            int at=e.getSpanStart(span);
            if(at<0) continue;
            e.removeSpan(span);
            e.replace(at,at+1,accept?"":span.object.value);
        }
        suppress=false;
        pending=null;
        a.markDirty();
    }

    private final class Embedded extends ReplacementSpan {
        final ObjectPart object;
        Embedded(ObjectPart object) { this.object=object; }
        private boolean image() { return object.kind==Kind.IMAGE; }
        private boolean hidden() { return object.kind==Kind.DELETION && !showChanges; }
        private Bitmap thumbnail() {
            Bitmap result=thumbnails.get(object);
            if(result==null) {
                result=decode(object.bytes,700);
                if(result!=null) thumbnails.put(object,result);
            }
            return result;
        }
        String caption() {
            switch(object.kind) {
                case TABLE: return "⊞  Таблица "+object.rows.size()+" × "+object.rows.get(0).size();
                case BREAK: return "⋯  Разрыв страницы";
                case COMMENT: return "▤  Примечание";
                case BOOKMARK: return "⚑  "+object.value;
                case FOOTNOTE: return "ⁱ  Сноска";
                case ENDNOTE: return "ᵉ  Концевая сноска";
                case DELETION: return "− "+object.value;
                default: return "▧  "+object.value;
            }
        }
        private int maxWidth() {
            int width=text.getWidth();
            if(width<=0) width=a.dp(a.getResources().getConfiguration().screenWidthDp);
            return Math.max(a.dp(95),width-text.getPaddingLeft()-text.getPaddingRight()-a.dp(24));
        }
        private int width(Paint paint) {
            if(hidden()) return 0;
            if(image()) return Math.min(maxWidth(),a.dp(Math.min(400,object.width)));
            if(object.kind==Kind.TABLE) return maxWidth();
            return Math.min(maxWidth(),(int)paint.measureText(caption())+a.dp(13));
        }
        private int height(Paint p) {
            if(image()) return Math.min(a.dp(360),Math.round(width(p)*object.height/(float)Math.max(1,object.width)));
            return object.kind==Kind.TABLE?a.dp(22)*Math.min(4,object.rows.size()):0;
        }
        @Override public int getSize(Paint p,CharSequence content,int from,int to,Paint.FontMetricsInt fm) {
            if(fm!=null && height(p)>0) {
                fm.ascent=Math.min(fm.ascent,-height(p)-a.dp(3));
                fm.top=Math.min(fm.top,fm.ascent);
            }
            return width(p);
        }
        @Override public void draw(Canvas c,CharSequence content,int from,int to,float x,int top,int y,int bottom,Paint paint) {
            if(hidden()) return;
            if(image()) {
                Bitmap bitmap=thumbnail();
                if(bitmap!=null) {
                    int h=height(paint);
                    c.drawBitmap(bitmap,null,new RectF(x,y-h,x+width(paint),y),new Paint(Paint.FILTER_BITMAP_FLAG));
                    return;
                }
            }
            if(object.kind==Kind.TABLE) { drawTable(c,x,y,paint); return; }
            Paint p=new Paint(paint);
            p.setColor(light()?0xffdae8f8:0xff243650);
            c.drawRoundRect(x,y-paint.getTextSize(),x+width(paint)-a.dp(2),y+a.dp(4),a.dp(4),a.dp(4),p);
            p.setColor(light()?0xff23568f:OfficeActivity.BLUE);
            c.save();
            c.clipRect(x,y-paint.getTextSize(),x+width(paint)-a.dp(4),y+a.dp(5));
            c.drawText(caption(),x+a.dp(5),y,p);
            c.restore();
        }
        private void drawTable(Canvas c,float x,int y,Paint source) {
            int columns=1;
            for(List<String> row:object.rows) columns=Math.max(columns,Math.min(5,row.size()));
            int rows=Math.min(4,object.rows.size()), h=a.dp(22), top=y-h*rows;
            float width=width(source)/(float)columns;
            Paint p=new Paint(source);
            p.setTextSize(a.dp(11));
            for(int row=0;row<rows;row++) for(int col=0;col<columns;col++) {
                float left=x+width*col;
                int edge=top+h*row;
                p.setColor(row==0?(light()?0xffdeeafb:0xff263a56):(light()?0xffeff4fb:0xff182333));
                c.drawRect(left,edge,left+width,edge+h,p);
                p.setColor(OfficeActivity.EDGE);
                c.drawLine(left,edge+h,left+width,edge+h,p);
                c.drawLine(left+width,edge,left+width,edge+h,p);
                List<String> cells=object.rows.get(row);
                if(col<cells.size()) {
                    p.setColor(light()?0xff243d64:OfficeActivity.TEXT);
                    c.save(); c.clipRect(left+a.dp(3),edge,left+width-a.dp(3),edge+h);
                    c.drawText(cells.get(col),left+a.dp(4),edge+a.dp(15),p); c.restore();
                }
            }
        }
    }
    private static Bitmap decode(byte[] bytes,int max) {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        if(options.outWidth<=0 || options.outHeight<=0) return null;
        options.inJustDecodeBounds=false;
        options.inSampleSize=1;
        while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>max*2) options.inSampleSize*=2;
        return BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
    }
    static ObjectPart readImage(InputStream input) throws IOException {
        byte[] bytes=Formats.read(input,12*1024*1024);
        Bitmap bitmap=decode(bytes,1250);
        if(bitmap==null) throw new IOException("Не удалось прочитать изображение");
        try {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(!bitmap.compress(Bitmap.CompressFormat.JPEG,86,out)) throw new IOException("Не удалось подготовить изображение");
            return ObjectPart.image(out.toByteArray(),bitmap.getWidth(),bitmap.getHeight(),"Рисунок");
        } finally { bitmap.recycle(); }
    }
    void insertImage(ObjectPart image) { insertObject(image,true); }
    void insertText(String value) {
        if(!editable()) return;
        if(value.length()>MAX_TEXT-text.length()+end()-start()) { a.status("Документ превышает 1 000 000 символов"); return; }
        Editable e=text.getText();
        int left=start();
        e.replace(left,end(),value);
        select(left+value.length(),left+value.length());
    }
    private void insertObject(ObjectPart object,boolean ownLine) {
        if(!editable()) return;
        Editable e=text.getText();
        if(e.getSpans(0,e.length(),Embedded.class).length>=500) { a.status("Лимит: 500 встроенных объектов"); return; }
        int left=start(),right=end();
        String before=ownLine && left>0 && e.charAt(left-1)!='\n'?"\n":"";
        String after=ownLine && (right>=e.length() || e.charAt(right)!='\n')?"\n":"";
        String chars=before+OBJECT+after;
        if(chars.length()>MAX_TEXT-e.length()+right-left) { a.status("Документ заполнен"); return; }
        remember();
        suppress=true;
        e.replace(left,right,chars);
        int at=left+before.length();
        e.setSpan(new Embedded(object),at,at+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        suppress=false;
        select(left+chars.length(),left+chars.length());
        pending=null;
        a.markDirty();
    }
    private void blankPage() {
        if(!editable()) return;
        int at=end(), total=text.length();
        int count=at>0 && at<total?2:1;
        Editable e=text.getText();
        if(e.getSpans(0,e.length(),Embedded.class).length+count>500 || total+count>MAX_TEXT) {
            a.status("Документ заполнен"); return;
        }
        remember();
        suppress=true;
        for(int n=0;n<count;n++) {
            e.insert(at+n,Character.toString(OBJECT));
            e.setSpan(new Embedded(ObjectPart.text(Kind.BREAK,"")),at+n,at+n+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        suppress=false;
        select(at+1,at+1);
        a.markDirty();
    }
    private void editTable(ObjectPart object,int at) {
        if(!editable()) return;
        String initial="Колонка 1 | Колонка 2\n | ";
        if(object!=null) {
            List<String> rows=new ArrayList<>();
            for(List<String> row:object.rows) rows.add(String.join("\t",row));
            initial=String.join("\n",rows);
        }
        prompt("Таблица","Одна строка таблицы на строку. Столбцы через | или табуляцию.",initial,false,value -> {
            String[] lines=value.split("\n",-1);
            if(lines.length>30) { a.status("Лимит: 30 строк"); return; }
            boolean tsv=value.indexOf('\t')>=0;
            List<List<String>> rows=new ArrayList<>();
            for(String line:lines) {
                String[] cells=line.split(tsv?"\t":"\\|",-1);
                if(cells.length>12) { a.status("Лимит: 12 столбцов"); return; }
                List<String> row=new ArrayList<>();
                for(String cell:cells) row.add(cell.trim());
                rows.add(row);
            }
            if(at>=0) select(at,at+1);
            insertObject(ObjectPart.table(rows),at<0);
        });
    }
    private void tables() {
        Editable e=text.getText();
        List<Embedded> parts=objects(e,Kind.TABLE);
        if(parts.isEmpty()) { a.status("В документе нет таблиц"); return; }
        String[] items=new String[parts.size()];
        for(int i=0;i<parts.size();i++) items[i]=(i+1)+". "+parts.get(i).caption();
        choices("Таблицы",items,i -> {
            Embedded span=parts.get(i);
            editTable(span.object,e.getSpanStart(span));
        });
    }
    private void note(Kind kind) {
        if(!editable()) return;
        String title=kind==Kind.BOOKMARK?"Закладка":kind==Kind.FOOTNOTE?"Сноска":kind==Kind.ENDNOTE?"Концевая сноска":"Примечание";
        prompt(title,kind==Kind.BOOKMARK?"Имя закладки":"Текст","",kind==Kind.BOOKMARK,value -> {
            if(value.trim().isEmpty()) return;
            int at=end();
            select(at,at);
            insertObject(kind==Kind.COMMENT?ObjectPart.comment(value,author):ObjectPart.text(kind,value),false);
        });
    }
    private void hyperlink() {
        if(!editable()) return;
        String selected=text.getText().subSequence(start(),end()).toString();
        LinearLayout view=a.column();
        view.setPadding(a.dp(14),0,a.dp(14),0);
        EditText caption=a.field("Текст ссылки",true), url=a.field("https://…",true);
        caption.setText(selected);
        url.setText(styleAt(text.getText(),start()).link);
        view.addView(caption); view.addView(url);
        new OfficeDialogs(a).setTitle("Гиперссылка").setView(view).setNegativeButton("Отмена",null)
            .setPositiveButton("Вставить",(d,w) -> {
                String link=url.getText().toString().trim(), name=caption.getText().toString();
                if(!linkAllowed(link)) { a.status("Введи адрес http:// или https://"); return; }
                if(name.isEmpty()) name=link;
                if(name.length()>MAX_TEXT-text.length()+end()-start()) { a.status("Документ заполнен"); return; }
                int at=start(); insertText(name); select(at,at+name.length()); style(s->s.withLink(link));
            }).show();
    }
    private void find(boolean replace) {
        if(replace && !editable()) return;
        LinearLayout box=a.column();
        box.setPadding(a.dp(14),0,a.dp(14),0);
        EditText query=a.field("Найти",true), value=a.field("Заменить на",true);
        box.addView(query);
        if(replace) box.addView(value);
        new OfficeDialogs(a).setTitle(replace?"Найти и заменить":"Найти").setView(box).setNegativeButton("Закрыть",null)
            .setPositiveButton(replace?"Заменить одно":"Найти дальше",(d,w) -> {
                String q=query.getText().toString();
                if(q.isEmpty()) return;
                String source=text.getText().toString();
                int at=source.indexOf(q,end());
                if(at<0) at=source.indexOf(q);
                if(at<0) { a.status("Совпадений нет"); return; }
                select(at,at+q.length());
                if(replace) insertText(value.getText().toString());
            }).show();
    }
    private List<Embedded> objects(Spanned e,Kind kind) {
        List<Embedded> result=new ArrayList<>();
        for(Embedded obj:e.getSpans(0,e.length(),Embedded.class)) if(obj.object.kind==kind) result.add(obj);
        result.sort(Comparator.comparingInt(e::getSpanStart));
        return result;
    }
    private void navigate(Kind kind,String title) {
        Editable e=text.getText();
        List<Embedded> found=objects(e,kind);
        if(found.isEmpty()) { a.status("Здесь пока пусто"); return; }
        String[] labels=new String[found.size()];
        for(int i=0;i<found.size();i++) {
            ObjectPart obj=found.get(i).object;
            String s=obj.value.replace('\n',' ');
            labels[i]=(obj.author.isEmpty()?"":obj.author+" · ")+(s.length()>75?s.substring(0,75)+"…":s);
        }
        choices(title,labels,i -> {
            Embedded item=found.get(i);
            int at=e.getSpanStart(item);
            select(at,at+1);
            if(kind!=Kind.BOOKMARK) {
                AlertDialog.Builder dialog=new OfficeDialogs(a).setTitle(title).setMessage(item.object.value)
                    .setNegativeButton("Закрыть",null);
                if(!reading) dialog.setNeutralButton("Удалить",(d,w) -> insertText(""));
                dialog.show();
            }
        });
    }
    private void outline() {
        Editable e=text.getText();
        List<Integer> offsets=new ArrayList<>();
        List<String> headings=new ArrayList<>();
        for(int at=0;at<e.length();) {
            int next=paraEnd(e,at);
            int level=paragraphAt(e,at).heading;
            if(level>0) {
                offsets.add(at);
                String line=e.subSequence(at,Math.min(next,at+80)).toString().trim();
                headings.add((level==1?"":level==2?"  ":"    ")+(line.isEmpty()?"Пустой заголовок":line));
            }
            at=next;
        }
        if(offsets.isEmpty()) { a.status("Добавь заголовки через вкладку «Текст»"); return; }
        choices("Оглавление",headings.toArray(new String[0]),i -> select(offsets.get(i),offsets.get(i)));
    }
    private void position() {
        SeekBar bar=new SeekBar(a);
        bar.setMax(100);
        bar.setProgress(text.length()==0?0:end()*100/text.length());
        new OfficeDialogs(a).setTitle("Позиция в документе · %").setView(bar).setNegativeButton("Закрыть",null)
            .setPositiveButton("Перейти",(d,w) -> { int at=text.length()*bar.getProgress()/100; select(at,at); }).show();
    }
    private void wordCount() {
        String content=start()<end()?text.getText().subSequence(start(),end()).toString():text.getText().toString();
        content=content.replace(OBJECT,' ').replace('\u2028','\n');
        BreakIterator iterator=BreakIterator.getWordInstance(new Locale("ru"));
        iterator.setText(content);
        int words=0, paragraph=content.isEmpty()?0:1;
        for(int left=iterator.first(),right=iterator.next();right!=BreakIterator.DONE;left=right,right=iterator.next())
            if(Character.isLetterOrDigit(content.codePointAt(left))) words++;
        for(int i=0;i<content.length();i++) if(content.charAt(i)=='\n') paragraph++;
        new OfficeDialogs(a).setTitle(start()<end()?"Статистика выделения":"Статистика документа")
            .setMessage("Слов: "+words+"\nСимволов: "+content.codePointCount(0,content.length())+"\nСтрок: "+paragraph)
            .setPositiveButton("Закрыть",null).show();
    }
    private void readAloud() {
        String content=(start()<end()?text.getText().subSequence(start(),end()):text.getText()).toString().replace(OBJECT,' ');
        if(content.trim().isEmpty()) { a.status("В документе нет текста"); return; }
        if(voiceReady) { speak(content); return; }
        queuedSpeech=content;
        if(speech!=null) return;
        speech=new TextToSpeech(a,result -> text.post(() -> {
            if(closing || speech==null) return;
            voiceReady=result==TextToSpeech.SUCCESS;
            if(voiceReady && queuedSpeech!=null) speak(queuedSpeech);
            else if(!voiceReady) { a.status("Установи системный голос для чтения"); speech.shutdown(); speech=null; }
            queuedSpeech=null;
        }));
    }
    private void speak(String content) {
        String language=content.matches("(?s).*\\p{IsCyrillic}.*")?"ru":"en";
        Voice voice=null;
        Set<Voice> voices=speech.getVoices();
        if(voices!=null) for(Voice candidate:voices) {
            Set<String> features=candidate.getFeatures();
            if(language.equals(candidate.getLocale().getLanguage()) && !candidate.isNetworkConnectionRequired()
                && (features==null || !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))) { voice=candidate; break; }
        }
        if(voice==null || speech.setVoice(voice)!=TextToSpeech.SUCCESS) { a.status("Для чтения нужен установленный офлайн-голос"); return; }
        speech.stop();
        int max=Math.min(3500,TextToSpeech.getMaxSpeechInputLength());
        for(int from=0;from<content.length();) {
            int to=Math.min(from+max,content.length());
            if(to<content.length()) {
                int space=content.lastIndexOf(' ',to);
                if(space>from+max/2) to=space;
                else if(Character.isHighSurrogate(content.charAt(to-1))) to--;
            }
            speech.speak(content.substring(from,to),TextToSpeech.QUEUE_ADD,null,"office-word-"+from);
            from=to;
        }
    }

    private void insertShape(int kind) {
        if(!editable()) return;
        Bitmap bitmap=Bitmap.createBitmap(480,220,Bitmap.Config.ARGB_8888);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xff2c956e); p.setStrokeWidth(8); p.setStyle(Paint.Style.STROKE);
        Canvas c=new Canvas(bitmap);
        if(kind==0) c.drawRoundRect(12,12,468,208,14,14,p);
        if(kind==1) c.drawOval(12,12,468,208,p);
        if(kind==2) c.drawLine(18,192,460,30,p);
        insertBitmap(bitmap,kind==0?"Прямоугольник":kind==1?"Овал":"Линия");
    }
    private void insertBitmap(Bitmap bitmap,String label) {
        try {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes))
                insertObject(ObjectPart.image(bytes.toByteArray(),bitmap.getWidth(),bitmap.getHeight(),label),true);
        } finally { bitmap.recycle(); }
    }
    private void draw(boolean signature) {
        if(!editable()) return;
        LinearLayout form=a.column();
        form.setPadding(a.dp(13),0,a.dp(13),0);
        DrawPad pad=new DrawPad();
        form.addView(pad,new LinearLayout.LayoutParams(-1,a.dp(172)));
        LinearLayout tools=a.toolRow(form);
        a.tool(tools,"✎","Перо",OfficeActivity.BLUE,() -> { pad.marker=false; pad.erase=false; });
        a.tool(tools,"▰","Маркер",OfficeActivity.BLUE,() -> { pad.marker=true; pad.erase=false; });
        a.tool(tools,"⌫","Ластик",OfficeActivity.BLUE,() -> pad.erase=true);
        a.tool(tools,"↶","Отменить",OfficeActivity.BLUE,pad::undo);
        LinearLayout style=a.toolRow(form);
        a.tool(style,"●","Цвет",OfficeActivity.BLUE,() -> choices("Цвет пера",new String[]{"Чёрный","Синий","Красный","Зелёный","Жёлтый"},i -> {
            int[] values={0xff161b18,0xff2564bf,0xffcc303d,0xff16875e,0xffd8ae13}; pad.color=values[i];
        }));
        a.tool(style,"≡","Толщина",OfficeActivity.BLUE,() -> choices("Толщина линии",new String[]{"Тонкая","Обычная","Широкая","Очень широкая"},i -> pad.width=a.dp(2+i*2)));
        new OfficeDialogs(a).setTitle(signature?"Рукописная подпись":"Рисунок от руки").setView(form)
            .setNegativeButton("Отмена",null).setPositiveButton("Вставить",(d,w) -> {
                Bitmap image=pad.result();
                if(image==null) a.status("Полотно пустое");
                else insertBitmap(image,signature?"Рукописная подпись":"Рисунок от руки");
            }).show();
    }
    private static final class Stroke {
        final Path path=new Path();
        final int color,width;
        final boolean erase, marker;
        Stroke(int color,int width,boolean erase,boolean marker) {
            this.color=color; this.width=width; this.erase=erase; this.marker=marker;
        }
    }
    private final class DrawPad extends View {
        final List<Stroke> strokes=new ArrayList<>();
        Stroke active;
        int color=0xff161b18,width=a.dp(3);
        boolean erase,marker;
        DrawPad() { super(a); setContentDescription("Полотно для рисования"); }
        void undo() { if(!strokes.isEmpty()) { strokes.remove(strokes.size()-1); invalidate(); } }
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch(e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if(strokes.size()>=500) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    active=new Stroke(color,width,erase,marker);
                    active.path.moveTo(e.getX(),e.getY()); active.path.lineTo(e.getX()+0.2f,e.getY());
                    strokes.add(active); break;
                case MotionEvent.ACTION_MOVE:
                    if(active!=null) active.path.lineTo(e.getX(),e.getY());
                    break;
                case MotionEvent.ACTION_UP: active=null; performClick(); break;
                case MotionEvent.ACTION_CANCEL: active=null; break;
                default: break;
            }
            invalidate();
            return true;
        }
        @Override public boolean performClick() { return super.performClick(); }
        void ink(Canvas c) {
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            for(Stroke stroke:strokes) {
                p.setColor(stroke.color);
                if(stroke.marker && !stroke.erase) p.setAlpha(115);
                p.setStrokeWidth(stroke.erase?Math.max(stroke.width,a.dp(12)):stroke.marker?stroke.width*3:stroke.width);
                p.setXfermode(stroke.erase?new PorterDuffXfermode(PorterDuff.Mode.CLEAR):null);
                c.drawPath(stroke.path,p);
            }
        }
        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xfff8f6e9);
            int layer=canvas.saveLayer(0,0,getWidth(),getHeight(),null);
            ink(canvas);
            canvas.restoreToCount(layer);
        }
        Bitmap result() {
            if(getWidth()<=0 || getHeight()<=0 || strokes.isEmpty()) return null;
            Bitmap bitmap=Bitmap.createBitmap(getWidth(),getHeight(),Bitmap.Config.ARGB_8888);
            ink(new Canvas(bitmap));
            int x0=getWidth(),y0=getHeight(),x1=-1,y1=-1;
            int[] pixels=new int[getWidth()];
            for(int y=0;y<getHeight();y++) {
                bitmap.getPixels(pixels,0,pixels.length,0,y,pixels.length,1);
                for(int x=0;x<pixels.length;x++) if(Color.alpha(pixels[x])>0) {
                    x0=Math.min(x0,x); x1=Math.max(x1,x); y0=Math.min(y0,y); y1=Math.max(y1,y);
                }
            }
            if(x1<0) { bitmap.recycle(); return null; }
            Bitmap crop=Bitmap.createBitmap(bitmap,x0,y0,x1-x0+1,y1-y0+1);
            if(crop!=bitmap) bitmap.recycle();
            return crop;
        }
    }

    WordDocument snapshot() {
        WordDocument doc=layout.layoutCopy();
        Editable e=text.getText();
        for(int at=0;at<=e.length();) {
            int next=paraEnd(e,at);
            boolean newline=next>at && e.charAt(next-1)=='\n';
            int end=newline?next-1:next;
            Paragraph p=new Paragraph(paragraphAt(e,at));
            for(int pos=at;pos<end;) {
                Embedded object=null;
                if(e.charAt(pos)==OBJECT) for(Embedded span:e.getSpans(pos,pos+1,Embedded.class))
                    if(e.getSpanStart(span)==pos) { object=span; break; }
                if(object!=null) { p.pieces.add(new Piece(object.object)); pos++; continue; }
                int stop=e.nextSpanTransition(pos,end,CharacterStyle.class);
                stop=e.nextSpanTransition(pos,stop,Embedded.class);
                stop=e.nextSpanTransition(pos,stop,RevisionSpan.class);
                RevisionSpan revision=revisionAt(e,pos);
                String value=e.subSequence(pos,stop).toString().replace('\u2028','\u000b').replace(Character.toString(OBJECT),"");
                if(!value.isEmpty()) p.pieces.add(new Piece(value,styleAt(e,pos),revision==null?null:revision.author));
                pos=stop;
            }
            doc.paragraphs.add(p);
            if(!newline) break;
            at=next;
        }
        return doc;
    }
}
