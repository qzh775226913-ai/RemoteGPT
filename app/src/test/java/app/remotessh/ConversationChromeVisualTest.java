package app.remotessh;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.LocaleList;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.Locale;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="en-w320dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ConversationChromeVisualTest {
  @Test public void fastBlurMatchesWeightedReference() {
    java.util.Random random = new java.util.Random(17);
    for (int width : new int[] {1, 3, 8}) {
      for (int height : new int[] {1, 2, 7}) {
        for (int radius : new int[] {1, 3, 8, 15}) {
          int[] pixels = new int[width * height];
          for (int i = 0; i < pixels.length; i++) pixels[i] = random.nextInt();
          int[] expected = pixels.clone(), scratch = new int[pixels.length];
          referencePass(expected, scratch, width, height, radius, true);
          referencePass(scratch, expected, width, height, radius, false);
          GlassBlur.apply(pixels, scratch, width, height, radius);
          assertArrayEquals(expected, pixels);
        }
      }
    }
  }

  private static void referencePass(int[] input, int[] output, int width, int height, int radius,
      boolean horizontal) {
    int weight = (radius + 1) * (radius + 1);
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++) {
        int alpha = 0, red = 0, green = 0, blue = 0;
        for (int offset = -radius; offset <= radius; offset++) {
          int px = horizontal ? Math.max(0, Math.min(width - 1, x + offset)) : x;
          int py = horizontal ? y : Math.max(0, Math.min(height - 1, y + offset));
          int color = input[py * width + px];
          int portion = radius + 1 - Math.abs(offset);
          alpha += Color.alpha(color) * portion;
          red += Color.red(color) * portion;
          green += Color.green(color) * portion;
          blue += Color.blue(color) * portion;
        }
        output[y * width + x] = Color.argb((alpha + weight / 2) / weight, (red + weight / 2) / weight,
            (green + weight / 2) / weight, (blue + weight / 2) / weight);
      }
    }
  }

  @Test public void composerHasSubtleInsetEdgeInBothThemes() throws Exception {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Context context=owner.get();
      for(int panel:new int[]{0xff303030,0xffeceef1}){
        Drawable surface=ComposerSurface.create(context,panel);int width=220,height=80;
        Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        surface.setBounds(0,0,width,height);surface.draw(new Canvas(bitmap));
        Rect padding=new Rect();surface.getPadding(padding);assertEquals(new Rect(0,0,0,0),padding);
        Outline outline=new Outline();surface.getOutline(outline);assertTrue("rounded clipping must remain available",outline.canClip());
        assertEquals(0,Color.alpha(bitmap.getPixel(0,0)));
        int top=bitmap.getPixel(width/2,0),middle=bitmap.getPixel(width/2,height/2);
        int inset=bitmap.getPixel(width/2,4),bottom=bitmap.getPixel(width/2,height-4);
        assertEquals(255,Color.alpha(top));assertEquals(panel,middle);
        assertTrue("the inner shadow must be visibly darker than the center",Color.red(middle)-Color.red(inset)>=6);
        assertTrue("the inner shadow must remain restrained",Color.red(middle)-Color.red(inset)<=24);
        assertTrue("the bottom inner edge must retain a visible highlight",Color.red(bottom)-Color.red(middle)>=3);
        assertTrue("the edge highlight must remain restrained",Color.red(top)-Color.red(middle)<=32);
        File directory=new File("build/screenshots");assertTrue(directory.isDirectory() || directory.mkdirs());
        try(FileOutputStream out=new FileOutputStream(new File(directory,
            panel==0xff303030?"composer-edge-dark.png":"composer-edge-light.png"))){
          assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));
        }
      }
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void glassBlursActualContentAndTracksChanges() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      ConversationScrollView scroll=new ConversationScrollView(activity);
      boolean[] reversed={false};
      View stripes=new View(activity){
        @Override protected void onDraw(Canvas canvas){
          android.graphics.Paint ink=new android.graphics.Paint();ink.setColor(reversed[0]?Color.WHITE:Color.BLACK);canvas.drawRect(0,0,160,160,ink);
          ink.setColor(reversed[0]?Color.BLACK:Color.WHITE);canvas.drawRect(160,0,320,160,ink);
          ink.setColor(reversed[0]?Color.BLACK:Color.WHITE);canvas.drawRect(0,160,160,320,ink);
          ink.setColor(reversed[0]?Color.WHITE:Color.BLACK);canvas.drawRect(160,160,320,320,ink);
        }
      };
      stripes.setMinimumHeight(320);scroll.addView(stripes,new android.widget.ScrollView.LayoutParams(320,320));scroll.read();
      root.addView(scroll,new android.widget.FrameLayout.LayoutParams(320,160));
      View target=new View(activity);root.addView(target,new android.widget.FrameLayout.LayoutParams(320,160));
      activity.setContentView(root);root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));root.layout(0,0,320,160);
      Bitmap direct=Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888);scroll.draw(new Canvas(direct));
      assertEquals("source width "+scroll.getWidth()+" child "+stripes.getWidth()+"x"+stripes.getHeight(),255,Color.red(direct.getPixel(220,80)));
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(scroll),0,null);glass.setBounds(0,0,320,160);
      Bitmap result=Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888);drawGlass(glass,new Canvas(result));
      int left=Color.red(result.getPixel(100,80)),edge=Color.red(result.getPixel(160,80)),right=Color.red(result.getPixel(220,80));
      assertTrue("glass must draw the underlying content: "+left+","+edge+","+right,left<edge && edge<right);
      assertTrue("the boundary must contain a blurred mixture",edge-left>10 && right-edge>10);
      reversed[0]=true;stripes.invalidate();glass.backdrop.contentChanged();
      advance(100);
      result.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(result));
      assertTrue("glass refreshes after the capture interval",Color.red(result.getPixel(100,80))>Color.red(result.getPixel(220,80)));
      scroll.scrollTo(0,160);assertEquals(160,scroll.getScrollY());
      direct.eraseColor(Color.TRANSPARENT);Canvas scrolled=new Canvas(direct);
      scrolled.translate(-scroll.getScrollX(),-scroll.getScrollY());scroll.draw(scrolled);
      assertTrue("direct capture must account for the scroll offset",Color.red(direct.getPixel(100,80))<Color.red(direct.getPixel(220,80)));
      advance(48);
      result.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(result));
      assertTrue("blur tracks the new area after the coverage refresh",Color.red(result.getPixel(100,80))<Color.red(result.getPixel(220,80)));
      glass.setAlpha(0);result.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(result));
      assertEquals(0,Color.alpha(result.getPixel(160,80)));glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk = {26, 35}) public void timelineBackdropUsesFineSamplesAndNeutralGlass() {
    try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
      Activity activity = owner.get();
      float[] capture = new float[9];
      int[] sampledPixels = {0};
      View timeline = new View(activity) {
        @Override protected void onDraw(Canvas canvas) {
          canvas.getMatrix().getValues(capture);
          sampledPixels[0] = canvas.getWidth() * canvas.getHeight();
          Paint ink = new Paint();
          ink.setColor(Color.WHITE);
          canvas.drawRect(160, 0, 320, 180, ink);
        }
      };
      View host = new View(activity);
      attachLayers(activity, timeline, host);
      timeline.layout(0, 0, 320, 180);
      host.layout(0, 0, 320, 180);
      ConversationBackdrop backdrop = new ConversationBackdrop(timeline);
      ConversationGlass glass = new ConversationGlass(host, backdrop, 26, null);
      glass.setBounds(0, 0, 320, 180);
      try {
        Bitmap result = renderGlass(glass, 320, 180);
        assertEquals("the normal pane uses one sample per two pixels", .5f, capture[Matrix.MSCALE_X], .001f);
        int shoulder = Color.red(result.getPixel(155, 90)) - Color.red(result.getPixel(150, 90));
        int center = Color.red(result.getPixel(163, 90)) - Color.red(result.getPixel(157, 90));
        assertTrue("the blur eases smoothly into the edge", shoulder > 0 && center > shoulder);
        for (int x : new int[] {110, 160, 210}) {
          int pixel = result.getPixel(x, 90);
          assertEquals(Color.red(pixel), Color.green(pixel));
          assertEquals(Color.red(pixel), Color.blue(pixel));
        }
        timeline.layout(0, 0, 1440, 3360);
        ShadowSystemClock.advanceBy(Duration.ofMillis(48));
        renderGlass(glass, 320, 180);
        assertTrue("a large timeline stays within the sample budget", sampledPixels[0] <= 256 * 1024);
        assertTrue("large captures pick a wider sample step", capture[Matrix.MSCALE_X] < .5f);
      } finally { backdrop.dispose(); }
    }
  }

  @Test @Config(sdk={26,35}) public void editingGlassCoalescesChangesAndRefreshesAllBands() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      int[] captures = {0};
      boolean[] inverted={false};View source=new View(activity){@Override protected void onDraw(Canvas canvas){
        captures[0]++;
        Paint ink=new Paint();for(int y=0;y<240;y+=40){
          ink.setColor(((y/40)%2==0)^inverted[0]?Color.BLACK:Color.WHITE);canvas.drawRect(0,y,320,y+40,ink);
        }
      }};
      root.addView(source,new android.widget.FrameLayout.LayoutParams(320,240));
      android.widget.EditText target=new android.widget.EditText(activity);target.setBackgroundColor(Color.TRANSPARENT);
      root.addView(target,new android.widget.FrameLayout.LayoutParams(280,160));activity.setContentView(root);
      root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(240,View.MeasureSpec.EXACTLY));
      root.layout(0,0,320,240);target.requestFocus();
      assertTrue(target.hasFocus());
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(source),26,ComposerSurface.create(activity,0xff303030));
      glass.setBounds(0,0,280,160);
      Bitmap image=Bitmap.createBitmap(280,160,Bitmap.Config.ARGB_8888);drawGlass(glass,new Canvas(image));
      int[] before=new int[4];for(int i=0;i<4;i++)before[i]=Color.red(image.getPixel(140,20+i*40));
      int initial = captures[0];
      inverted[0] = true;
      for (int frame = 0; frame < 5; frame++) {
        glass.backdrop.contentChanged();
        advance(16);
        image.eraseColor(Color.TRANSPARENT);
        drawGlass(glass, new Canvas(image));
        assertEquals("typing and drawing reuse the last capture", initial, captures[0]);
        assertEquals(before[0], Color.red(image.getPixel(140, 20)));
      }
      advance(20);
      image.eraseColor(Color.TRANSPARENT);
      drawGlass(glass, new Canvas(image));
      assertEquals("all changes are handled by one new capture", initial + 1, captures[0]);
      for(int i=0;i<4;i++){
        int color=image.getPixel(140,20+i*40);
        assertEquals("every horizontal band remains filled",255,Color.alpha(color));
        assertTrue("every band uses the updated background",Math.abs(Color.red(color)-before[i])>30);
      }
      int above=Color.red(image.getPixel(140,25)),boundary=Color.red(image.getPixel(140,40)),below=Color.red(image.getPixel(140,55));
      assertTrue("the horizontal boundary remains blurred",boundary>Math.min(above,below) && boundary<Math.max(above,below));
      glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void glassTracksTranslatedTimelineWithoutRecreatingBackdropEachFrame() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      ConversationScrollView scroll=new ConversationScrollView(activity);scroll.read();scroll.setClipToPadding(false);int[] captures={0};
      View timeline=new View(activity){@Override protected void onDraw(Canvas canvas){
        captures[0]++;Paint ink=new Paint();ink.setColor(Color.BLACK);canvas.drawRect(0,0,320,160,ink);
        ink.setColor(Color.WHITE);canvas.drawRect(0,160,320,400,ink);
      }};
      timeline.setMinimumHeight(400);scroll.addView(timeline,new android.widget.ScrollView.LayoutParams(320,400));
      root.addView(scroll,new android.widget.FrameLayout.LayoutParams(320,240));View target=new View(activity);
      root.addView(target,new android.widget.FrameLayout.LayoutParams(320,240));activity.setContentView(root);
      root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(240,View.MeasureSpec.EXACTLY));
      root.layout(0,0,320,240);timeline.setTranslationY(40);
      Bitmap actual=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888);scroll.draw(new Canvas(actual));
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(scroll),26,ComposerSurface.create(activity,0xff303030));
      glass.setBounds(0,0,320,240);
      Bitmap blurred=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888);drawGlass(glass,new Canvas(blurred));
      assertTrue("visible source is dark at the translated position",Color.red(actual.getPixel(160,180))<40);
      assertTrue("the blur samples that same translated area",Color.red(blurred.getPixel(160,180))<60);
      int initial=captures[0],previous=256,changes=0;
      for(int y:new int[]{0,5,10,15,20,25,30,35,40}){
        timeline.setTranslationY(y);blurred.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(blurred));
        int value=Color.red(blurred.getPixel(160,180));if(value<previous && previous<256)changes++;
        assertTrue("the blurred boundary moves with the timeline",value<=previous);previous=value;
      }
      assertTrue("animation advances over multiple frames",changes>=4);
      assertEquals("timeline translation reuses the captured blur",initial,captures[0]);glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void glassMovesSmoothlyBetweenBackdropCaptures() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      ConversationScrollView scroll=new ConversationScrollView(activity);int[] captures={0};
      View source=new View(activity){@Override protected void onDraw(Canvas canvas){
        captures[0]++;Paint ink=new Paint();ink.setColor(Color.BLACK);canvas.drawRect(0,0,320,160,ink);
        ink.setColor(Color.WHITE);canvas.drawRect(0,160,320,320,ink);
      }};
      source.setMinimumHeight(320);scroll.addView(source,new android.widget.ScrollView.LayoutParams(320,320));scroll.read();
      root.addView(scroll,new android.widget.FrameLayout.LayoutParams(320,160));View target=new View(activity);
      root.addView(target,new android.widget.FrameLayout.LayoutParams(320,160));activity.setContentView(root);
      root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));
      root.layout(0,0,320,160);scroll.scrollTo(0,60);assertEquals(60,scroll.getScrollY());
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(scroll),0,null);glass.setBounds(0,0,320,160);
      Bitmap image=Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888);drawGlass(glass,new Canvas(image));int initial=captures[0];
      int previous=-1,changes=0;StringBuilder observed=new StringBuilder();
      for(int y:new int[]{60,66,72,78,84,90,96,102}){
        scroll.scrollTo(0,y);image.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(image));
        int value=Color.red(image.getPixel(160,80));observed.append(y).append(':').append(value).append(' ');if(previous>=0 && value>previous)changes++;
        assertTrue("background must move continuously with scrolling",value>=previous);previous=value;
      }
      assertTrue("the blurred boundary must move across multiple frames: "+observed,changes>=4);
      assertEquals("small movements reuse the padded capture",initial,captures[0]);glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void expandButtonBlursTheInputBehindIt() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      View source=new View(activity);source.setBackgroundColor(Color.BLACK);root.addView(source,new android.widget.FrameLayout.LayoutParams(320,160));
      android.widget.FrameLayout host=new android.widget.FrameLayout(activity);root.addView(host,new android.widget.FrameLayout.LayoutParams(320,160));
      ConversationGlass glass=new ConversationGlass(host,new ConversationBackdrop(source),26,ComposerSurface.create(activity,0xff303030));host.setBackground(glass);
      float[] capture = new float[9];
      View input=new View(activity){@Override protected void onDraw(Canvas canvas){
        canvas.getMatrix().getValues(capture);
        Paint ink=new Paint();ink.setColor(Color.WHITE);canvas.drawRect(160,0,320,160,ink);
      }};
      host.addView(input,new android.widget.FrameLayout.LayoutParams(320,160));
      ComposerButtonGlass button=new ComposerButtonGlass(activity,host,input,glass);
      host.addView(button,new android.widget.FrameLayout.LayoutParams(120,80));activity.setContentView(root);
      root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));
      root.layout(0,0,320,160);button.layout(100,40,220,120);glass.setBounds(0,0,320,160);
      drawGlass(glass,new Canvas(Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888)));
      Bitmap result=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888);button.draw(new Canvas(result));
      assertEquals("the button samples the text at half resolution", .5f, capture[Matrix.MSCALE_X], .001f);
      int left=Color.red(result.getPixel(30,40)),edge=Color.red(result.getPixel(60,40)),right=Color.red(result.getPixel(90,40));
      assertTrue("the button blurs the actual input pixels",left<edge && edge<right);
      int centerAlpha=Color.alpha(result.getPixel(60,40)),nearAlpha=Color.alpha(result.getPixel(78,40));
      int outerAlpha=Color.alpha(result.getPixel(92,40));
      assertTrue("blur is strongest beneath the icon",centerAlpha>nearAlpha && nearAlpha>outerAlpha && outerAlpha>0);
      assertEquals("blur fades away beyond its circular edge",0,Color.alpha(result.getPixel(5,40)));
      assertEquals("the fade is centered on the icon",outerAlpha,Color.alpha(result.getPixel(60,7)),12);
      button.release();glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void fastScrollReplacesTheCacheWithoutChangingOverlappingPixels() {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    try {
      Activity activity = owner.get();
      ConversationScrollView scroll = new ConversationScrollView(activity);
      int[] captures = {0};
      View stripes = new View(activity) {
        @Override protected void onDraw(Canvas canvas) {
          captures[0]++;
          Paint ink = new Paint();
          ink.setColor(Color.WHITE);
          for (int y = 1; y < 800; y += 13) canvas.drawRect(0, y, 320, y + 5, ink);
        }
      };
      stripes.setMinimumHeight(800);
      scroll.addView(stripes, new android.widget.ScrollView.LayoutParams(320, 800));
      View host = new View(activity);
      attachLayers(activity, scroll, host);
      scroll.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY));
      scroll.layout(0, 0, 320, 280);
      scroll.read();
      scroll.scrollTo(0, 0);
      host.layout(0, 0, 320, 280);
      ConversationGlass glass = new ConversationGlass(host, new ConversationBackdrop(scroll), 26, null);
      glass.setBounds(0, 0, 320, 280);
      try {
        Bitmap before = renderGlass(glass, 320, 280);
        int initial = captures[0], jump = 133;
        scroll.scrollTo(0, jump);
        Bitmap during = renderGlass(glass, 320, 280);
        assertEquals("a coverage change reuses the old frame during the cooldown", initial, captures[0]);
        assertEquals(before.getPixel(160, 40 + jump), during.getPixel(160, 40));
        ShadowSystemClock.advanceBy(Duration.ofMillis(48));
        Bitmap after = renderGlass(glass, 320, 280);
        assertEquals("rapid movement beyond the padded cache refreshes once", initial + 1, captures[0]);
        for (int y = 40; y < 110; y++)
          assertEquals("the fresh frame must match the same content pixels",
              before.getPixel(160, y + jump), after.getPixel(160, y));
      } finally { glass.backdrop.dispose(); }
    } finally { owner.pause().stop().destroy(); }
  }

  @Test @Config(sdk={26,35}) public void resizingTheGlassKeepsTheSameBlurredPixelsAtTheSameScreenPosition() {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    try {
      Activity activity = owner.get();
      int[] captures = {0};
      View strokes = new View(activity) {
        @Override protected void onDraw(Canvas canvas) {
          captures[0]++;
          Paint ink = new Paint();
          ink.setColor(Color.WHITE);
          for (int y = 0; y < 270; y += 7) canvas.drawRect(0, y, 300, y + 2, ink);
        }
      };
      View host = new View(activity);
      attachLayers(activity, strokes, host);
      strokes.layout(0, 0, 300, 270);
      host.layout(0, 30, 300, 126);
      ConversationGlass glass = new ConversationGlass(host,new ConversationBackdrop(strokes),26, null);
      try {
        glass.setBounds(0, 0, 300, 96);
        Bitmap original = renderGlass(glass, 300, 96);
        int initial = captures[0];
        View other = new View(activity);
        ((android.widget.FrameLayout)host.getParent()).addView(other);
        other.layout(40, 10, 240, 120);
        ConversationGlass shared = new ConversationGlass(other, glass.backdrop, 26, null);
        shared.setBounds(0, 0, 200, 110);
        for (int top : new int[] {31, 32, 33, 34, 35, 30}) {
          int height = top == 30 ? 96 : 142 + top;
          int width = top == 34 ? 250 : 300;
          host.layout(0, top, width, top + height);
          glass.setBounds(0, 0, width, height);
          Bitmap resized = renderGlass(glass, width, height);
          for (int y = 65; y < 100; y++)
            assertEquals("the capture grid stays attached to screen content on resize",
                original.getPixel(150, y - 30), resized.getPixel(150, y - top));
          assertEquals(original.getPixel(150, 55), renderGlass(shared, 200, 110).getPixel(110, 75));
        }
        assertEquals("geometry and a second surface never redraw the timeline", initial, captures[0]);
      } finally { glass.backdrop.dispose(); }
    } finally { owner.pause().stop().destroy(); }
  }

  @Test @Config(sdk={26,35}) public void buttonUsesTheDisplayedBackdropWhileTheNextCaptureIsDirty() {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    try {
      Activity activity = owner.get();
      int[] sampled = {0};
      View source = new View(activity) {
        @Override protected void onDraw(Canvas canvas) {
          canvas.drawColor(++sampled[0] % 2 == 1 ? Color.WHITE : Color.BLACK);
        }
      };
      android.widget.FrameLayout host = new android.widget.FrameLayout(activity);
      View input = new View(activity);
      ConversationGlass glass = new ConversationGlass(host,new ConversationBackdrop(source),26, null);
      ComposerButtonGlass button = new ComposerButtonGlass(activity, host, input, glass);
      attachLayers(activity, source, host);
      source.layout(0, 0, 320, 160);
      host.layout(0, 0, 320, 160);
      host.addView(input); input.layout(0, 0, 320, 160);
      host.addView(button); button.layout(100, 40, 220, 120);
      glass.setBounds(0, 0, 320, 160);
      try {
        Bitmap background = renderGlass(glass, 320, 160);
        glass.backdrop.contentChanged();
        Bitmap overlay = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888);
        button.draw(new Canvas(overlay));
        assertEquals("drawing the control cannot resample the timeline", 1, sampled[0]);
        assertEquals(background.getPixel(160, 80), overlay.getPixel(60, 40));
        advance(100);
        renderGlass(glass, 320, 160);
        assertEquals(2, sampled[0]);
      } finally { button.release(); glass.backdrop.dispose(); }
    } finally { owner.pause().stop().destroy(); }
  }

  @Test @Config(sdk={26,35}) public void failedCaptureKeepsTheLastFrameUntilTheConversationChanges() {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    try {
      Activity activity = owner.get();
      boolean[] blocked = {false};
      int[] failures = {0}, delayedRefreshes = {0};
      View source = new View(activity) {
        @Override public boolean postDelayed(Runnable action, long delayMillis) {
          delayedRefreshes[0]++;
          return super.postDelayed(action, delayMillis);
        }
        @Override protected void onDraw(Canvas canvas) {
          canvas.drawColor(blocked[0] ? Color.MAGENTA : Color.WHITE);
          if (blocked[0]) {
            failures[0]++;
            throw new IllegalArgumentException("unsupported hardware content");
          }
        }
      };
      View host = new View(activity);
      attachLayers(activity, source, host);
      source.layout(0, 0, 320, 260); host.layout(0, 0, 320, 80);
      ConversationGlass glass = new ConversationGlass(host,new ConversationBackdrop(source),26, ComposerSurface.create(activity, 0xff303030));
      glass.setBounds(0, 0, 320, 80);
      try {
        Bitmap original = renderGlass(glass, 320, 80);
        blocked[0] = true;
        glass.backdrop.contentChanged();
        host.layout(0, 0, 320, 230); glass.setBounds(0, 0, 320, 230);
        Bitmap resized = renderGlass(glass, 320, 230);
        assertEquals(original.getPixel(160, 40), resized.getPixel(160, 40));
        advance(100);
        assertEquals("persistent failure cannot flash the fallback over a valid frame",
            original.getPixel(160, 40), renderGlass(glass, 320, 230).getPixel(160, 40));
        int scheduled = delayedRefreshes[0];
        advance(100);
        assertEquals(original.getPixel(160, 40), renderGlass(glass, 320, 230).getPixel(160, 40));
        assertEquals(2, failures[0]);
        assertEquals("a failed retry must not keep scheduling background redraws", scheduled, delayedRefreshes[0]);
        glass.backdrop.clear();
        assertNotEquals(original.getPixel(160, 40), renderGlass(glass, 320, 230).getPixel(160, 40));
        blocked[0] = false;
        advance(100);
        assertEquals(original.getPixel(160, 40), renderGlass(glass, 320, 230).getPixel(160, 40));
      } finally { glass.backdrop.dispose(); }
    } finally { owner.pause().stop().destroy(); }
  }

  private static void attachLayers(Activity activity, View source, View glass) {
    android.widget.FrameLayout root = new android.widget.FrameLayout(activity);
    root.addView(source); root.addView(glass);
    activity.setContentView(root);
    root.layout(0, 0, 320, 320);
  }

  private static Bitmap renderGlass(ConversationGlass glass, int width, int height) {
    Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    drawGlass(glass,new Canvas(result));
    return result;
  }

  private static void drawGlass(ConversationGlass glass, Canvas canvas) {
    glass.backdrop.prepareFrame(canvas.isHardwareAccelerated());
    glass.draw(canvas);
  }

  @Test @Config(sdk=35) public void hardwareCaptureFailureUsesStableFullBitmapBackdrop() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      boolean[] softwareCapture={false};View source=new View(activity){
        @Override protected void onDraw(Canvas canvas){
        if(canvas.isHardwareAccelerated())throw new IllegalArgumentException("unsupported hardware capture");
        softwareCapture[0]=true;Paint ink=new Paint();
        ink.setColor(Color.BLACK);canvas.drawRect(0,0,160,160,ink);
        ink.setColor(Color.WHITE);canvas.drawRect(160,0,320,160,ink);
      }};
      root.addView(source,new android.widget.FrameLayout.LayoutParams(320,160));View target=new View(activity);
      root.addView(target,new android.widget.FrameLayout.LayoutParams(320,160));activity.setContentView(root);
      root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));
      root.layout(0,0,320,160);
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(source),0,null);glass.setBounds(0,0,320,160);
      Bitmap image=Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888);
      Canvas hardwareTarget=new Canvas(image){@Override public boolean isHardwareAccelerated(){return true;}};
      drawGlass(glass,hardwareTarget);
      assertTrue("an unsuccessful hardware recording can fall back to software",softwareCapture[0]);
      int left=Color.red(image.getPixel(100,80)),edge=Color.red(image.getPixel(160,80)),right=Color.red(image.getPixel(220,80));
      assertTrue("the hardware target receives a genuinely blurred background",left<edge && edge<right);
      glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void composerGlassFallsBackWhenSourceCannotBeCaptured() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();View target=new View(activity);
      View unsupported=new View(activity){@Override protected void onDraw(Canvas canvas){throw new IllegalArgumentException("unsupported bitmap");}};
      unsupported.layout(0,0,240,80);target.layout(0,0,240,80);
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(unsupported),26,ComposerSurface.create(activity,0xff303030));
      glass.setBounds(0,0,240,80);Bitmap result=Bitmap.createBitmap(240,80,Bitmap.Config.ARGB_8888);
      drawGlass(glass,new Canvas(result));assertEquals("fallback remains visible",255,Color.alpha(result.getPixel(120,40)));
      Outline outline=new Outline();glass.getOutline(outline);assertTrue(outline.canClip());glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void focusedGlassTracksMovingOwnerImmediately() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();android.widget.FrameLayout root=new android.widget.FrameLayout(activity);
      View source=new View(activity){@Override protected void onDraw(Canvas canvas){
        Paint ink=new Paint();ink.setColor(Color.BLACK);canvas.drawRect(0,0,160,160,ink);
        ink.setColor(Color.WHITE);canvas.drawRect(160,0,480,160,ink);
      }};
      root.addView(source,new android.widget.FrameLayout.LayoutParams(320,160));
      android.widget.EditText target=new android.widget.EditText(activity);target.setBackgroundColor(Color.TRANSPARENT);
      root.addView(target,new android.widget.FrameLayout.LayoutParams(160,120));activity.setContentView(root);
      root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));
      root.layout(0,0,320,160);target.requestFocus();assertTrue(target.hasFocus());
      ConversationGlass glass=new ConversationGlass(target,new ConversationBackdrop(source),26,ComposerSurface.create(activity,0xff303030));
      glass.setBounds(0,0,160,120);Bitmap image=Bitmap.createBitmap(160,120,Bitmap.Config.ARGB_8888);
      drawGlass(glass,new Canvas(image));int oldRight=Color.red(image.getPixel(120,60));
      target.layout(80,0,240,120);image.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(image));
      int left=Color.red(image.getPixel(30,60)),edge=Color.red(image.getPixel(80,60)),right=Color.red(image.getPixel(120,60));
      assertTrue("moving the focused field updates the backdrop without waiting for a cache timeout",right>oldRight+40);
      assertTrue("the focused field still blurs the real boundary",left<edge && edge<right);
      target.layout(260,0,420,120);image.eraseColor(Color.TRANSPARENT);drawGlass(glass,new Canvas(image));
      assertEquals("the area outside the source remains filled",255,Color.alpha(image.getPixel(120,60)));
      assertTrue("content outside the visible source must not leak into the glass",Color.red(image.getPixel(120,60))<50);
      glass.backdrop.dispose();
    } finally {owner.pause().stop().destroy();}
  }

  @Test @Config(sdk={26,35}) public void lightSurfacesExactlyReuseOriginalOpaqueComposerAppearance() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();View target=new View(activity);
      View source=new View(activity){@Override protected void onDraw(Canvas canvas){throw new AssertionError("light surfaces must not sample messages");}};
      source.layout(0,0,300,100);target.layout(0,0,300,100);
      for(int[] size:new int[][]{{44,44},{206,48},{300,100}}){
        int width=size[0],height=size[1];boolean composer=width==300;
        Drawable fallback=composer?ComposerSurface.create(activity,0xffeceef1):null;
        ConversationGlass actual=new ConversationGlass(target,null,composer?26:0,fallback);
        Drawable expected=ComposerSurface.create(activity,0xffeceef1);
        actual.setBounds(0,0,width,height);expected.setBounds(0,0,width,height);
        Bitmap left=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888),right=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        actual.draw(new Canvas(left));expected.draw(new Canvas(right));
        assertTrue("light buttons and composer use the original recessed surface",left.sameAs(right));
        assertEquals(255,Color.alpha(left.getPixel(width/2,height/2)));
      }
    } finally {owner.pause().stop().destroy();}
  }

  @Test public void glassBlurAveragesBothSidesOfAnEdge() {
    int[] pixels={Color.BLACK,Color.BLACK,Color.BLACK,Color.WHITE,Color.WHITE,Color.WHITE};
    GlassBlur.apply(pixels,new int[pixels.length],6,1,2);
    assertTrue(Color.red(pixels[2])>0);assertTrue(Color.red(pixels[2])<Color.red(pixels[3]));
    assertTrue(Color.red(pixels[3])<255);
  }

  private static void advance(long milliseconds) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(milliseconds));
  }

  @Test public void resumeButtonFitsAllLanguagesAndKeepsOneSize() {
    ActivityController<Activity> owner=Robolectric.buildActivity(Activity.class).setup();
    try{
      Activity activity=owner.get();
      int[] states={R.string.ui_resume,R.string.ui_reconnect_and_resume,R.string.ui_connecting,
          R.string.ui_synchronizing,R.string.ui_resuming};
      for(float fontScale:new float[]{1f,1.15f})for(int i=1;i<AppLanguage.TAGS.length;i++){
        String tag=AppLanguage.TAGS[i];Configuration config=new Configuration(activity.getResources().getConfiguration());
        config.setLocales(new LocaleList(Locale.forLanguageTag(tag)));config.fontScale=fontScale;
        Context localized=activity.createConfigurationContext(config);UiText.initialize(localized);
        LinearLayout holder=new LinearLayout(localized);TextView button=new TextView(localized);
        button.setTextSize(15);ConversationOverlayLayout.addResume(holder,button);
        LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)button.getLayoutParams();
        int expectedWidth=params.width,expectedHeight=params.height;
        assertTrue(tag,expectedWidth<=localized.getResources().getDisplayMetrics().widthPixels-36);
        for(int state:states){
          String label=UiText.get(state);button.setText(label);
          holder.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),
              View.MeasureSpec.makeMeasureSpec(200,View.MeasureSpec.AT_MOST));
          holder.layout(0,0,320,holder.getMeasuredHeight());
          assertEquals(tag,expectedWidth,button.getWidth());assertEquals(tag,expectedHeight,button.getHeight());
          assertTrue(tag+": "+label,button.getPaint().measureText(label)+button.getPaddingLeft()+
              button.getPaddingRight()+20<=expectedWidth+1);
        }
      }
      UiText.initialize(activity);
    } finally {owner.pause().stop().destroy();}
  }
}
