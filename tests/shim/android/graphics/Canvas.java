package android.graphics;
import java.awt.*; import java.awt.geom.*; import java.util.*;
public class Canvas { Graphics2D g; Deque<Object[]> st=new ArrayDeque<Object[]>(); int W,H;
 public Canvas(Bitmap b){W=b.getWidth();H=b.getHeight();g=b.i.createGraphics();g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);}
 public int save(){st.push(new Object[]{g.getTransform(),g.getClip()});return 0;} public void restore(){Object[] o=st.pop();g.setTransform((AffineTransform)o[0]);g.setClip((Shape)o[1]);}
 public void rotate(float a){g.rotate(Math.toRadians(a));} public void rotate(float a,float x,float y){g.rotate(Math.toRadians(a),x,y);}
 public void translate(float x,float y){g.translate(x,y);} public void scale(float x,float y){g.scale(x,y);} public boolean clipRect(RectF r){g.clip(new Rectangle2D.Float(r.left,r.top,r.width(),r.height()));return true;}
 void draw(Shape s,Paint p){g.setColor(new Color(p.col,true)); if(p.st==Paint.Style.FILL)g.fill(s); else {g.setStroke(new BasicStroke(p.sw,p.cap.ordinal(),1));g.draw(s);} }
 public void drawColor(int c){g.setColor(new Color(c,true));g.fillRect(0,0,W,H);} public void drawRect(RectF r,Paint p){drawRect(r.left,r.top,r.right,r.bottom,p);} public void drawRect(float a,float b,float c,float d,Paint p){draw(new Rectangle2D.Float(a,b,c-a,d-b),p);}
 public void drawRoundRect(RectF r,float x,float y,Paint p){draw(new RoundRectangle2D.Float(r.left,r.top,r.width(),r.height(),2*x,2*y),p);} public void drawCircle(float x,float y,float r,Paint p){draw(new Ellipse2D.Float(x-r,y-r,2*r,2*r),p);}
 public void drawLine(float a,float b,float c,float d,Paint p){g.setColor(new Color(p.col,true));g.setStroke(new BasicStroke(p.sw,p.cap.ordinal(),1));g.draw(new Line2D.Float(a,b,c,d));} public void drawPath(Path q,Paint p){draw(q.p,p);}
 public void drawText(String s,float x,float y,Paint p){float w=p.measureText(s); if(p.al==Paint.Align.CENTER)x-=w/2; if(p.al==Paint.Align.RIGHT)x-=w; g.setColor(new Color(p.col,true));g.setFont(p.font());g.drawString(s,x,y);}
 public void drawBitmap(Bitmap b,Matrix m,Paint p){g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,p.filt?RenderingHints.VALUE_INTERPOLATION_BILINEAR:RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);g.drawImage(b.i,m.t,null);} }
