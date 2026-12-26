package android.view;
public class MotionEvent { public static final int ACTION_DOWN=0,ACTION_UP=1,ACTION_MOVE=2,ACTION_CANCEL=3,ACTION_POINTER_DOWN=5;
 int a; float x,y; public MotionEvent(int a,float x,float y){this.a=a;this.x=x;this.y=y;}
 float x2,y2; int n=1; public MotionEvent(int a,float x,float y,float x2,float y2){this(a,x,y);this.x2=x2;this.y2=y2;n=2;} public int getPointerCount(){return n;} public float getX(int i){return i==0?x:x2;} public float getY(int i){return i==0?y:y2;}
 public int getActionMasked(){return a;} public float getX(){return x;} public float getY(){return y;} }
