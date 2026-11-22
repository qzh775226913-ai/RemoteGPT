package app.remotessh;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import java.util.ArrayList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** Places the top controls above the timeline and preserves the reader's position. */
final class ConversationHeaderOverlay implements View.OnLayoutChangeListener {
  final FrameLayout stack;
  final LinearLayout header;
  private final ColorDrawable surface;
  private ConversationGlass resumeSurface;
  private final ArrayList<ConversationGlass> glassSurfaces=new ArrayList<>();
  private final boolean dark;
  private ConversationScrollView scroll;
  private boolean animating;
  private final Runnable settle=this::settlePadding;

  ConversationHeaderOverlay(Context context,boolean dark){
    this.dark=dark;stack=new FrameLayout(context);
    header=new LinearLayout(context);header.setOrientation(LinearLayout.VERTICAL);
    surface=new ColorDrawable(dark?Color.BLACK:Color.rgb(245,246,247));header.setBackground(surface);
    stack.addView(header,new FrameLayout.LayoutParams(-1,ViewGroup.LayoutParams.WRAP_CONTENT));
    header.addOnLayoutChangeListener(this);
  }

  void attach(View viewport,ConversationScrollView scroll){
    this.scroll=scroll;stack.addView(viewport,0,new FrameLayout.LayoutParams(-1,-1));

  }
  ConversationGlass glassSurface(View view){return glassSurface(view,0,null);}
  ConversationGlass glassSurface(View view,float radius,Drawable fallback){
    ConversationGlass glass=new ConversationGlass(view,scroll,dark,radius,fallback);glassSurfaces.add(glass);return glass;
  }
  void bindButtons(View resume,View jump){
    resumeSurface=glassSurface(resume);resume.setBackground(resumeSurface);
    jump.setBackground(glassSurface(jump));
  }
  void contentChanged(){for(ConversationGlass glass:glassSurfaces)glass.contentChanged();}
  void clearGlassSamples(){for(ConversationGlass glass:glassSurfaces)glass.clearSample();}
  int sideSurfaceAlpha(){return 255;}
  void setCompactFraction(float fraction){surface.setAlpha(Math.round(255*(1-fraction)));header.invalidate();}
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
    for(ConversationGlass glass:glassSurfaces)glass.dispose();glassSurfaces.clear();scroll=null;}

}
