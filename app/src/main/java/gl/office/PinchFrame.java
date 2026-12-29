package gl.office;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** Owns the whole touch stream even when a read-only canvas rejects ACTION_DOWN. */
final class PinchFrame extends FrameLayout {
    private final ZoomState zoom=new ZoomState();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean panSingle;
    private final int slop;
    private boolean gesture,panning;
    private float oldX,oldY,distance,downX,downY;
    PinchFrame(Context c,View child) { this(c,child,true); }
    PinchFrame(Context c,View child,boolean panSingle) {
        super(c); this.panSingle=panSingle; slop=ViewConfiguration.get(c).getScaledTouchSlop();
        setClipChildren(true); setClipToPadding(true); setClickable(true);
        setContentDescription("Два пальца — масштаб. После увеличения: один палец — перемещение.");
        addView(child,new FrameLayout.LayoutParams(-1,-1));
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh) { zoom.clamp(w,h); }
    @Override protected void dispatchDraw(Canvas c) {
        int save=c.save(); c.clipRect(0,0,getWidth(),getHeight());
        c.translate(zoom.x,zoom.y); c.scale(zoom.scale,zoom.scale); super.dispatchDraw(c); c.restoreToCount(save);
        if(gesture || panning) {
            float d=getResources().getDisplayMetrics().density;
            paint.setColor(0xe6151b25); c.drawRoundRect(10*d,10*d,78*d,40*d,15*d,15*d,paint);
            paint.setColor(0xffe6edf5); paint.setTextSize(13*d); c.drawText(Math.round(zoom.scale*100)+"%",23*d,30*d,paint);
        }
    }
    private void cancelChild(MotionEvent event) {
        MotionEvent cancel=MotionEvent.obtain(event); cancel.setAction(MotionEvent.ACTION_CANCEL);
        deliver(cancel); cancel.recycle();
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN) {
            gesture=panning=false; distance=0; downX=oldX=e.getX(); downY=oldY=e.getY();
        }
        if(action==MotionEvent.ACTION_CANCEL) {
            cancelChild(e); gesture=panning=false; distance=0; release(); invalidate(); return true;
        }
        if(e.getPointerCount()>=2) {
            if(!gesture) { cancelChild(e); gesture=true; panning=false; lock(); }
            float x=(e.getX(0)+e.getX(1))/2,y=(e.getY(0)+e.getY(1))/2;
            float span=(float)Math.hypot(e.getX(1)-e.getX(0),e.getY(1)-e.getY(0));
            if(action==MotionEvent.ACTION_MOVE && distance>1 && span>1)
                zoom.move(oldX,oldY,x,y,span/distance,getWidth(),getHeight());
            oldX=x; oldY=y; distance=span;
            if(action==MotionEvent.ACTION_POINTER_UP) distance=0;
            invalidate(); return true;
        }
        if(gesture) { // Keep the last finger from inserting text or drawing a stray stroke.
            if(action==MotionEvent.ACTION_UP) { gesture=false; distance=0; release(); invalidate(); }
            return true;
        }
        if(panSingle && zoom.scale>1.01f && action==MotionEvent.ACTION_MOVE) {
            if(!panning && Math.hypot(e.getX()-downX,e.getY()-downY)>slop) {
                cancelChild(e); panning=true; lock();
            }
            if(panning) {
                float beforeX=zoom.x,beforeY=zoom.y;
                zoom.move(oldX,oldY,e.getX(),e.getY(),1,getWidth(),getHeight());
                scrollRemainder(getChildAt(0),e.getX()-oldX-(zoom.x-beforeX),e.getY()-oldY-(zoom.y-beforeY));
                oldX=e.getX(); oldY=e.getY(); invalidate(); return true;
            }
        }
        if(panning) {
            if(action==MotionEvent.ACTION_UP) { panning=false; release(); invalidate(); }
            return true;
        }
        boolean handled=deliver(e);
        // A Pdf CanvasView in VIEW mode returns false. Returning that false here loses
        // every subsequent pointer event, so a pinch could never begin.
        return handled || action==MotionEvent.ACTION_DOWN || isClickable();
    }
    private void scrollRemainder(View v,float dx,float dy) {
        if(v instanceof android.widget.ScrollView) { v.scrollBy(0,Math.round(-dy/zoom.scale)); dy=0; }
        if(v instanceof android.widget.HorizontalScrollView) { v.scrollBy(Math.round(-dx/zoom.scale),0); dx=0; }
        if(v instanceof android.view.ViewGroup && (dx!=0 || dy!=0)) {
            android.view.ViewGroup group=(android.view.ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++) scrollRemainder(group.getChildAt(i),dx,dy);
        }
    }
    private void lock() { if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true); }
    private void release() { if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false); }
    private boolean deliver(MotionEvent source) {
        MotionEvent copy=MotionEvent.obtain(source);
        Matrix m=new Matrix(); m.setValues(new float[]{1/zoom.scale,0,-zoom.x/zoom.scale,0,1/zoom.scale,-zoom.y/zoom.scale,0,0,1});
        copy.transform(m); boolean result=super.dispatchTouchEvent(copy); copy.recycle(); return result;
    }
}
