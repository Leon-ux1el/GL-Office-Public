package gl.office;

import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.*;

/** The examples below are also exercised by FormulaHelpCheck. */
final class FormulaHelp {
    static final String[][] EXAMPLES={
        {"Сложение","=A1+A2","30"},
        {"Вычитание","=A3-A1","20"},
        {"Умножение","=A1*A2","200"},
        {"Деление","=A3/A1","3"},
        {"Скобки","=(A1+A2)*2","60"},
        {"Процент от числа","=A1*15/100","1.5"},
        {"SUM · Сумма","=SUM(A1:A3)","60"},
        {"AVERAGE · Среднее","=AVERAGE(A1:A3)","20"},
        {"MIN · Минимум","=MIN(A1:A3)","10"},
        {"MAX · Максимум","=MAX(A1:A3)","30"},
        {"COUNT · Количество чисел","=COUNT(A1:A3)","3"},
        {"Несколько аргументов","=SUM(A1;A3;5)","45"},
        {"Вложенные функции","=SUM(A1:A3)/COUNT(A1:A3)","20"},
        {"Абсолютная ссылка","=$A$1+A2","30"}
    };
    static void show(OfficeActivity a) {
        Dialog dialog=new Dialog(a);
        LinearLayout root=a.column(); root.setPadding(a.dp(16),a.dp(16),a.dp(16),a.dp(8)); root.setBackground(a.frame(OfficeActivity.PANEL,0,24));
        TextView title=a.label("Формулы без загадок",22,OfficeActivity.TEXT); title.setTypeface(Typeface.DEFAULT,Typeface.BOLD); root.addView(title);
        TextView intro=a.label("Примеры: A1 = 10, A2 = 20, A3 = 30.\nВведи формулу в другую ячейку, например B1.\nДолгое нажатие на пример — скопировать.",14,OfficeActivity.MUTED);
        intro.setPadding(0,a.dp(8),0,a.dp(12)); root.addView(intro);
        ScrollView scroll=new ScrollView(a); LinearLayout list=a.column(); scroll.addView(list);
        for(String[] example:EXAMPLES) {
            String note=example[0].startsWith("COUNT")?"В диапазоне считает числа и результаты формул. Пустые ячейки и обычный текст пропускает.":
                example[0].startsWith("AVERAGE")?"Сумма числовых значений, делённая на их количество.":
                example[0].startsWith("Абсолютная")?"Знаки $ поддерживаются в адресах. Автоматическое протягивание формул пока не реализовано.":
                example[0].startsWith("Процент")?"Знак % пока не вычисляется: используй умножение и деление на 100.":"";
            card(a,list,example[0],example[1]+"  →  "+example[2],note);
        }
        card(a,list,"Как записывать","= · A1 · A1:A3 · , или ;","Формула начинается с =. A1 — столбец A, строка 1; A1:A3 — диапазон. Аргументы функций разделяются запятой или точкой с запятой. Десятичные числа пишутся через точку: 1.5. Имена функций — SUM, AVERAGE, MIN, MAX, COUNT; регистр букв не важен.");
        card(a,list,"Ошибки","#ДЕЛ/0! · #ЦИКЛ! · #ССЫЛКА!","#ДЕЛ/0! — деление на ноль или среднее пустого диапазона. #ЦИКЛ! — ссылка на саму себя, цепочка ссылок с возвратом или превышение глубины. #ССЫЛКА! — некорректный адрес. #ЗНАЧ! — обычный текст вместо числа. #ИМЯ? — неподдерживаемая функция. #ФОРМУЛА — ошибка записи. #ЧИСЛО! — слишком большой результат.");
        card(a,list,"Границы поддержки","Один лист · до 500 строк и 52 столбцов","Поддерживаются +, −, *, /, скобки, ссылки текущего листа и пять функций выше. IF/ЕСЛИ, SUMIF/СУММЕСЛИ, VLOOKUP/ВПР, степени и ссылки между листами пока не вычисляются. Оригинальные формулы сохраняются в файле.");
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(a.button("Понятно",OfficeActivity.BLUE,dialog::dismiss),new LinearLayout.LayoutParams(-1,a.dp(48)));
        dialog.setContentView(root); dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent); dialog.show();
        dialog.getWindow().setLayout(Math.min(a.dp(560),a.getResources().getDisplayMetrics().widthPixels-a.dp(20)),Math.round(a.getResources().getDisplayMetrics().heightPixels*0.88f));
        dialog.getWindow().setGravity(Gravity.CENTER);
    }
    private static void card(OfficeActivity a,LinearLayout parent,String title,String example,String description) {
        LinearLayout card=a.column(); card.setPadding(a.dp(14),a.dp(12),a.dp(14),a.dp(12)); card.setBackground(a.frame(OfficeActivity.BG,0,16));
        TextView name=a.label(title,15,OfficeActivity.TEXT); name.setTypeface(Typeface.DEFAULT,Typeface.BOLD); card.addView(name);
        TextView code=a.label(example,14,OfficeActivity.BLUE); code.setTypeface(Typeface.MONOSPACE); code.setTextIsSelectable(true); code.setPadding(0,a.dp(7),0,a.dp(4)); card.addView(code);
        if(!description.isEmpty()) card.addView(a.label(description,13,OfficeActivity.MUTED));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=a.dp(8); parent.addView(card,lp);
    }
}
