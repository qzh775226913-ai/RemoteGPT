package app.remotessh;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/** Transforms the title and activity indicator into the compact status control. */
final class ConversationHeaderMotion {
  private final View heading, indicator, left, right;
  private final StatusBubble bubble;
  private final Drawable leftSurface, rightSurface;
  private final ConversationHeaderOverlay overlay;
  private final int[] origin=new int[2], target=new int[2];
  private ValueAnimator motion;
  private float progress;
  private boolean compactTarget;

  ConversationHeaderMotion(FrameLayout host, View heading, View indicator, View left, View right,
      int foreground, ConversationHeaderOverlay overlay, Runnable expand) {
    this.heading=heading;this.indicator=indicator;this.left=left;this.right=right;this.overlay=overlay;
    bubble=new StatusBubble(host.getContext(),foreground,this::refreshBubble);
    bubble.setBackground(overlay.glassSurface(bubble));
    bubble.setOnClickListener(v->expand.run());
    TapGesture.cancelDragClicks(bubble);
    bubble.setVisibility(View.INVISIBLE);
    host.addView(bubble,new FrameLayout.LayoutParams(dp(host,44),dp(host,44),Gravity.CENTER));
    leftSurface=overlay.glassSurface(left);
    rightSurface=overlay.glassSurface(right);
    int inset=dp(host,4);
    left.setBackground(new LayerDrawable(new Drawable[]{new InsetDrawable(leftSurface,inset),background(left)}));
    right.setBackground(new LayerDrawable(new Drawable[]{new InsetDrawable(rightSurface,inset),background(right)}));
    leftSurface.setAlpha(0);rightSurface.setAlpha(0);
  }

