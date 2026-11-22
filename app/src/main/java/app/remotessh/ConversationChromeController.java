package app.remotessh;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Scroll-direction chrome motion; presentation state never changes the thread draft. */
final class ConversationChromeController {
  private final Activity activity;
  private final LinearLayout header, composer;
  private final EditText input;
  private final TextView prompt;
  private final IconView enlarge;
  private final FrameLayout inputLayer, composerHost;
  private final ConversationGlass composerGlass;
  private final View expandHaze;
  private final android.view.ViewTreeObserver.OnPreDrawListener glassPositionTracker;
  private boolean keyboardVisible;
  private final Runnable resizeInput,endMotion;
  private final java.util.function.IntConsumer beginMotion;
  private boolean compact,composerCompact,large;
  private final ConversationHeaderMotion headerMotion;
  private ValueAnimator headerAnimator, composerAnimator;
  private float headerProgress;
  private final int regularWidth;
  private int composerTargetHeight;

  ConversationChromeController(Activity activity, LinearLayout header, LinearLayout composer,
      EditText input, int foreground, int muted,
      int panel, Runnable resizeInput,java.util.function.IntConsumer beginMotion,Runnable endMotion,
      ConversationHeaderMotion headerMotion) {
    this.activity=activity;this.header=header;this.composer=composer;this.input=input;
    this.resizeInput=resizeInput;this.beginMotion=beginMotion;this.endMotion=endMotion;this.headerMotion=headerMotion;
    LinearLayout parent=(LinearLayout)composer.getParent();
    int index=parent.indexOfChild(composer);
    LinearLayout.LayoutParams hostParams=(LinearLayout.LayoutParams)composer.getLayoutParams();
    regularWidth=hostParams.width;
    parent.removeView(composer);
    composerHost=new FrameLayout(activity);
    composerGlass=headerMotion.composerSurface(composerHost,ComposerSurface.create(activity,panel));
    composerHost.setBackground(composerGlass);
    composerHost.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,oright,ob)->composerGlass.contentChanged());
    composerHost.setClipToOutline(true);
    parent.addView(composerHost,index,hostParams);
    glassPositionTracker=()->{composerGlass.trackPosition();return true;};
    composerHost.getViewTreeObserver().addOnPreDrawListener(glassPositionTracker);
    composer.setBackgroundColor(Color.TRANSPARENT);
    composerHost.addView(composer,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL));
    prompt=new TextView(activity);
    prompt.setText("");prompt.setTextColor(muted);
    prompt.setTextSize(14);prompt.setGravity(Gravity.CENTER_VERTICAL);
    prompt.setPadding(dp(18),0,dp(18),0);
    prompt.setVisibility(View.GONE);
    prompt.setContentDescription(UiText.get(R.string.ui_expand_composer));
    prompt.setOnClickListener(v->{setCompact(false);input.requestFocus();});
    composerHost.addView(prompt,new FrameLayout.LayoutParams(-1,-1));
    int inputIndex=composer.indexOfChild(input);
    composer.removeView(input);
    inputLayer=new FrameLayout(activity){
      @Override protected void onMeasure(int widthSpec,int heightSpec){
        super.onMeasure(widthSpec,heightSpec);
        setMeasuredDimension(getMeasuredWidth(),input.getMeasuredHeight());
      }
    };
    inputLayer.addView(input,new FrameLayout.LayoutParams(-1,-2));
    boolean light=Color.red(panel)+Color.green(panel)+Color.blue(panel)>=384;
    if(light){
      expandHaze=new View(activity);int hazeColor=panel&0x00ffffff;
      GradientDrawable haze=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
          new int[]{Color.TRANSPARENT,185<<24|hazeColor,225<<24|hazeColor});
      haze.setCornerRadius(dp(18));expandHaze.setBackground(haze);
    } else expandHaze=new ComposerButtonGlass(activity,composerHost,input,composerGlass);
    FrameLayout.LayoutParams glassParams=new FrameLayout.LayoutParams(dp(40),dp(36),Gravity.TOP|Gravity.END);
    glassParams.topMargin=dp(2);glassParams.rightMargin=dp(2);
    inputLayer.addView(expandHaze,glassParams);
    enlarge=new IconView(activity,"expand",foreground);
    enlarge.setContentDescription(UiText.get(R.string.ui_expand_composer));
    enlarge.setOnClickListener(v->{large=!large;enlarge.icon=large?"collapse":"expand";
      enlarge.setContentDescription(UiText.get(large?R.string.ui_collapse_composer:R.string.ui_expand_composer));
      composerGlass.refreshAfterResize();enlarge.invalidate();resizeInput.run();});
    FrameLayout.LayoutParams expandParams=new FrameLayout.LayoutParams(dp(40),dp(36),Gravity.TOP|Gravity.END);
    expandParams.topMargin=dp(2);expandParams.rightMargin=dp(2);
    inputLayer.addView(enlarge,expandParams);
    composer.addView(inputLayer,inputIndex,new LinearLayout.LayoutParams(-1,-2));
    composer.setPadding(dp(4),dp(3),dp(4),dp(4));
  }

  boolean large() {return large;}
  boolean legacyKeyboardVisible(){
    android.graphics.Rect frame=new android.graphics.Rect();
    activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(frame);
    if(frame.height()<=0)return input.hasFocus();
    return activity.getResources().getDisplayMetrics().heightPixels-frame.height()>dp(120);
  }
  void restore() {large=false;enlarge.icon="expand";
    enlarge.setContentDescription(UiText.get(R.string.ui_expand_composer));enlarge.invalidate();resizeInput.run();
    if(compact || composerCompact)setCompact(false);}

  void dispose(){
    android.view.ViewTreeObserver observer=composerHost.getViewTreeObserver();
    if(observer.isAlive())observer.removeOnPreDrawListener(glassPositionTracker);
    if(headerAnimator!=null){ValueAnimator old=headerAnimator;headerAnimator=null;old.cancel();}
    if(composerAnimator!=null){ValueAnimator old=composerAnimator;composerAnimator=null;old.cancel();}
  }

  void onScroll(int y,int oldY,boolean userScroll,boolean atLatest,boolean home) {
    if(!userScroll || editingWithKeyboard())return;
    if(y==oldY)return;
    setCompact(!atLatest,home);
  }

  void keepComposerOpen(){
    if(composerCompact){composerCompact=false;refreshEditingSurface();animateComposer(false);}
  }

  void setCompact(boolean value) {setCompact(value,false);}
  private void setCompact(boolean value,boolean home) {
    if(compact!=value){compact=value;animateHeader(value);headerMotion.setCompact(value);}
    boolean shrinkComposer=value && !home;
    if(composerCompact!=shrinkComposer){composerCompact=shrinkComposer;refreshEditingSurface();animateComposer(shrinkComposer);}
  }

  void updateEditing(boolean visible){keyboardVisible=visible;refreshEditingSurface();}
  private void refreshEditingSurface(){
    boolean editing=!composerCompact && (keyboardVisible || input.hasFocus());
    composerGlass.setLiveGeometry(editing);
    if(!(expandHaze instanceof ComposerButtonGlass))expandHaze.setVisibility(editing?View.INVISIBLE:View.VISIBLE);
    expandHaze.invalidate();
    if(editing)composerGlass.refreshEditingFrame();
  }

  void contentChanged() {
    if(!composerCompact && composerAnimator!=null && composerAnimator.isRunning() &&
        measureContent(normalWidth())!=composerTargetHeight)animateComposer(false);
  }

  private void animateHeader(boolean hide) {
    if(headerAnimator!=null){ValueAnimator old=headerAnimator;headerAnimator=null;old.cancel();}
    headerMotion.beginDetails();
    if(header.getVisibility()==View.GONE)header.setVisibility(View.VISIBLE);
    int width=header.getWidth();
    if(width<=0 && header.getParent() instanceof View)width=((View)header.getParent()).getWidth();
    header.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1,width),View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
    int height=header.getMeasuredHeight();float from=headerProgress,to=hide?1:0;
    header.setPivotY(0);
    headerAnimator=ValueAnimator.ofFloat(from,to);headerAnimator.setDuration(Math.round(260*Math.abs(to-from)));
    headerAnimator.setInterpolator(new android.view.animation.PathInterpolator(.22f,0f,.2f,1f));
    headerAnimator.addUpdateListener(a->{headerProgress=(float)a.getAnimatedValue();
      header.setScaleY(1-headerProgress);header.setAlpha(1-headerProgress);
      headerMotion.shiftAfter(header,-height*headerProgress);});
    headerAnimator.addListener(new android.animation.AnimatorListenerAdapter(){
      @Override public void onAnimationEnd(android.animation.Animator a){
        if(headerAnimator!=a)return;
        headerAnimator=null;header.setVisibility(hide?View.GONE:View.VISIBLE);
        header.setScaleY(1);header.setAlpha(1);headerMotion.shiftAfter(header,0);headerMotion.endDetails();
      }
    });headerAnimator.start();
  }

  private void animateComposer(boolean hide) {
    if(composerAnimator!=null){ValueAnimator old=composerAnimator;composerAnimator=null;old.cancel();}
    int from=currentHeight(composerHost),fromWidth=currentWidth(composerHost);
    float fromNormal=composer.getVisibility()==View.GONE?0:composer.getAlpha();
    float fromPrompt=prompt.getVisibility()==View.GONE?0:prompt.getAlpha();
    int fullWidth=normalWidth();
    LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)composerHost.getLayoutParams();
    FrameLayout.LayoutParams contentParams=(FrameLayout.LayoutParams)composer.getLayoutParams();
    contentParams.width=fullWidth;composer.setLayoutParams(contentParams);
    composer.setVisibility(View.VISIBLE);
    composerTargetHeight=measureContent(fullWidth);
    contentParams.height=composerTargetHeight;composer.setLayoutParams(contentParams);
    int to=hide?dp(48):composerTargetHeight;
    int targetWidth=hide?Math.min(dp(206),fullWidth):fullWidth;
    beginMotion.accept(to-from);
    prompt.setText(UiText.get(R.string.ui_send_message));prompt.setVisibility(View.VISIBLE);
    lp.height=from;lp.width=fromWidth;composerHost.setLayoutParams(lp);
    composer.setAlpha(fromNormal);prompt.setAlpha(fromPrompt);
    composerAnimator=ValueAnimator.ofFloat(0,1);composerAnimator.setDuration(260);
    composerAnimator.setInterpolator(new android.view.animation.PathInterpolator(.22f,0f,.2f,1f));
    composerAnimator.addUpdateListener(a->{float fraction=a.getAnimatedFraction();
      lp.height=from+Math.round((to-from)*fraction);
      lp.width=fromWidth+Math.round((targetWidth-fromWidth)*a.getAnimatedFraction());
      composerHost.setLayoutParams(lp);
      prompt.setAlpha(fromPrompt+((hide?1:0)-fromPrompt)*fraction);
      composer.setAlpha(fromNormal+((hide?0:1)-fromNormal)*fraction);});
    composerAnimator.addListener(new android.animation.AnimatorListenerAdapter(){
      @Override public void onAnimationEnd(android.animation.Animator a){
        if(composerAnimator!=a)return;
        if(hide){composer.setVisibility(View.GONE);composer.setAlpha(1);lp.width=targetWidth;lp.height=dp(48);}
        else {prompt.setVisibility(View.GONE);prompt.setText("");composer.setAlpha(1);
          contentParams.width=ViewGroup.LayoutParams.MATCH_PARENT;contentParams.height=ViewGroup.LayoutParams.WRAP_CONTENT;
          composer.setLayoutParams(contentParams);
          lp.width=regularWidth;lp.height=ViewGroup.LayoutParams.WRAP_CONTENT;}
        lp.gravity=Gravity.CENTER_HORIZONTAL;composerHost.setLayoutParams(lp);
        endMotion.run();
      }
    });composerAnimator.start();
  }

  private boolean editingWithKeyboard(){
    if(!input.hasFocus() || android.os.Build.VERSION.SDK_INT<30)return false;
    WindowInsets insets=activity.getWindow().getDecorView().getRootWindowInsets();
    return insets!=null && insets.isVisible(WindowInsets.Type.ime());
  }
  private int currentHeight(View view){int value=view.getLayoutParams().height;return value>0?value:view.getHeight();}
  private int currentWidth(View view){int value=view.getLayoutParams().width;return value>0?value:view.getWidth();}
  private int measureContent(int width){composer.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));return composer.getMeasuredHeight();}
  private int normalWidth(){View parent=(View)composerHost.getParent();
    int width=parent.getWidth()-parent.getPaddingLeft()-parent.getPaddingRight();
    if(width<=0)width=activity.getResources().getDisplayMetrics().widthPixels-dp(36);
    return Math.max(1,regularWidth>0?Math.min(regularWidth,width):width);}
  private int dp(float value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
}
