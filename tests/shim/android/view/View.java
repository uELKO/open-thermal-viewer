package android.view;
public class View { int w,h; boolean en=true;
 public View(android.content.Context c){} public int getWidth(){return w;} public int getHeight(){return h;}
 public void size(int a,int b){w=a;h=b;} public void invalidate(){} public boolean onTouchEvent(MotionEvent e){return false;}
 protected void onDraw(android.graphics.Canvas c){} public void render(android.graphics.Canvas c){onDraw(c);}
 public static final int VISIBLE=0,GONE=8; int vis; public void setVisibility(int v){vis=v;} public int getVisibility(){return vis;} protected void onSizeChanged(int a,int b,int c,int d){}
 public boolean post(Runnable r){r.run();return true;} public boolean postDelayed(Runnable r,long t){return true;} public boolean removeCallbacks(Runnable r){return true;}
 public void setClickable(boolean b){} public void setFocusable(boolean b){} public void setContentDescription(CharSequence s){}
 public boolean isEnabled(){return en;} public void setEnabled(boolean b){en=b;} public boolean isPressed(){return false;} protected void drawableStateChanged(){} }
