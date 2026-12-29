package gl.office;

import android.app.Dialog;
import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Scroll content normally; a downward pull at its top dismisses the sheet. */
final class SheetLayout extends LinearLayout {
    private final Dialog dialog;
    private final int slop;
    private float downX,downY;
    private boolean dragging;
    ScrollView scroll;
    SheetLayout(Context context,Dialog dialog) {
        super(context); this.dialog=dialog; slop=ViewConfiguration.get(context).getScaledTouchSlop(); setOrientation(VERTICAL); setClickable(true);
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN) { downX=e.getRawX(); downY=e.getRawY(); dragging=false; }
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE) {
            float dy=e.getRawY()-downY;
            if(dy>slop && dy>Math.abs(e.getRawX()-downX) && (scroll==null || !scroll.canScrollVertically(-1))) {
                dragging=true; return true;
            }
        }
        return super.onInterceptTouchEvent(e);
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN) { downX=e.getRawX(); downY=e.getRawY(); return true; }
        float dy=Math.max(0,e.getRawY()-downY);
        if(!dragging && e.getActionMasked()==MotionEvent.ACTION_MOVE && dy>slop && dy>Math.abs(e.getRawX()-downX) && (scroll==null || !scroll.canScrollVertically(-1))) dragging=true;
        if(!dragging) return super.onTouchEvent(e);
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE) { setTranslationY(dy); return true; }
        if(e.getActionMasked()==MotionEvent.ACTION_UP) {
            if(dy>getResources().getDisplayMetrics().density*72) dialog.dismiss();
            else animate().translationY(0).setDuration(160).start();
            dragging=false; return true;
        }
        if(e.getActionMasked()==MotionEvent.ACTION_CANCEL) { animate().translationY(0).setDuration(160).start(); dragging=false; }
        return true;
    }
    @Override public void requestDisallowInterceptTouchEvent(boolean disallow) {
        // ScrollView can lock parent interception while swiping; let it keep an
        // upward/inner scroll, but allow downward dismissal only at scroll-top.
        if(disallow && scroll!=null && !scroll.canScrollVertically(-1)) return;
        super.requestDisallowInterceptTouchEvent(disallow);
    }
}
