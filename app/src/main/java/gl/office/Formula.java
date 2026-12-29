package gl.office;

import java.util.*;

final class Formula {
    private final Map<String,String> cells;
    private final Map<String,Double> cache=new HashMap<>();
    private final Set<String> active=new HashSet<>();
    Formula(Map<String,String> cells) { this.cells=cells; }

    static boolean number(String text) {
        if(!text.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?")) return false;
        try { return Double.isFinite(Double.parseDouble(text)); }
        catch(NumberFormatException e) { return false; }
    }
    String display(String name) {
        String raw=cells.getOrDefault(name,"");
        if(!raw.startsWith("=") || raw.length()==1) return Formats.unquote(raw);
        try {
            double n=calculate(name);
            if(n==0) return "0";
            java.math.BigDecimal decimal=java.math.BigDecimal.valueOf(n).stripTrailingZeros();
            return Math.abs(decimal.scale())<16 ? decimal.toPlainString() : decimal.toString();
        } catch(IllegalArgumentException e) { return e.getMessage(); }
    }
    private double calculate(String name) {
        if(cache.containsKey(name)) return cache.get(name);
        String raw=cells.getOrDefault(name,"").trim();
        if(raw.isEmpty()) return 0;
        if(number(raw)) return Double.parseDouble(raw);
        if(!raw.startsWith("=")) throw fail("#ЗНАЧ!");
        if(raw.length()>1024 || active.size()>=32 || !active.add(name)) throw fail("#ЦИКЛ!");
        try {
            Parser p=new Parser(raw.substring(1).toUpperCase(Locale.ROOT));
            double value=p.expression();
            if(p.hasNext()) throw fail("#ФОРМУЛА");
            if(!Double.isFinite(value)) throw fail("#ЧИСЛО!");
            cache.put(name,value);
            return value;
        } finally { active.remove(name); }
    }
    private static IllegalArgumentException fail(String message) { return new IllegalArgumentException(message); }

    private final class Parser {
        private final String text;
        private int pos, depth;
        Parser(String text) { this.text=text; }
        private boolean hasNext() { while(pos<text.length() && Character.isWhitespace(text.charAt(pos))) pos++; return pos<text.length(); }
        private boolean eat(char c) {
            if(hasNext() && text.charAt(pos)==c) { pos++; return true; }
            return false;
        }
        private void require(char c) { if(!eat(c)) throw fail("#ФОРМУЛА"); }
        double expression() {
            double n=term();
            while(true) {
                if(eat('+')) n+=term();
                else if(eat('-')) n-=term();
                else return n;
            }
        }
        private double term() {
            double n=factor();
            while(true) {
                if(eat('*')) n*=factor();
                else if(eat('/')) {
                    double divisor=factor();
                    if(divisor==0) throw fail("#ДЕЛ/0!");
                    n/=divisor;
                } else return n;
            }
        }
        private double factor() {
            if(++depth>32) throw fail("#ФОРМУЛА");
            try {
                if(eat('+')) return factor();
                if(eat('-')) return -factor();
                if(eat('(')) { double n=expression(); require(')'); return n; }
                if(!hasNext()) throw fail("#ФОРМУЛА");
                int start=pos;
                if(Character.isLetter(text.charAt(pos)) || text.charAt(pos)=='$') {
                    String token=word();
                    if(eat('(')) return function(token);
                    return calculate(address(token));
                }
                while(pos<text.length() && ("0123456789.".indexOf(text.charAt(pos))>=0)) pos++;
                if(pos<text.length() && text.charAt(pos)=='E') {
                    pos++;
                    if(pos<text.length() && (text.charAt(pos)=='+' || text.charAt(pos)=='-')) pos++;
                    while(pos<text.length() && Character.isDigit(text.charAt(pos))) pos++;
                }
                String number=text.substring(start,pos);
                if(!Formula.number(number)) throw fail("#ФОРМУЛА");
                return Double.parseDouble(number);
            } finally { depth--; }
        }
        private String word() {
            hasNext();
            int start=pos;
            while(pos<text.length() && (Character.isLetterOrDigit(text.charAt(pos)) || text.charAt(pos)=='$')) pos++;
            return text.substring(start,pos);
        }
        private String address(String token) {
            String ref=token.replace("$","");
            if(!ref.matches("[A-Z]{1,2}[1-9][0-9]{0,3}") || Formats.row(ref)>=Formats.MAX_ROWS || Formats.col(ref)>=Formats.MAX_COLS)
                throw fail("#ССЫЛКА!");
            return ref;
        }
        private double function(String name) {
            if(!Arrays.asList("SUM","AVERAGE","MIN","MAX","COUNT").contains(name)) throw fail("#ИМЯ?");
            List<Double> args=new ArrayList<>();
            do {
                int start=pos;
                String first=word();
                if(eat(':')) {
                    first=address(first);
                    String last=address(word());
                    for(int r=Math.min(Formats.row(first),Formats.row(last));r<=Math.max(Formats.row(first),Formats.row(last));r++) {
                        for(int c=Math.min(Formats.col(first),Formats.col(last));c<=Math.max(Formats.col(first),Formats.col(last));c++) {
                            String addr=Formats.cellName(r,c);
                            String raw=cells.getOrDefault(addr,"").trim();
                            if(number(raw) || raw.startsWith("=") && raw.length()>1) args.add(calculate(addr));
                        }
                    }
                } else { pos=start; args.add(expression()); }
            } while(eat(',') || eat(';'));
            require(')');
            double sum=0,min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for(double value:args) { sum+=value; min=Math.min(min,value); max=Math.max(max,value); }
            switch(name) {
                case "SUM": return sum;
                case "COUNT": return args.size();
                case "MIN": return args.isEmpty()?0:min;
                case "MAX": return args.isEmpty()?0:max;
                default:
                    if(args.isEmpty()) throw fail("#ДЕЛ/0!");
                    return sum/args.size();
            }
        }
    }
}
