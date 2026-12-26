package android.graphics;
public class Bitmap { public enum Config{ARGB_8888} public java.awt.image.BufferedImage i; public static Bitmap createBitmap(int w,int h,Config c){Bitmap b=new Bitmap();b.i=new java.awt.image.BufferedImage(w,h,2);return b;}
 public int getWidth(){return i.getWidth();} public int getHeight(){return i.getHeight();} public void setPixels(int[] p,int o,int s,int x,int y,int w,int h){i.setRGB(x,y,w,h,p,o,s);} }
