package gl.office;
import java.util.*;
public final class FormulaHelpCheck {
    public static void main(String[] args) {
        Map<String,String> cells=new HashMap<>(); cells.put("A1","10"); cells.put("A2","20"); cells.put("A3","30");
        for(String[] sample:FormulaHelp.EXAMPLES) {
            cells.put("B1",sample[1]); String actual=new Formula(cells).display("B1");
            if(!actual.equals(sample[2])) throw new AssertionError(sample[1]+" expected "+sample[2]+" got "+actual);
        }
        cells.put("A4","text"); cells.put("B1","=COUNT(A1:A5)");
        if(!new Formula(cells).display("B1").equals("3")) throw new AssertionError("COUNT skips text/blank");
        cells.put("B1","=1/0"); if(!new Formula(cells).display("B1").equals("#ДЕЛ/0!")) throw new AssertionError("divide error");
        cells.put("B1","=B1"); if(!new Formula(cells).display("B1").equals("#ЦИКЛ!")) throw new AssertionError("cycle");
        System.out.println(FormulaHelp.EXAMPLES.length+" help examples + range and error checks passed");
    }
}
