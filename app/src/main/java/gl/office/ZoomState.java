package gl.office;

/** Pure view transform, independent of document coordinates and print output. */
final class ZoomState {
    float scale=1,x,y;
    void move(float oldX,float oldY,float newX,float newY,float ratio,int width,int height) {
        float next=Math.max(0.75f,Math.min(4f,scale*ratio));
        float applied=next/scale;
        x=newX-(oldX-x)*applied; y=newY-(oldY-y)*applied; scale=next;
        clamp(width,height);
    }
    void clamp(int width,int height) {
        x=scale<1?(width-width*scale)/2:Math.min(0,Math.max(width-width*scale,x));
        y=scale<1?(height-height*scale)/2:Math.min(0,Math.max(height-height*scale,y));
    }
}
