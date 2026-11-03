package app.remotessh;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** Places the top controls above the timeline and preserves the reader's position. */
final class ConversationHeaderOverlay implements View.OnLayoutChangeListener {
  final FrameLayout stack;
  final LinearLayout header;
  private final GradientDrawable surface;
  private ConversationScrollView scroll;
  private boolean animating;
  private final Runnable settle=this::settlePadding;

  ConversationHeaderOverlay(Context context,boolean dark){
    stack=new FrameLayout(context);
    header=new LinearLayout(context);header.setOrientation(LinearLayout.VERTICAL);
    int tint=dark?0xCF282B30:0xDCE7EAEE;
    int mid=dark?0xA025282D:0xB5E7EAEE;
    surface=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{tint,mid,Color.TRANSPARENT});
    surface.setDither(true);header.setBackground(surface);
    stack.addView(header,new FrameLayout.LayoutParams(-1,ViewGroup.LayoutParams.WRAP_CONTENT));
    header.addOnLayoutChangeListener(this);
  }

  void attach(View viewport,ConversationScrollView scroll){
    this.scroll=scroll;stack.addView(viewport,0,new FrameLayout.LayoutParams(-1,-1));
  }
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
  void dispose(){header.removeCallbacks(settle);header.removeOnLayoutChangeListener(this);scroll=null;}

  static GradientDrawable glassButton(Context context,boolean dark){
    float density=context.getResources().getDisplayMetrics().density;
    GradientDrawable shape=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        dark?new int[]{0xC04C5158,0xA02B3036}:new int[]{0xD5FFFFFF,0xBDD5DCE4});
    shape.setCornerRadius(28*density);
    shape.setStroke(Math.max(1,Math.round(density)),dark?0x4DFFFFFF:0xA6FFFFFF);
    return shape;
  }
}
