package gl.office;
public final class ZoomStateCheck {
    static void near(float a,float b) { if(Math.abs(a-b)>0.02f) throw new AssertionError(a+" vs "+b); }
    public static void main(String[] args) {
        ZoomState z=new ZoomState();
        z.move(100,200,100,200,2,400,600);
        near(z.scale,2); near(z.x,-100); near(z.y,-200);
        near((100-z.x)/z.scale,100); near((200-z.y)/z.scale,200);
        z.move(100,200,120,230,1,400,600); near(z.x,-80); near(z.y,-170);
        z.move(120,230,120,230,100,400,600); near(z.scale,4);
        z.move(100,200,100,200,0.001f,400,600); near(z.scale,.75f); near(z.x,50); near(z.y,75);
        z.clamp(800,400); near(z.x,100); near(z.y,50);
        System.out.println("Zoom limits, focal point, pan and resize passed");
    }
}
