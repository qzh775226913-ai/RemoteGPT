package app.remotessh;

import android.content.Context;
import android.graphics.Rect;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;
import android.widget.TextView;

/** Follow only while the reader is at the latest message, including delayed layout. */
public final class ConversationScrollView extends ScrollView {
  private boolean following = true, layingOut, pinning, resizingContent, focusingDuringTouch;
  private EmbeddedHorizontalScrollView contentGesture;
  private boolean handlingUserScroll, flinging, userScrollCallback, flingReachedLatest;
  private int touchDirection,flingDirection,flingLatestLimit;
  private float lastRawY;
  private long lastFlingMotion;
  private final int touchSlop;
  private Runnable readingTap;
  private Runnable timelineInvalidated;
  private float tapX,tapY;
  private long tapTime;
  private boolean tapCandidate,touchActive,screenTopKnown;
  private boolean touchMoved, touchStartedOnControl, scrollOwnsTouch;
  private int touchStartScreenTop,lastScreenTop;
  private final int[] screenPosition=new int[2];
  public ConversationScrollView(Context context) {
    super(context);touchSlop=ViewConfiguration.get(context).getScaledTouchSlop();
  }
  public boolean isFollowing() { return following; }
  public void follow() { stopFling(); following = true; requestLayout(); }
  public void read() { following = false; flingReachedLatest=false; }
  boolean userScrolling() {return userScrollCallback;}
  boolean interactionActive() {return touchActive || flinging;}
  void setOnReadingTap(Runnable action){readingTap=action;}
  void setOnTimelineInvalidated(Runnable action){timelineInvalidated=action;}
  @Override public void onDescendantInvalidated(View child, View target) {
    super.onDescendantInvalidated(child,target);
    if(timelineInvalidated!=null && target!=child)timelineInvalidated.run();
  }
  @Override public boolean dispatchTouchEvent(MotionEvent event) {
    int action=event.getActionMasked();
    if(action==MotionEvent.ACTION_DOWN){
      boolean interruptingFling=flinging;
      getLocationOnScreen(screenPosition);touchStartScreenTop=lastScreenTop=screenPosition[1];screenTopKnown=true;touchActive=true;
      flinging=false;flingReachedLatest=false;touchDirection=0;lastRawY=event.getRawY();tapX=event.getRawX();tapY=event.getRawY();tapTime=event.getEventTime();
      touchMoved=scrollOwnsTouch=false;
      touchStartedOnControl=interactiveAt(this,event.getX(),event.getY());
      tapCandidate=readingTap!=null && !interruptingFling && !touchStartedOnControl;
    } else if(action==MotionEvent.ACTION_POINTER_DOWN)touchMoved=true;
    if(action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP)
      touchMoved=touchMoved || TapGesture.moved(event,tapX,tapY,touchSlop);
    if(action==MotionEvent.ACTION_MOVE){
      touchDirection=Float.compare(lastRawY,event.getRawY());lastRawY=event.getRawY();
      if(contentGesture!=null)contentGesture.prepareGesture(event);
    }
    boolean tap=action==MotionEvent.ACTION_UP && touchActive && tapCandidate && !touchMoved &&
        event.getEventTime()-tapTime<ViewConfiguration.getLongPressTimeout() &&
        !interactiveAt(this,event.getX(),event.getY());
    boolean handled;
    if(action==MotionEvent.ACTION_UP && touchMoved && touchStartedOnControl && !scrollOwnsTouch && contentGesture==null){
      // A child still owns the pointer after a swipe it could not scroll.
      MotionEvent cancel=MotionEvent.obtain(event);cancel.setAction(MotionEvent.ACTION_CANCEL);
      try{handled=super.dispatchTouchEvent(cancel);}finally{cancel.recycle();}
    }else handled=super.dispatchTouchEvent(event);
    boolean open=tap && tapCandidate && !flinging;
    if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_DOWN && !handled){tapCandidate=false;touchActive=false;}
    if(open && readingTap!=null)readingTap.run();
    return handled;
  }

  private boolean interactiveAt(View view,float x,float y){
    if(view!=this && view.hasOnClickListeners())return true;
    if(view instanceof TextView){
      TextView text=(TextView)view;CharSequence value=text.getText();Layout layout=text.getLayout();
      if(value instanceof Spanned && layout!=null){
        int px=(int)(x-text.getTotalPaddingLeft()+text.getScrollX());
        int py=(int)(y-text.getTotalPaddingTop()+text.getScrollY());
        if(py>=0 && py<layout.getHeight()){
          int line=layout.getLineForVertical(py);
          if(px>=layout.getLineLeft(line) && px<=layout.getLineRight(line)){
            int offset=layout.getOffsetForHorizontal(line,px);
            if(((Spanned)value).getSpans(offset,offset,ClickableSpan.class).length>0)return true;
          }
        }
      }
      return false;
    }
    if(view instanceof ViewGroup){
      ViewGroup group=(ViewGroup)view;
      for(int i=group.getChildCount()-1;i>=0;i--){
        View child=group.getChildAt(i);if(child.getVisibility()!=View.VISIBLE)continue;
        float cx=x+group.getScrollX()-child.getX(),cy=y+group.getScrollY()-child.getY();
        if(cx>=0 && cy>=0 && cx<child.getWidth() && cy<child.getHeight() && interactiveAt(child,cx,cy))return true;
      }
    }
    return view!=this && view.isClickable();
  }
  // Keep ScrollView's internal gesture coordinates stable while its header moves.
  private MotionEvent stableTouch(MotionEvent event){
    if(!touchActive)return null;
    getLocationOnScreen(screenPosition);int delta=screenPosition[1]-touchStartScreenTop;
    if(delta==0)return null;
    MotionEvent copy=MotionEvent.obtain(event);copy.offsetLocation(0,delta);return copy;
  }
  @Override public boolean onInterceptTouchEvent(MotionEvent event){
    MotionEvent stable=stableTouch(event);
    try{
      boolean intercepted=super.onInterceptTouchEvent(stable==null?event:stable);
      if(intercepted){scrollOwnsTouch=true;tapCandidate=false;}
      return intercepted;
    }finally{if(stable!=null)stable.recycle();}
  }
  @android.annotation.SuppressLint("ClickableViewAccessibility") // ScrollView handles clicks; this observes its drag.
  @Override public boolean onTouchEvent(MotionEvent event) {
    if(touchActive)scrollOwnsTouch=true;
    boolean previous=handlingUserScroll;
    handlingUserScroll=event.getActionMasked()==MotionEvent.ACTION_MOVE;
    MotionEvent stable=stableTouch(event);
    try{return super.onTouchEvent(stable==null?event:stable);}finally{if(stable!=null)stable.recycle();handlingUserScroll=previous;}
  }
  @Override public void fling(int velocityY) {
    flinging=true;flingDirection=Integer.signum(velocityY);
    flingReachedLatest=flingDirection>0 && following && nearBottom();
    flingLatestLimit=latestLimit();
    lastFlingMotion=android.os.SystemClock.uptimeMillis();super.fling(velocityY);
  }

  private void stopFling(){
    if(!flinging || getChildCount()==0){flinging=false;flingReachedLatest=false;return;}
    // ScrollView has no public abort API. A down/cancel pair uses its normal touch path
    // to abort the platform scroller without sending a click to message children.
    long now=android.os.SystemClock.uptimeMillis();float x=getWidth()/2f,y=getHeight()/2f;
    MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0);
    MotionEvent cancel=MotionEvent.obtain(now,now,MotionEvent.ACTION_CANCEL,x,y,0);
    boolean previous=pinning;pinning=true;
    try{
      super.onTouchEvent(down);scrollTo(getScrollX(),getScrollY());super.onTouchEvent(cancel);
      super.onInterceptTouchEvent(cancel);stopNestedScroll();
    }finally{
      pinning=previous;down.recycle();cancel.recycle();flinging=false;flingReachedLatest=false;flingDirection=0;
    }
  }
  @Override public void computeScroll() {
    int before=getScrollY();boolean previous=handlingUserScroll;
    handlingUserScroll=flinging;
    try{super.computeScroll();}finally{handlingUserScroll=previous;}
    // The platform fling keeps the range it had when it started. Stop it as soon
    // as it reaches that range; later footer and stream layouts may have enlarged it.
    if(flinging && flingDirection>0 && flingReachedLatest){
      stopFling();if(following)pin();return;
    }
    if(getScrollY()!=before)lastFlingMotion=android.os.SystemClock.uptimeMillis();
    else if(android.os.SystemClock.uptimeMillis()-lastFlingMotion>100){
      boolean reached=flingReachedLatest;flinging=false;flingReachedLatest=false;
      if(reached && following)pin();
    }
  }
  void holdContentGesture(EmbeddedHorizontalScrollView owner) { contentGesture = owner; }
  void releaseContentGesture(EmbeddedHorizontalScrollView owner) {
    if (contentGesture == owner) contentGesture = null;
  }

  @Override public void requestChildFocus(View child,View focused){
    boolean previous=focusingDuringTouch;focusingDuringTouch|=touchActive;
    try{super.requestChildFocus(child,focused);}finally{focusingDuringTouch=previous;}
  }

  @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
    // Selectable card text may request focus on UP and reveal its entire tall
    // view. Keep the touched lines in place while Android updates focus normally.
    return contentGesture != null || resizingContent || focusingDuringTouch ? 0 : super.computeScrollDeltaToGetChildRectOnScreen(rect);
  }
  @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
    // A later header / window resize tries to reveal the entire focused text
    // view again, even after UP. Layout below already preserves the reading Y.
    for(View focused=findFocus();!following && focused!=null && focused!=this;){
      if(focused instanceof EmbeddedHorizontalScrollView || focused instanceof TextView && ((TextView)focused).isTextSelectable()){
        resizingContent=true;break;
      }
      focused=focused.getParent() instanceof View?(View)focused.getParent():null;
    }
    try{super.onSizeChanged(w,h,oldw,oldh);}finally{resizingContent=false;}
  }
  @Override protected void onDetachedFromWindow(){touchActive=false;screenTopKnown=false;super.onDetachedFromWindow();}
  private int latestLimit(){return latestLimit(getPaddingBottom());}
  private int latestLimit(int bottomPadding){
    return getChildCount()==0?0:Math.max(0,getChildAt(0).getHeight()+getPaddingTop()+bottomPadding-getHeight());
  }
  private float latestTolerance(){return 2*getResources().getDisplayMetrics().density;}
  public boolean nearBottom() {
    return getChildCount()==0 || latestLimit()-getScrollY()<=latestTolerance();
  }
  boolean canTrimBottomPadding(int padding){
    // Keep both the reading position and room to scroll toward the latest message.
    return following || padding>=getPaddingBottom() || getScrollY()==0 ||
        latestLimit(padding)-getScrollY()>latestTolerance();
  }
  void preserveVisualOffset(int amount){
    boolean previous=pinning;pinning=true;
    try{scrollTo(getScrollX(),getScrollY()+amount);}finally{pinning=previous;}
  }
  @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
    int readingY = getScrollY();
    getLocationOnScreen(screenPosition);int top=screenPosition[1];
    int anchorAdjustment=touchActive && screenTopKnown && !following?top-lastScreenTop:0;
    layingOut = true;
    super.onLayout(changed, l, t, r, b);
    if (!following) scrollTo(0, readingY+anchorAdjustment);
    layingOut = false;
    lastScreenTop=top;screenTopKnown=true;
    pin();
  }
  public void pin() {
    if (!following || getChildCount() == 0) return;
    pinning = true;
    scrollTo(0, Math.max(0, getChildAt(0).getHeight() - getHeight() + getPaddingTop() + getPaddingBottom()));
    pinning = false;
  }
  @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
    if(touchActive && (y!=oldY || x!=oldX))tapCandidate=false;
    boolean atLatest=nearBottom();
    // Temporary layout and visual-offset corrections are not fling progress.
    if(flinging && !layingOut && !pinning && flingDirection>0 && (atLatest ||
        y>=flingLatestLimit-latestTolerance()))flingReachedLatest=true;
    if (!layingOut && !pinning) following = atLatest || (flinging && flingDirection>0 && flingReachedLatest);
    boolean previous=userScrollCallback;
    int direction=flinging?flingDirection:touchDirection;
    userScrollCallback=handlingUserScroll && !layingOut && !pinning && direction!=0 &&
        Integer.signum(y-oldY)==direction;
    try{super.onScrollChanged(x, y, oldX, oldY);}finally{userScrollCallback=previous;}
  }
}
