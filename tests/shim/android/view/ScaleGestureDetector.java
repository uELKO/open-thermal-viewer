package android.view;
public class ScaleGestureDetector { public static class SimpleOnScaleGestureListener { public boolean onScale(ScaleGestureDetector d){return false;} }
 public final SimpleOnScaleGestureListener l; public static ScaleGestureDetector last; public float f=1,fx,fy;
 public ScaleGestureDetector(android.content.Context c, SimpleOnScaleGestureListener l){this.l=l;last=this;}
 public boolean onTouchEvent(MotionEvent e){return true;} public void setQuickScaleEnabled(boolean b){}
 public float getScaleFactor(){return f;} public float getFocusX(){return fx;} public float getFocusY(){return fy;} }
