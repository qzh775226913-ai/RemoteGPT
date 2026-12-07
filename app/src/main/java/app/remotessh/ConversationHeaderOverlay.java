package app.remotessh;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** Places the top controls above the timeline and preserves the reader's position. */
final class ConversationHeaderOverlay implements View.OnLayoutChangeListener {
  final FrameLayout stack;
  final LinearLayout header;
  private final ColorDrawable surface;
  private ConversationBackdrop backdrop;
  private final boolean dark;
  private ConversationScrollView scroll;
  private boolean animating;
  private final Runnable settle=this::settlePadding;
  private final ViewTreeObserver.OnPreDrawListener glassFrame=this::prepareBackdrop;

  ConversationHeaderOverlay(Context context,boolean dark){
    this.dark=dark;stack=new FrameLayout(context);
    header=new LinearLayout(context);header.setOrientation(LinearLayout.VERTICAL);
    surface=new ColorDrawable(dark?Color.BLACK:Color.rgb(245,246,247));header.setBackground(surface);
    stack.addView(header,new FrameLayout.LayoutParams(-1,ViewGroup.LayoutParams.WRAP_CONTENT));
    header.addOnLayoutChangeListener(this);
  }

  void attach(View viewport,ConversationScrollView scroll){
    this.scroll=scroll;stack.addView(viewport,0,new FrameLayout.LayoutParams(-1,-1));
    if(dark){
      backdrop=new ConversationBackdrop(scroll);
      scroll.setOnTimelineInvalidated(backdrop::contentChanged);
      scroll.getViewTreeObserver().addOnPreDrawListener(glassFrame);
    }
  }
  private boolean prepareBackdrop(){
    scroll.computeScroll();
    backdrop.prepareFrame(scroll.isHardwareAccelerated());
    return true;
  }
  ConversationGlass glassSurface(View view){return glassSurface(view,0,null);}
  ConversationGlass glassSurface(View view,float radius,Drawable fallback){
    return new ConversationGlass(view,backdrop,radius,fallback);
  }
  void bindButtons(View resume,View jump){
    resume.setBackground(glassSurface(resume));
    jump.setBackground(glassSurface(jump));
  }
  void contentChanged(){if(backdrop!=null)backdrop.contentChanged();}
  void clearGlassSamples(){if(backdrop!=null)backdrop.clear();}
  int sideSurfaceAlpha(){return 255;}
  void setCompactFraction(float fraction){surface.setAlpha(Math.round(255*(1-fraction)));header.invalidate();}
  void beginMotion(){animating=true;header.removeCallbacks(settle);}
  void endMotion(){animating=false;scheduleSettle();}
  void shiftAfter(View child,float offset){
    int start=header.indexOfChild(child)+1;
    for(int i=start;i<header.getChildCount();i++)header.getChildAt(i).setTranslationY(offset);
  }
  @Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int oright,int ob){
    if(b-t!=ob-ot && !animating)scheduleSettle();
  }
  private void scheduleSettle(){header.removeCallbacks(settle);header.post(settle);}
  private void settlePadding(){
    if(scroll==null || animating)return;
    if(scroll.interactionActive()){header.postDelayed(settle,64);return;}
    int delta=header.getHeight()-scroll.getPaddingTop();if(delta==0)return;
    boolean following=scroll.isFollowing();
    scroll.setPadding(scroll.getPaddingLeft(),header.getHeight(),scroll.getPaddingRight(),scroll.getPaddingBottom());
    if(following)scroll.pin();else scroll.preserveVisualOffset(delta);
  }
  void dispose(){header.removeCallbacks(settle);header.removeOnLayoutChangeListener(this);
    if(backdrop!=null){
      ViewTreeObserver observer=scroll.getViewTreeObserver();
      if(observer.isAlive())observer.removeOnPreDrawListener(glassFrame);
      scroll.setOnTimelineInvalidated(null);backdrop.dispose();backdrop=null;
    }
    scroll=null;
  }

}
