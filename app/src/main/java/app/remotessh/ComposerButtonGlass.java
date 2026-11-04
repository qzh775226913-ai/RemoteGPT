package app.remotessh;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Blurs the composited input text and its glass backdrop behind the expand button. */
final class ComposerButtonGlass extends View {
  private static final int DOWNSAMPLE=4;
  private final View host,input;
  private final ConversationGlass backdrop;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final Path clip=new Path();
  private final RectF area=new RectF();
  private final int[] hostPosition=new int[2],inputPosition=new int[2],position=new int[2];
  private Bitmap image;
  private Canvas capture;
  private int[] pixels,work;

  ComposerButtonGlass(Context context,View host,View input,ConversationGlass backdrop){
    super(context);this.host=host;this.input=input;this.backdrop=backdrop;setWillNotDraw(false);
  }
  @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
    area.set(0,0,w,h);clip.reset();float r=Math.min(w,h)/2f;clip.addRoundRect(area,r,r,Path.Direction.CW);
    release();
  }
  private void allocate(int w,int h){
    image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);capture=new Canvas(image);pixels=new int[w*h];work=new int[w*h];
  }
  @Override protected void onDraw(Canvas canvas){
    int w=Math.max(1,(getWidth()+DOWNSAMPLE-1)/DOWNSAMPLE),h=Math.max(1,(getHeight()+DOWNSAMPLE-1)/DOWNSAMPLE);
    if(image==null)allocate(w,h);
    int captureSave=capture.save();capture.drawColor(Color.BLACK);capture.scale(1f/DOWNSAMPLE,1f/DOWNSAMPLE);
    getLocationOnScreen(position);host.getLocationOnScreen(hostPosition);input.getLocationOnScreen(inputPosition);
    int save=capture.save();capture.translate(hostPosition[0]-position[0],hostPosition[1]-position[1]);backdrop.draw(capture);capture.restoreToCount(save);
    save=capture.save();capture.translate(inputPosition[0]-position[0]-input.getScrollX(),inputPosition[1]-position[1]-input.getScrollY());
    try{input.draw(capture);}catch(IllegalArgumentException | IllegalStateException unsupported){/* Keep the blurred backdrop. */}
    finally{capture.restoreToCount(save);}
    capture.restoreToCount(captureSave);
    image.getPixels(pixels,0,w,0,0,w,h);ConversationGlass.boxBlur(pixels,work,w,h,2);image.setPixels(pixels,0,w,0,0,w,h);
    save=canvas.save();canvas.clipPath(clip);paint.setColor(Color.WHITE);
    canvas.drawBitmap(image,null,area,paint);
    paint.setColor(0x3320242a);canvas.drawRect(0,0,getWidth(),getHeight(),paint);canvas.restoreToCount(save);
  }
  void release(){capture=null;if(image!=null){image.recycle();image=null;}pixels=null;work=null;}
  @Override protected void onDetachedFromWindow(){release();super.onDetachedFromWindow();}
}
