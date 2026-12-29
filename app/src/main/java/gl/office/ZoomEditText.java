package gl.office;

import android.content.Context;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.widget.EditText;

/** Display zoom only: independent of the detector's device-specific minimum span. */
final class ZoomEditText extends EditText {
    private boolean gesture;
    private float distance,oldY;
    ZoomEditText(Context context) { super(context); }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN) {
            gesture=false; distance=0;
            if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
        }
        if(e.getPointerCount()>=2 && action!=MotionEvent.ACTION_CANCEL) {
            if(!gesture) {
                MotionEvent cancel=MotionEvent.obtain(e); cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel); cancel.recycle(); gesture=true;
            }
            float span=(float)Math.hypot(e.getX(1)-e.getX(0),e.getY(1)-e.getY(0));
            float y=(e.getY(0)+e.getY(1))/2;
            if(action==MotionEvent.ACTION_MOVE && distance>1 && span>1) {
                float density=getResources().getDisplayMetrics().scaledDensity;
                float px=Math.max(8*density,Math.min(64*density,getTextSize()*span/distance));
                float ratio=px/getTextSize(); int nextScroll=Math.max(0,Math.round((getScrollY()+oldY)*ratio-y));
                setTextSize(TypedValue.COMPLEX_UNIT_PX,px);
                scrollTo(getScrollX(),nextScroll);
            }
            distance=span; oldY=y;
            if(action==MotionEvent.ACTION_POINTER_UP) distance=0;
            return true;
        }
        boolean consumed=gesture;
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
            gesture=false; distance=0;
            if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
        }
        return consumed || super.dispatchTouchEvent(e);
    }
}
