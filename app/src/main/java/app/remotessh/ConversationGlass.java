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
  private final View owner,source;
  private final boolean dark;
  private final int base;
  private final float density,cornerDp;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final Path clip=new Path();
  private final RectF area=new RectF();
  private final Drawable fallback,lightSurface;
  private final int[] sourcePosition=new int[2],ownerPosition=new int[2];
  private Bitmap snapshot;
  private int alpha=255,snapshotWidth,snapshotHeight,sampledPadding;
  private long sampledAt=Long.MIN_VALUE;
  private boolean dirty=true,refreshScheduled,gpuDisabled,tracking,liveGeometry;
  private float sampledDx=Float.NaN,sampledDy=Float.NaN;
  private float sampledTranslationX,sampledTranslationY,trackedTranslationX,trackedTranslationY;
  private int sampledWidth,sampledHeight,sampledSourceWidth,sampledSourceHeight;
  private final int[] tracked=new int[8],current=new int[8];
  private final Runnable refresh=()->{refreshScheduled=false;invalidateSelf();};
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
    dirty=true;
  }
  void contentChanged(){if(!dark)return;dirty=true;if(alpha!=0 && owner.getVisibility()==View.VISIBLE)invalidateSelf();}
  void refreshEditingFrame(){
    if(!dark)return;
    contentChanged();if(alpha!=0 && owner.getVisibility()==View.VISIBLE)owner.invalidate();
  }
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
    if(changed)contentChanged();else if(moved)invalidateSelf();
  }
  @Override public void draw(Canvas canvas){
    Rect bounds=getBounds();int width=bounds.width(),height=bounds.height();
    if(alpha==0 || width<=0 || height<=0)return;
    if(lightSurface!=null){lightSurface.setAlpha(alpha);lightSurface.draw(canvas);return;}
    owner.getLocationOnScreen(ownerPosition);source.getLocationOnScreen(sourcePosition);
    float tx=timelineTranslation(true),ty=timelineTranslation(false);
    float dx=sourcePosition[0]-ownerPosition[0]-bounds.left-source.getScrollX()+tx;
    float dy=sourcePosition[1]-ownerPosition[1]-bounds.top-source.getScrollY()+ty;
    int saved=canvas.save();canvas.translate(bounds.left,bounds.top);
    canvas.clipPath(clip);
    int layer=alpha<255?canvas.saveLayerAlpha(0,0,width,height,alpha):-1;
    boolean rendered=drawSoftware(canvas,width,height,dx,dy,tx,ty);
    if(!rendered && Build.VERSION.SDK_INT>=31 && canvas.isHardwareAccelerated() && !gpuDisabled){
      try{if(gpu==null)gpu=new GpuBlur(density);
        ((GpuBlur)gpu).draw(canvas,source,width,height,dx-tx,dy-ty,base);rendered=true;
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
  private boolean drawSoftware(Canvas canvas,int width,int height,float dx,float dy,float tx,float ty){
    int padding=Math.max(1,(int)Math.ceil(72*density/DOWNSAMPLE));
    int needW=Math.max(1,(width+DOWNSAMPLE-1)/DOWNSAMPLE)+2*padding;
    int needH=Math.max(1,(height+DOWNSAMPLE-1)/DOWNSAMPLE)+2*padding;
    long now=SystemClock.uptimeMillis();
    boolean grow=snapshot==null || needW>snapshotWidth || needH>snapshotHeight;
    boolean geometryChanged=Float.compare(dx-tx,sampledDx-sampledTranslationX)!=0 || Float.compare(dy-ty,sampledDy-sampledTranslationY)!=0 ||
        width!=sampledWidth || height!=sampledHeight || source.getWidth()!=sampledSourceWidth || source.getHeight()!=sampledSourceHeight;
    float shiftX=dx-sampledDx,shiftY=dy-sampledDy;
    float left=sampledPadding*DOWNSAMPLE-shiftX,top=sampledPadding*DOWNSAMPLE-shiftY;
    boolean outside=left<0 || top<0 || left+width>snapshotWidth*DOWNSAMPLE || top+height>snapshotHeight*DOWNSAMPLE;
    if(grow || sampledAt==Long.MIN_VALUE || outside || liveGeometry && (geometryChanged || dirty) || dirty && now-sampledAt>=80){
      if(grow){
        int w=Math.max(snapshotWidth,((needW+15)/16)*16),h=Math.max(snapshotHeight,((needH+15)/16)*16);
        if(snapshot!=null)snapshot.recycle();snapshot=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        snapshotWidth=w;snapshotHeight=h;pixels=new int[w*h];work=new int[w*h];
      }
      int w=snapshotWidth,h=snapshotHeight;
      Canvas capture=new Canvas(snapshot);capture.drawColor(base);capture.scale(1f/DOWNSAMPLE,1f/DOWNSAMPLE);
      capture.translate(padding*DOWNSAMPLE,padding*DOWNSAMPLE);
      try{drawSoftwareSource(capture,source,dx,dy);}catch(IllegalArgumentException | IllegalStateException unsupported){return false;}
      snapshot.getPixels(pixels,0,w,0,0,w,h);boxBlur(pixels,work,w,h,2);
      snapshot.setPixels(pixels,0,w,0,0,w,h);sampledAt=now;dirty=false;
      sampledDx=dx;sampledDy=dy;sampledTranslationX=tx;sampledTranslationY=ty;sampledWidth=width;sampledHeight=height;
      sampledSourceWidth=source.getWidth();sampledSourceHeight=source.getHeight();sampledPadding=padding;
    } else if(dirty && !refreshScheduled){refreshScheduled=true;owner.postDelayed(refresh,Math.max(1,80-(now-sampledAt)));}
    paint.setColor(Color.WHITE);paint.setAlpha(255);
    canvas.drawColor(base);int saved=canvas.save();
    float viewportX=dx-tx+source.getScrollX(),viewportY=dy-ty+source.getScrollY();
    canvas.clipRect(viewportX,viewportY,viewportX+source.getWidth(),viewportY+source.getHeight());
    canvas.translate(dx-sampledDx-sampledPadding*DOWNSAMPLE,dy-sampledDy-sampledPadding*DOWNSAMPLE);
    canvas.scale(DOWNSAMPLE,DOWNSAMPLE);canvas.drawBitmap(snapshot,0,0,paint);canvas.restoreToCount(saved);return true;
  }
  private float timelineTranslation(boolean horizontal){
    if(!(source instanceof android.widget.ScrollView) || ((android.widget.ScrollView)source).getChildCount()!=1)return 0;
    View child=((android.widget.ScrollView)source).getChildAt(0);
    return horizontal?child.getTranslationX():child.getTranslationY();
  }
  private static void drawSoftwareSource(Canvas canvas,View source,float dx,float dy){
    if(source instanceof android.widget.ScrollView && ((android.widget.ScrollView)source).getChildCount()==1){
      View child=((android.widget.ScrollView)source).getChildAt(0);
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
  void dispose(){owner.removeCallbacks(refresh);refreshScheduled=false;if(snapshot!=null){snapshot.recycle();snapshot=null;}pixels=null;work=null;gpu=null;}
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
