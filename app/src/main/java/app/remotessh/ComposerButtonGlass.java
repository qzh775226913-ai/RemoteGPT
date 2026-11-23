package app.remotessh;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Blurs the composited input text and its glass backdrop behind the expand button. */
final class ComposerButtonGlass extends View {
  private static final int DOWNSAMPLE=4;
  private final View host,input;
  private final ConversationGlass backdrop;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final RectF area=new RectF();
  private final Matrix local=new Matrix(),fromRoot=new Matrix();
  private Bitmap image;
  private Canvas capture;
  private int[] pixels,work,coverage;

  ComposerButtonGlass(Context context,View host,View input,ConversationGlass backdrop){
    super(context);this.host=host;this.input=input;this.backdrop=backdrop;setWillNotDraw(false);
    backdrop.bindButtonGlass(this);
  }
  @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
    area.set(0,0,w,h);release();
  }
  private void allocate(int w,int h){
    image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);capture=new Canvas(image);pixels=new int[w*h];work=new int[w*h];coverage=new int[w*h];
    float radius=Math.min(getWidth(),getHeight())/2f,cx=getWidth()/2f,cy=getHeight()/2f;
    for(int y=0;y<h;y++)for(int x=0;x<w;x++){
      float dx=(x+.5f)*getWidth()/w-cx,dy=(y+.5f)*getHeight()/h-cy;
      float t=Math.max(0,Math.min(1,(1-(dx*dx+dy*dy)/(radius*radius))/.75f));
      coverage[y*w+x]=Math.round(255*t*t*(3-2*t));
    }
  }
  @Override protected void onDraw(Canvas canvas){
    int w=Math.max(1,(getWidth()+DOWNSAMPLE-1)/DOWNSAMPLE),h=Math.max(1,(getHeight()+DOWNSAMPLE-1)/DOWNSAMPLE);
    if(image==null)allocate(w,h);
    int captureSave=capture.save();capture.drawColor(Color.BLACK);capture.scale(1f/DOWNSAMPLE,1f/DOWNSAMPLE);
    ConversationBackdrop.toRoot(this,local);
    if(!local.invert(fromRoot)){capture.restoreToCount(captureSave);return;}
    int save=capture.save();
    ConversationBackdrop.toRoot(host,local);
    capture.concat(fromRoot);capture.concat(local);
    backdrop.draw(capture);capture.restoreToCount(save);
    save=capture.save();
    ConversationBackdrop.toRoot(input,local);
    capture.concat(fromRoot);capture.concat(local);
    capture.clipRect(0,0,input.getWidth(),input.getHeight());
    capture.translate(-input.getScrollX(),-input.getScrollY());
    try{input.draw(capture);}catch(IllegalArgumentException | IllegalStateException unsupported){/* Keep the blurred backdrop. */}
    finally{capture.restoreToCount(save);}
    capture.restoreToCount(captureSave);
    image.getPixels(pixels,0,w,0,0,w,h);ConversationBackdrop.boxBlur(pixels,work,w,h,2);
    for(int i=0;i<pixels.length;i++)pixels[i]=pixels[i]&0x00ffffff | coverage[i]<<24;
    canvas.drawBitmap(Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888),null,area,paint);
  }
  void release(){capture=null;if(image!=null){image.recycle();image=null;}pixels=null;work=null;coverage=null;}
  @Override protected void onDetachedFromWindow(){release();super.onDetachedFromWindow();}
}
