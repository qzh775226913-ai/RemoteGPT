package app.remotessh;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

/** Blurs only the timeline behind a glass surface; it never captures other windows. */
final class ConversationGlass extends Drawable {
  private static final int DOWNSAMPLE=6;
  private static final long REFRESH_DELAY_MS=80;
  private final View owner,source;
  private final boolean dark;
  private final int base;
  private final float density,cornerDp;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final Path clip=new Path();
  private final RectF area=new RectF();
  private final Drawable fallback,lightSurface;
  private final int[] sourcePosition=new int[2],ownerPosition=new int[2];
  private Bitmap snapshot, captureBitmap;
  private Canvas capture;
  private View buttonGlass;
  private int alpha=255,sampledPadding;
  private long sampledAt=Long.MIN_VALUE, captureFailedAt=Long.MIN_VALUE;
  private boolean dirty=true,refreshScheduled,gpuDisabled,tracking,liveGeometry,resampleOnResize;
  private float sampledDx=Float.NaN,sampledDy=Float.NaN;
  private float sampleX,sampleY,frameDx,frameDy,frameTx,frameTy;
  private final RectF frameViewport=new RectF();
  private boolean frameReady,frameSoftware;
  private float sampledTranslationX,sampledTranslationY,trackedTranslationX,trackedTranslationY;
  private int sampledWidth,sampledHeight,sampledSourceWidth,sampledSourceHeight;
  private final int[] tracked=new int[8],current=new int[8];
  private final Runnable refresh=()->{refreshScheduled=false;invalidateFrame();};
  private int[] pixels,work;
  private Object gpu;

  ConversationGlass(View owner,View source,boolean dark){this(owner,source,dark,0,null);}
  ConversationGlass(View owner,View source,boolean dark,float cornerDp,Drawable fallback){
    this.owner=owner;this.source=source;this.dark=dark;this.cornerDp=cornerDp;this.fallback=fallback;
    lightSurface=dark?null:(fallback!=null?fallback:ComposerSurface.create(owner.getContext(),0xffeceef1));
    base=dark?Color.BLACK:Color.rgb(245,246,247);
    density=owner.getResources().getDisplayMetrics().density;
  }
  private float radius(Rect bounds){float max=Math.min(bounds.width(),bounds.height())/2f;
    return cornerDp>0?Math.min(max,cornerDp*density):max;}
  @Override protected void onBoundsChange(Rect bounds){
    area.set(0,0,bounds.width(),bounds.height());clip.reset();
    float radius=radius(bounds);clip.addRoundRect(area,radius,radius,Path.Direction.CW);
    if(fallback!=null)fallback.setBounds(0,0,bounds.width(),bounds.height());
    if(lightSurface!=null)lightSurface.setBounds(bounds);
    dirty=true;frameReady=false;
    if(buttonGlass!=null)buttonGlass.invalidate();
  }
  void bindButtonGlass(View view){buttonGlass=view;}
  private void invalidateFrame(){
    invalidateSelf();
    if(buttonGlass!=null)buttonGlass.invalidate();
  }
  void contentChanged(){if(!dark)return;dirty=true;if(alpha!=0 && owner.getVisibility()==View.VISIBLE)invalidateFrame();}
  void refreshEditingFrame(){
    if(!dark)return;
    contentChanged();if(alpha!=0 && owner.getVisibility()==View.VISIBLE)owner.invalidate();
  }
  void refreshAfterResize(){resampleOnResize=true;contentChanged();}
  void setLiveGeometry(boolean value){if(liveGeometry==value)return;liveGeometry=value;tracking=false;contentChanged();}
  void trackPosition(){
    if(!dark || !liveGeometry || alpha==0 || owner.getVisibility()!=View.VISIBLE)return;
    owner.getLocationOnScreen(ownerPosition);source.getLocationOnScreen(sourcePosition);
    current[0]=ownerPosition[0];current[1]=ownerPosition[1];current[2]=owner.getWidth();current[3]=owner.getHeight();
    current[4]=sourcePosition[0]-source.getScrollX();current[5]=sourcePosition[1]-source.getScrollY();
    current[6]=source.getWidth();current[7]=source.getHeight();boolean changed=!tracking;
    for(int i=0;i<current.length;i++){if(tracked[i]!=current[i])changed=true;tracked[i]=current[i];}
    float tx=timelineTranslation(true),ty=timelineTranslation(false);
    boolean moved=!tracking || Float.compare(tx,trackedTranslationX)!=0 || Float.compare(ty,trackedTranslationY)!=0;
    trackedTranslationX=tx;trackedTranslationY=ty;tracking=true;
    if(changed)contentChanged();else if(moved)invalidateFrame();
  }
  @Override public void draw(Canvas canvas){
    Rect bounds=getBounds();int width=bounds.width(),height=bounds.height();
    if(alpha==0 || width<=0 || height<=0)return;
    if(lightSurface!=null){lightSurface.setAlpha(alpha);lightSurface.draw(canvas);return;}
    owner.getLocationOnScreen(ownerPosition);source.getLocationOnScreen(sourcePosition);
    frameTx=timelineTranslation(true);frameTy=timelineTranslation(false);
    frameDx=sourcePosition[0]-ownerPosition[0]-bounds.left-source.getScrollX()+frameTx;
    frameDy=sourcePosition[1]-ownerPosition[1]-bounds.top-source.getScrollY()+frameTy;
    float viewportX=frameDx-frameTx+source.getScrollX(),viewportY=frameDy-frameTy+source.getScrollY();
    frameViewport.set(viewportX,viewportY,viewportX+source.getWidth(),viewportY+source.getHeight());
    frameSoftware=prepareSnapshot(width,height);
    frameReady=true;
    paintFrame(canvas,true);
  }

