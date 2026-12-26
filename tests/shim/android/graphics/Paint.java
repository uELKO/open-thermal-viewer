package android.graphics;
import java.awt.*; import java.awt.font.*;
public class Paint { public static final int ANTI_ALIAS_FLAG=1; public enum Style{FILL,STROKE} public enum Align{LEFT,CENTER,RIGHT} public enum Cap{BUTT,ROUND,SQUARE}
 static Font base; static { try{ base=Font.createFont(Font.TRUETYPE_FONT,new java.io.File(System.getProperty("font"))).deriveFont(java.util.Collections.singletonMap(TextAttribute.WEIGHT,TextAttribute.WEIGHT_MEDIUM)); }catch(Exception e){throw new RuntimeException(e);} }
 public Style st=Style.FILL; public Align al=Align.LEFT; public int col; public float sw=1,ts=12; public boolean filt; Cap cap=Cap.BUTT;
 public Paint(){} public Paint(int f){} public void setStyle(Style s){st=s;} public void setColor(int c){col=c;} public void setTextSize(float s){ts=s;} public void setTypeface(Typeface t){}
 public void setTextAlign(Align a){al=a;} public void setStrokeWidth(float w){sw=w;} public void setStrokeCap(Cap c){cap=c;} public void setFilterBitmap(boolean b){filt=b;}
 public Font font(){return base.deriveFont(ts);} public float measureText(String s){return (float)font().getStringBounds(s,new FontRenderContext(null,true,true)).getWidth();} }
