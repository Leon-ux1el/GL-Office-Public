package gl.office;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

final class ToolIcon extends View {
    private final String kind;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);

    static boolean supports(String kind) {
        return java.util.Arrays.asList("page-down","↑","←","→","×","?","▷","print","⇄","↶","↷","+","◐","✓","▧","▱","⊕","∞","↕","▤","◷","▰","◇","▣","‹","›","eye-off","↓","⌕","⋯","✎","⊞").contains(kind) || kind.startsWith("align-");
    }
    ToolIcon(Context context,String kind,int color) {
        super(context);
        this.kind=kind;
        paint.setColor(color);
        paint.setStrokeWidth(1.65f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
    }
    private void line(Canvas c,float x,float y,float toX,float toY) { c.drawLine(x,y,toX,toY,paint); }
    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/24f,getHeight()/24f);
        switch(kind) {
            case "×":
                line(c,6,6,18,18); line(c,6,18,18,6); break;
            case "?":
                c.drawCircle(12,12,9,paint); c.drawArc(8,6,16,13,190,270,false,paint); line(c,12,13,12,15); c.drawPoint(12,18,paint); break;
            case "↑":
                line(c,12,21,12,3); line(c,6,9,12,3); line(c,18,9,12,3); break;
            case "page-down":
                line(c,12,3,12,21); line(c,6,15,12,21); line(c,18,15,12,21); break;
            case "←":
                line(c,21,12,3,12); line(c,9,6,3,12); line(c,9,18,3,12); break;
            case "→":
                line(c,3,12,21,12); line(c,15,6,21,12); line(c,15,18,21,12); break;
            case "▷":
                line(c,7,3,21,12); line(c,21,12,7,21); line(c,7,21,7,3); break;
            case "print":
                c.drawRect(6,2,18,8,paint); c.drawRoundRect(3,8,21,18,2,2,paint);
                c.drawRect(6,14,18,22,paint); line(c,9,17,15,17); line(c,9,19,15,19); c.drawCircle(18,11,0.6f,paint); break;
            case "⇄":
                line(c,3,8,21,8); line(c,17,4,21,8); line(c,17,12,21,8);
                line(c,21,16,3,16); line(c,7,12,3,16); line(c,7,20,3,16); break;
            case "↶": case "↷":
                if(kind.equals("↷")) { c.translate(24,0); c.scale(-1,1); }
                c.drawArc(5,7,21,23,205,230,false,paint);
                line(c,4,5,4,12); line(c,4,12,11,12); break;
            case "+": case "⊕":
                if(kind.equals("⊕")) c.drawCircle(12,12,9,paint);
                line(c,6,12,18,12); line(c,12,6,12,18); break;
            case "✓":
                line(c,4,12,9,17); line(c,9,17,20,6); break;
            case "◐":
                c.drawCircle(12,12,9,paint); paint.setStyle(Paint.Style.FILL);
                c.drawArc(3,3,21,21,90,180,true,paint); paint.setStyle(Paint.Style.STROKE); break;
            case "▧":
                c.drawRoundRect(3,4,21,20,2,2,paint); c.drawCircle(8,9,1.5f,paint);
                line(c,4,18,10,12); line(c,10,12,14,16); line(c,14,16,17,13); line(c,17,13,21,17); break;
            case "▱": case "▤": case "▣":
                c.drawRoundRect(5,3,19,21,1,1,paint);
                line(c,8,8,16,8); line(c,8,12,16,12); line(c,8,16,14,16); break;
            case "◇":
                line(c,12,3,21,12); line(c,21,12,12,21); line(c,12,21,3,12); line(c,3,12,12,3); break;
            case "▰":
                line(c,5,17,16,6); line(c,16,6,20,10); line(c,20,10,9,21); line(c,9,21,5,17); line(c,3,22,21,22); break;
            case "↕":
                line(c,12,3,12,21); line(c,8,7,12,3); line(c,16,7,12,3);
                line(c,8,17,12,21); line(c,16,17,12,21); break;
            case "◷":
                c.drawCircle(12,12,9,paint); line(c,12,6,12,12); line(c,12,12,17,15); break;
            case "∞":
                c.drawRoundRect(2,9,14,15,3,3,paint); c.drawRoundRect(10,9,22,15,3,3,paint); break;
            case "‹":
                line(c,15,5,8,12); line(c,8,12,15,19); break;
            case "›":
                line(c,9,5,16,12); line(c,16,12,9,19); break;
            case "↓":
                c.drawRoundRect(4,4,20,20,2,2,paint);
                c.drawRect(8,4,16,9,paint);
                c.drawRect(8,13,16,20,paint);
                break;
            case "eye-off":
                android.graphics.Path eye=new android.graphics.Path();
                eye.moveTo(2.5f,12); eye.quadTo(7,5.8f,12,5.8f); eye.quadTo(17,5.8f,21.5f,12);
                eye.quadTo(17,18.2f,12,18.2f); eye.quadTo(7,18.2f,2.5f,12);
                c.drawPath(eye,paint);
                c.drawCircle(12,12,2.6f,paint);
                line(c,4,4,20,20);
                break;
            case "⌕":
                c.drawCircle(10,10,5.2f,paint);
                line(c,14,14,20,20); break;
            case "⋯":
                c.drawCircle(5,12,0.8f,paint); c.drawCircle(12,12,0.8f,paint); c.drawCircle(19,12,0.8f,paint);
                break;
            case "✎":
                line(c,4,20,9,19); line(c,4,20,5,15); line(c,5,15,16,4);
                line(c,16,4,20,8); line(c,20,8,9,19); line(c,13,7,17,11); break;
            case "⊞":
                c.drawRoundRect(4,4,20,20,1.2f,1.2f,paint);
                line(c,4,11,20,11); line(c,4,16,20,16); line(c,12,4,12,20); break;
            default:
                for(int i=0;i<4;i++) {
                    int width=(i%2==0 || kind.equals("align-justify"))?16:10;
                    int x=kind.equals("align-right")?20-width:kind.equals("align-center")?(24-width)/2:4;
                    line(c,x,6+i*4,x+width,6+i*4);
                }
        }
        c.restore();
    }
}
