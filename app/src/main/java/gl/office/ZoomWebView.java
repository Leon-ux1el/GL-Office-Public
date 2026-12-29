package gl.office;

import android.content.Context;
import android.view.MotionEvent;
import android.webkit.WebView;

/** Use explicit WebView page zoom for a pinch, including small finger spans. */
final class ZoomWebView extends WebView {
    private boolean gesture;
    private float span,oldX,oldY;
    ZoomWebView(Context c) { super(c); }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN) { gesture=false; span=0; }
        if(e.getPointerCount()>1 && action!=MotionEvent.ACTION_CANCEL) {
            if(!gesture) {
                MotionEvent cancel=MotionEvent.obtain(e); cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel); cancel.recycle(); gesture=true;
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
            }
            float x=(e.getX(0)+e.getX(1))/2,y=(e.getY(0)+e.getY(1))/2;
            float next=(float)Math.hypot(e.getX(1)-e.getX(0),e.getY(1)-e.getY(0));
            if(action==MotionEvent.ACTION_MOVE && span>1 && next>1) {
                float factor=Math.max(.5f,Math.min(2f,next/span));
                zoomBy(factor);
                scrollBy(Math.round(oldX-x),Math.round(oldY-y));
            }
            span=next; oldX=x; oldY=y;
            if(action==MotionEvent.ACTION_POINTER_UP) span=0;
            return true;
        }
        boolean handled=gesture;
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
            gesture=false; span=0;
            if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
        }
        return handled || super.dispatchTouchEvent(e);
    }
}