  /** The button paints the same backdrop without capturing the timeline again. */
  boolean drawCommitted(Canvas canvas){
    if(!frameReady || alpha==0)return false;
    paintFrame(canvas,false);
    return true;
  }

  private void paintFrame(Canvas canvas,boolean allowGpu){
    Rect bounds=getBounds();int width=bounds.width(),height=bounds.height();
    int saved=canvas.save();canvas.translate(bounds.left,bounds.top);
    canvas.clipPath(clip);
    int layer=alpha<255?canvas.saveLayerAlpha(0,0,width,height,alpha):-1;
    boolean rendered=frameSoftware;
    if(rendered){
      paint.setColor(Color.WHITE);
      canvas.drawColor(base);
      int clipped=canvas.save();canvas.clipRect(frameViewport);
      canvas.translate(frameDx-sampleX-sampledPadding*DOWNSAMPLE,frameDy-sampleY-sampledPadding*DOWNSAMPLE);
      canvas.scale(DOWNSAMPLE,DOWNSAMPLE);canvas.drawBitmap(snapshot,0,0,paint);
      canvas.restoreToCount(clipped);
    } else if(allowGpu && Build.VERSION.SDK_INT>=31 && canvas.isHardwareAccelerated() && !gpuDisabled){
      try{if(gpu==null)gpu=new GpuBlur(density);
        ((GpuBlur)gpu).draw(canvas,source,width,height,frameDx-frameTx,frameDy-frameTy,base);rendered=true;
      }catch(RuntimeException unsupported){gpuDisabled=true;gpu=null;}
    }
    if(!rendered && fallback!=null)fallback.draw(canvas);
    paint.setStyle(Paint.Style.FILL);paint.setColor(dark?0x7720242a:0x5a161b20);
    canvas.drawRect(0,0,width,height,paint);
    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1,density));
    paint.setColor(dark?0x70ffffff:0x60616b75);
    float inset=paint.getStrokeWidth()/2;canvas.drawRoundRect(inset,inset,width-inset,height-inset,
        radius(bounds),radius(bounds),paint);paint.setStyle(Paint.Style.FILL);
    if(layer!=-1)canvas.restoreToCount(layer);canvas.restoreToCount(saved);
  }

  private boolean prepareSnapshot(int width,int height){
    int padding=Math.max(1,(int)Math.ceil(72*density/DOWNSAMPLE));
    int needW=Math.max(1,(width+DOWNSAMPLE-1)/DOWNSAMPLE)+2*padding;
    int needH=Math.max(1,(height+DOWNSAMPLE-1)/DOWNSAMPLE)+2*padding;
    long now=SystemClock.uptimeMillis();
    boolean resize=width!=sampledWidth || height!=sampledHeight;
    boolean geometryChanged=resize || Float.compare(frameDx-frameTx,sampledDx-sampledTranslationX)!=0
        || Float.compare(frameDy-frameTy,sampledDy-sampledTranslationY)!=0
        || source.getWidth()!=sampledSourceWidth || source.getHeight()!=sampledSourceHeight;
    float left=sampledPadding*DOWNSAMPLE+sampleX-frameDx,top=sampledPadding*DOWNSAMPLE+sampleY-frameDy;
    int savedWidth=snapshot==null?0:snapshot.getWidth()*DOWNSAMPLE;
    int savedHeight=snapshot==null?0:snapshot.getHeight()*DOWNSAMPLE;
    boolean outside=left<0 || top<0 || left+width>savedWidth || top+height>savedHeight;
    boolean overlaps=snapshot!=null && left<savedWidth && top<savedHeight && left+width>0 && top+height>0;
    if(snapshot==null || outside || resampleOnResize && resize || liveGeometry && (geometryChanged || dirty)
        || dirty && now-sampledAt>=REFRESH_DELAY_MS){
      if(captureSnapshot(width,height,needW,needH,padding,now))return true;
      if(!overlaps)return false;
      // Keep the last frame briefly. Persistent failures use the normal GPU or surface fallback.
      if(captureFailedAt==Long.MIN_VALUE)captureFailedAt=now;
      long remaining=REFRESH_DELAY_MS-(now-captureFailedAt);
      if(remaining<=0)return false;
      scheduleRefresh(remaining);
    } else if(dirty) scheduleRefresh(REFRESH_DELAY_MS-(now-sampledAt));
    return overlaps;
  }

  private void scheduleRefresh(long delay){
    if(refreshScheduled)return;
    refreshScheduled=true;owner.postDelayed(refresh,Math.max(1,delay));
  }

  private boolean captureSnapshot(int width,int height,int needW,int needH,int padding,long now){
    if(captureBitmap==null || needW>captureBitmap.getWidth() || needH>captureBitmap.getHeight()){
      int w=Math.max(captureBitmap==null?0:captureBitmap.getWidth(),((needW+15)/16)*16);
      int h=Math.max(captureBitmap==null?0:captureBitmap.getHeight(),((needH+15)/16)*16);
      if(captureBitmap!=null)captureBitmap.recycle();
      captureBitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
      capture=new Canvas(captureBitmap);pixels=new int[w*h];work=new int[w*h];
    }
    View child=scrollContent(source);
    int offsetX=child==null?0:child.getLeft()-child.getScrollX();
    int offsetY=child==null?0:child.getTop()-child.getScrollY();
    float x=alignedSample(frameDx,offsetX),y=alignedSample(frameDy,offsetY);
    int saved=capture.save();
    try{
      capture.drawColor(base);capture.scale(1f/DOWNSAMPLE,1f/DOWNSAMPLE);
      capture.translate(padding*DOWNSAMPLE,padding*DOWNSAMPLE);
      drawSoftwareSource(capture,source,x,y);
    }catch(IllegalArgumentException | IllegalStateException unsupported){return false;}
    finally{capture.restoreToCount(saved);}
    int w=captureBitmap.getWidth(),h=captureBitmap.getHeight();
    captureBitmap.getPixels(pixels,0,w,0,0,w,h);boxBlur(pixels,work,w,h,2);
    // HWUI may still hold a bitmap recorded by a preceding frame.
    snapshot=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
    sampleX=x;sampleY=y;sampledPadding=padding;sampledAt=now;captureFailedAt=Long.MIN_VALUE;
    dirty=false;resampleOnResize=false;
    sampledDx=frameDx;sampledDy=frameDy;sampledTranslationX=frameTx;sampledTranslationY=frameTy;
    sampledWidth=width;sampledHeight=height;sampledSourceWidth=source.getWidth();sampledSourceHeight=source.getHeight();
    return true;
  }

  private static float alignedSample(float position,int contentOffset){
    return (float)Math.floor((position+contentOffset)/DOWNSAMPLE)*DOWNSAMPLE-contentOffset;
  }

  private static View scrollContent(View source){
    if(!(source instanceof android.widget.ScrollView))return null;
    android.widget.ScrollView scroll=(android.widget.ScrollView)source;
    return scroll.getChildCount()==1?scroll.getChildAt(0):null;
  }
  private float timelineTranslation(boolean horizontal){
    View child=scrollContent(source);
    return child==null?0:horizontal?child.getTranslationX():child.getTranslationY();
  }
  private static void drawSoftwareSource(Canvas canvas,View source,float dx,float dy){
    View child=scrollContent(source);
    if(child!=null){
      canvas.translate(dx+child.getLeft()-child.getScrollX(),dy+child.getTop()-child.getScrollY());child.draw(canvas);
    } else {clipSource(canvas,source,dx,dy);source.draw(canvas);}
  }
  private static void clipSource(Canvas canvas,View source,float dx,float dy){
    float left=dx+source.getScrollX(),top=dy+source.getScrollY();
    canvas.clipRect(left,top,left+source.getWidth(),top+source.getHeight());canvas.translate(dx,dy);
  }
  // Two separable box passes, downsampled sixfold, approximate a smooth Gaussian.
  static void boxBlur(int[] pixels,int[] work,int width,int height,int radius){
    blurPass(pixels,work,width,height,radius,true);blurPass(work,pixels,width,height,radius,false);
  }
  private static void blurPass(int[] input,int[] output,int width,int height,int radius,boolean horizontal){
    int length=horizontal?width:height,lines=horizontal?height:width,stride=horizontal?1:width,n=radius*2+1;
    for(int line=0;line<lines;line++){
      int start=horizontal?line*width:line,a=0,r=0,g=0,b=0;
      for(int k=-radius;k<=radius;k++){
        int color=input[start+Math.max(0,Math.min(length-1,k))*stride];
        a+=Color.alpha(color);r+=Color.red(color);g+=Color.green(color);b+=Color.blue(color);
      }
      for(int p=0;p<length;p++){
        output[start+p*stride]=Color.argb(a/n,r/n,g/n,b/n);
        int old=input[start+Math.max(0,p-radius)*stride],next=input[start+Math.min(length-1,p+radius+1)*stride];
        a+=Color.alpha(next)-Color.alpha(old);r+=Color.red(next)-Color.red(old);
        g+=Color.green(next)-Color.green(old);b+=Color.blue(next)-Color.blue(old);
      }
    }
  }
  void clearSample(){
    snapshot=null;frameReady=false;tracking=false;sampledAt=Long.MIN_VALUE;captureFailedAt=Long.MIN_VALUE;
    resampleOnResize=false;
    owner.removeCallbacks(refresh);refreshScheduled=false;contentChanged();
  }
  void dispose(){
    owner.removeCallbacks(refresh);refreshScheduled=false;frameReady=false;snapshot=null;buttonGlass=null;
    capture=null;if(captureBitmap!=null){captureBitmap.recycle();captureBitmap=null;}
    pixels=null;work=null;gpu=null;
  }
  @Override public void getOutline(Outline outline){Rect b=getBounds();outline.setRoundRect(b,radius(b));}
  @Override public void setAlpha(int value){alpha=value;invalidateSelf();}
  @Override public int getAlpha(){return alpha;}
  @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
  @SuppressWarnings("deprecation") @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}

  @TargetApi(31) private static final class GpuBlur {
    private final android.graphics.RenderNode node=new android.graphics.RenderNode("conversation-glass");
    GpuBlur(float density){float radius=12*density;
      node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(radius,radius,Shader.TileMode.CLAMP));}
    void draw(Canvas target,View source,int width,int height,float dx,float dy,int base){
      node.setPosition(0,0,width,height);Canvas capture=node.beginRecording(width,height);
      capture.drawColor(base);int saved=capture.save();
      try{clipSource(capture,source,dx,dy);source.draw(capture);}
      finally{capture.restoreToCount(saved);node.endRecording();}
      target.drawRenderNode(node);
    }
  }
}
