package app.remotessh;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** Places the top controls above the timeline and preserves the reader's position. */
final class ConversationHeaderOverlay implements View.OnLayoutChangeListener {
  final FrameLayout stack;
  final LinearLayout header;
  private ConversationGlass surface,resumeSurface,jumpSurface;
  private final boolean dark;
  private ConversationScrollView scroll;
  private boolean animating;
  private final Runnable settle=this::settlePadding;

  ConversationHeaderOverlay(Context context,boolean dark){
    this.dark=dark;stack=new FrameLayout(context);
    header=new LinearLayout(context);header.setOrientation(LinearLayout.VERTICAL);
    stack.addView(header,new FrameLayout.LayoutParams(-1,ViewGroup.LayoutParams.WRAP_CONTENT));
    header.addOnLayoutChangeListener(this);
  }

  void attach(View viewport,ConversationScrollView scroll){
    this.scroll=scroll;stack.addView(viewport,0,new FrameLayout.LayoutParams(-1,-1));
    surface=new ConversationGlass(header,scroll,true,dark);header.setBackground(surface);
  }
  void bindButtons(View resume,View jump){
    resumeSurface=new ConversationGlass(resume,scroll,false,dark);resume.setBackground(resumeSurface);
    jumpSurface=new ConversationGlass(jump,scroll,false,dark);jump.setBackground(jumpSurface);
  }
  void contentChanged(){
    if(surface!=null)surface.contentChanged();if(resumeSurface!=null)resumeSurface.contentChanged();
    if(jumpSurface!=null)jumpSurface.contentChanged();
  }
  void setCompactFraction(float fraction){if(surface!=null)surface.setAlpha(Math.round(255*(1-fraction)));header.invalidate();}
  void beginMotion(){animating=true;header.removeCallbacks(settle);}
  void endMotion(){animating=false;scheduleSettle();}
  void shiftAfter(View child,float offset){
    int start=header.indexOfChild(child)+1;
    for(int i=start;i<header.getChildCount();i++)header.getChildAt(i).setTranslationY(offset);
    if(resumeSurface!=null)resumeSurface.contentChanged();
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
    if(surface!=null)surface.dispose();if(resumeSurface!=null)resumeSurface.dispose();if(jumpSurface!=null)jumpSurface.dispose();scroll=null;}

}
