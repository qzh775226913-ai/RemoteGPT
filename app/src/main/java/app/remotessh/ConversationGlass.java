package app.remotessh;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

/** Blurs only the timeline behind a glass surface; it never captures other windows. */
final class ConversationGlass extends Drawable {
  private static final int DOWNSAMPLE=8;
  private final View owner,source;
  private final boolean header,dark;
  private final int base;
  private final float density;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final Paint mask=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path clip=new Path();
  private final RectF area=new RectF();
  private Shader headerTint,headerMask;
  private final PorterDuffXfermode fadeMode=new PorterDuffXfermode(PorterDuff.Mode.DST_IN);
  private final int[] sourcePosition=new int[2],ownerPosition=new int[2];
  private Bitmap snapshot;
  private int alpha=255,snapshotWidth,snapshotHeight;
  private long sampledAt=Long.MIN_VALUE;
  private boolean dirty=true,refreshScheduled,gpuDisabled;
  private final Runnable refresh=()->{refreshScheduled=false;invalidateSelf();};
  private int[] pixels,work;
  private Object gpu;

  ConversationGlass(View owner,View source,boolean header,boolean dark){
    this.owner=owner;this.source=source;this.header=header;this.dark=dark;
    base=dark?Color.BLACK:Color.rgb(245,246,247);
    density=owner.getResources().getDisplayMetrics().density;
  }
  @Override protected void onBoundsChange(Rect bounds){
    area.set(0,0,bounds.width(),bounds.height());clip.reset();
    float radius=header?0:Math.min(bounds.width(),bounds.height())/2f;
    clip.addRoundRect(area,radius,radius,Path.Direction.CW);
    if(header && bounds.height()>0){int tint=dark?0x66232a32:0x55303a45;
      headerTint=new LinearGradient(0,0,0,bounds.height(),new int[]{tint,tint,Color.TRANSPARENT},
          new float[]{0f,.8f,1f},Shader.TileMode.CLAMP);
      headerMask=new LinearGradient(0,0,0,bounds.height(),new int[]{0xffffffff,0xffffffff,0x00ffffff},
          new float[]{0f,.8f,1f},Shader.TileMode.CLAMP);}
    sampledAt=Long.MIN_VALUE;dirty=true;
  }
  void contentChanged(){dirty=true;invalidateSelf();}
  @Override public void draw(Canvas canvas){
    Rect bounds=getBounds();int width=bounds.width(),height=bounds.height();
    if(alpha==0 || width<=0 || height<=0)return;
    owner.getLocationOnScreen(ownerPosition);source.getLocationOnScreen(sourcePosition);
    float dx=sourcePosition[0]-ownerPosition[0]-bounds.left-source.getScrollX();
    float dy=sourcePosition[1]-ownerPosition[1]-bounds.top-source.getScrollY();
    int saved=canvas.save();canvas.translate(bounds.left,bounds.top);
    canvas.clipPath(clip);
    int layer=header || alpha<255?canvas.saveLayerAlpha(0,0,width,height,alpha):-1;
    boolean rendered=false;
    if(Build.VERSION.SDK_INT>=31 && canvas.isHardwareAccelerated() && !gpuDisabled){
      try{if(gpu==null)gpu=new GpuBlur(density);
        ((GpuBlur)gpu).draw(canvas,source,width,height,dx,dy,base);rendered=true;
      }catch(RuntimeException unsupported){gpuDisabled=true;gpu=null;}
    }
    if(!rendered)rendered=drawSoftware(canvas,width,height,dx,dy);
    if(rendered && header){
      mask.setShader(headerMask);
      mask.setXfermode(fadeMode);
      canvas.drawRect(0,0,width,height,mask);mask.setXfermode(null);mask.setShader(null);
    }
    paint.setStyle(Paint.Style.FILL);
    if(header)paint.setShader(headerTint);
    else paint.setColor(dark?0x55303a45:0x40303a45);
    canvas.drawRect(0,0,width,height,paint);paint.setShader(null);
    if(!header){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1,density));
      paint.setColor(dark?0x55ffffff:0x70ffffff);
      float inset=paint.getStrokeWidth()/2;canvas.drawRoundRect(inset,inset,width-inset,height-inset,
          height/2f,height/2f,paint);paint.setStyle(Paint.Style.FILL);}
    if(layer!=-1)canvas.restoreToCount(layer);canvas.restoreToCount(saved);
  }
  private boolean drawSoftware(Canvas canvas,int width,int height,float dx,float dy){
    int w=Math.max(1,(width+DOWNSAMPLE-1)/DOWNSAMPLE),h=Math.max(1,(height+DOWNSAMPLE-1)/DOWNSAMPLE);
    long now=SystemClock.uptimeMillis();
    if(snapshot==null || w!=snapshotWidth || h!=snapshotHeight || sampledAt==Long.MIN_VALUE || dirty && now-sampledAt>=80){
      if(snapshot!=null && (w!=snapshotWidth || h!=snapshotHeight)){snapshot.recycle();snapshot=null;}
      if(snapshot==null){snapshot=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);snapshotWidth=w;snapshotHeight=h;
        pixels=new int[w*h];work=new int[w*h];}
      Canvas capture=new Canvas(snapshot);capture.drawColor(base);capture.scale(1f/DOWNSAMPLE,1f/DOWNSAMPLE);
      capture.translate(dx,dy);
      try{source.draw(capture);}catch(IllegalArgumentException | IllegalStateException unsupported){return false;}
      snapshot.getPixels(pixels,0,w,0,0,w,h);boxBlur(pixels,work,w,h,2);
      snapshot.setPixels(pixels,0,w,0,0,w,h);sampledAt=now;dirty=false;
    } else if(dirty && !refreshScheduled){refreshScheduled=true;owner.postDelayed(refresh,Math.max(1,80-(now-sampledAt)));}
    paint.setColor(Color.WHITE);paint.setAlpha(255);
    canvas.drawBitmap(snapshot,null,area,paint);return true;
  }
  // Two separable box passes, downsampled eightfold, approximate a smooth Gaussian.
  static void boxBlur(int[] pixels,int[] work,int width,int height,int radius){
    for(int y=0;y<height;y++)for(int x=0;x<width;x++)work[y*width+x]=average(pixels,width,height,x,y,radius,true);
    for(int y=0;y<height;y++)for(int x=0;x<width;x++)pixels[y*width+x]=average(work,width,height,x,y,radius,false);
  }
  private static int average(int[] input,int width,int height,int x,int y,int radius,boolean horizontal){
    int a=0,r=0,g=0,b=0,n=radius*2+1;
    for(int k=-radius;k<=radius;k++){
      int px=horizontal?Math.max(0,Math.min(width-1,x+k)):x;
      int py=horizontal?y:Math.max(0,Math.min(height-1,y+k));
      int color=input[py*width+px];a+=Color.alpha(color);r+=Color.red(color);g+=Color.green(color);b+=Color.blue(color);
    }
    return Color.argb(a/n,r/n,g/n,b/n);
  }
  void dispose(){owner.removeCallbacks(refresh);refreshScheduled=false;if(snapshot!=null){snapshot.recycle();snapshot=null;}pixels=null;work=null;gpu=null;}
  @Override public void getOutline(Outline outline){Rect b=getBounds();outline.setRoundRect(b,header?0:Math.min(b.width(),b.height())/2f);}
  @Override public void setAlpha(int value){alpha=value;invalidateSelf();}
  @Override public int getAlpha(){return alpha;}
  @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
  @SuppressWarnings("deprecation") @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}

  @TargetApi(31) private static final class GpuBlur {
    private final android.graphics.RenderNode node=new android.graphics.RenderNode("conversation-glass");
    GpuBlur(float density){float radius=14*density;
      node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(radius,radius,Shader.TileMode.CLAMP));}
    void draw(Canvas target,View source,int width,int height,float dx,float dy,int base){
      node.setPosition(0,0,width,height);Canvas capture=node.beginRecording(width,height);
      capture.drawColor(base);capture.translate(dx,dy);
      try{source.draw(capture);}finally{node.endRecording();}
      target.drawRenderNode(node);
    }
  }
}
