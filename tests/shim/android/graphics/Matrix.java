package android.graphics;
import java.awt.geom.*;
public class Matrix { public AffineTransform t=new AffineTransform(); void post(AffineTransform o){t.preConcatenate(o);}
 public void reset(){t.setToIdentity();} public boolean postRotate(float d){post(AffineTransform.getRotateInstance(Math.toRadians(d)));return true;}
 public boolean postTranslate(float x,float y){post(AffineTransform.getTranslateInstance(x,y));return true;} public boolean postScale(float x,float y){post(AffineTransform.getScaleInstance(x,y));return true;}
 public boolean invert(Matrix m){try{m.t=t.createInverse();return true;}catch(Exception e){return false;}} public void mapPoints(float[] p){t.transform(p,0,p,0,p.length/2);}
 public boolean mapRect(RectF r){Rectangle2D b=t.createTransformedShape(new Rectangle2D.Float(r.left,r.top,r.width(),r.height())).getBounds2D();r.set((float)b.getMinX(),(float)b.getMinY(),(float)b.getMaxX(),(float)b.getMaxY());return true;} }