  private static Drawable background(View view){return view.getBackground()==null?new ColorDrawable(android.graphics.Color.TRANSPARENT):view.getBackground();}
  ConversationGlass composerSurface(View view,Drawable fallback){return overlay.glassSurface(view,26,fallback);}
  void beginDetails(){overlay.beginMotion();}
  void endDetails(){overlay.endMotion();}
  void shiftAfter(View child,float offset){overlay.shiftAfter(child,offset);}
  void reset() {bubble.reset();}
  void setRunning(boolean running,boolean reliable) {if(!reliable)bubble.reset();bubble.setRunning(running);}
  void setCompact(boolean compact) {
    if(motion!=null){ValueAnimator old=motion;motion=null;old.cancel();}
    float from=progress,to=compact?1:0;
    compactTarget=compact;refreshBubble();
    motion=ValueAnimator.ofFloat(from,to);motion.setDuration(Math.round(300*Math.abs(to-from)));
    motion.setInterpolator(new PathInterpolator(.22f,0f,.2f,1f));
    motion.addUpdateListener(a->apply((float)a.getAnimatedValue()));
    motion.addListener(new android.animation.AnimatorListenerAdapter(){
      @Override public void onAnimationEnd(android.animation.Animator a){
        if(motion!=a)return;
        motion=null;refreshBubble();
      }
    });motion.start();
  }
  private void apply(float value) {
    progress=value;overlay.setCompactFraction(value);
    heading.setAlpha(1-value);heading.setScaleX(1-.12f*value);heading.setScaleY(1-.12f*value);
    heading.setClickable(value<.8f);heading.setImportantForAccessibility(value>.8f?
        View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    indicator.getLocationOnScreen(origin);bubble.getLocationOnScreen(target);
    float distance=target[0]+bubble.getWidth()/2f-origin[0]-indicator.getWidth()/2f+indicator.getTranslationX();
    indicator.setAlpha(1-value);indicator.setTranslationX(distance*value);
    indicator.setScaleX(1-.3f*value);indicator.setScaleY(1-.3f*value);
    bubble.setScaleX(.72f+.28f*value);bubble.setScaleY(.72f+.28f*value);refreshBubble();
    int sideAlpha=Math.round(value*overlay.sideSurfaceAlpha());
    leftSurface.setAlpha(sideAlpha);rightSurface.setAlpha(sideAlpha);
    left.invalidate();right.invalidate();
  }
  private void refreshBubble(){
    boolean show=bubble.available() && (compactTarget || progress>0);
    bubble.setVisibility(show?View.VISIBLE:View.INVISIBLE);
    bubble.setAlpha(progress*bubble.presence());
    bubble.setClickable(show && progress>.8f && bubble.presence()>.8f);
  }
  void dispose(){if(motion!=null){ValueAnimator old=motion;motion=null;old.cancel();}bubble.dispose();}
  private static int dp(View view,float n){return Math.round(n*view.getResources().getDisplayMetrics().density);}

  private static final class StatusBubble extends View {
    private static final long COMPLETE_HOLD_MS=3000;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path check=new Path(),segment=new Path();
    private final PathMeasure measure=new PathMeasure();
    private final Runnable changed,expire=this::fadeOut;
    private boolean running,initialized,completed;
    private float completion=1,presence=1;
    private ValueAnimator transition,fade;
    StatusBubble(Context context,int color,Runnable changed){super(context);this.changed=changed;
      paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeWidth(dp(this,2));
      setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);}
    boolean available(){return running || completed;}
    float presence(){return presence;}
    private void cancelMotion(){
      removeCallbacks(expire);
      if(transition!=null){ValueAnimator old=transition;transition=null;old.cancel();}
      if(fade!=null){ValueAnimator old=fade;fade=null;old.cancel();}
    }
    void reset(){cancelMotion();initialized=false;running=false;completed=false;presence=1;changed.run();}
    void setRunning(boolean value){
      if(initialized && running==value)return;
      boolean finished=initialized && running && !value;
      boolean animate=finished && getVisibility()==View.VISIBLE;
      cancelMotion();presence=1;
      if(value)completed=false;else if(finished)completed=true;
      initialized=true;running=value;
      setContentDescription(UiText.get(value?R.string.ui_the_current_conversation_is_running:
          completed?R.string.ui_task_completed:R.string.ui_conversation_information));
      completion=value || !completed?0:1;
      if(animate){transition=ValueAnimator.ofFloat(0,1);transition.setDuration(420);
        transition.setInterpolator(new PathInterpolator(.22f,0f,.2f,1f));
        transition.addUpdateListener(a->{completion=(float)a.getAnimatedValue();invalidate();});
        transition.addListener(new android.animation.AnimatorListenerAdapter(){
          @Override public void onAnimationEnd(android.animation.Animator a){
            if(transition!=a)return;transition=null;if(completed && !running)postDelayed(expire,COMPLETE_HOLD_MS);
          }
        });transition.start();}
      else if(finished)postDelayed(expire,COMPLETE_HOLD_MS);
      changed.run();invalidate();
    }
    private void fadeOut(){
      if(!completed || running)return;
      fade=ValueAnimator.ofFloat(presence,0);fade.setDuration(220);
      fade.setInterpolator(new PathInterpolator(.22f,0f,.2f,1f));
      fade.addUpdateListener(a->{presence=(float)a.getAnimatedValue();changed.run();});
      fade.addListener(new android.animation.AnimatorListenerAdapter(){
        @Override public void onAnimationEnd(android.animation.Animator a){
          if(fade!=a)return;fade=null;completed=false;presence=1;changed.run();
        }
      });fade.start();
    }
    @Override protected void onDraw(Canvas canvas){
      super.onDraw(canvas);float cx=getWidth()/2f,cy=getHeight()/2f,r=dp(this,9);
      if((running || completed) && completion<1){paint.setAlpha(Math.round(255*(1-completion)));
        float angle=(SystemClock.uptimeMillis()%1000)*.36f;
        canvas.drawArc(cx-r,cy-r,cx+r,cy+r,angle,265*(1-.55f*completion),false,paint);}
      if(completion>0 && completed){paint.setAlpha(255);check.reset();check.moveTo(cx-r*.62f,cy);
        check.lineTo(cx-r*.15f,cy+r*.48f);check.lineTo(cx+r*.72f,cy-r*.47f);
        measure.setPath(check,false);segment.reset();measure.getSegment(0,measure.getLength()*completion,segment,true);
        canvas.drawPath(segment,paint);}
      paint.setAlpha(255);
      if(running && isShown())postInvalidateOnAnimation();
    }
    void dispose(){cancelMotion();}
  }
}
