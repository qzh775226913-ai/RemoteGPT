package app.remotessh;

import static org.junit.Assert.*;
import android.app.Activity;
import android.graphics.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="en-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ContextRingViewTest {
  @Test public void visibleRingShrinksWhileTouchTargetRemainsFullSize() {
    Activity activity=Robolectric.buildActivity(Activity.class).setup().get();
    ContextRingView ring=new ContextRingView(activity,Color.BLACK,Color.RED,Color.RED);
    ring.layout(0,0,48,48);
    Bitmap bitmap=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
    ring.draw(new Canvas(bitmap));
    int min=48,max=-1;
    for(int y=0;y<48;y++) for(int x=0;x<48;x++) {
      int pixel=bitmap.getPixel(x,y);
      if(Color.red(pixel)>180 && Color.green(pixel)<80 && Color.blue(pixel)<80) {
        min=Math.min(min,x);max=Math.max(max,x);
      }
    }
    assertEquals(48,ring.getWidth());
    assertTrue(max>=min);
    assertTrue("ring diameter: "+(max-min+1),max-min+1>=24 && max-min+1<=29);
  }
  @Test @Config(sdk={26,35},qualifiers="en-xhdpi") public void dotsAreClearButRemainThinnerThanTheRing() {
    Activity activity=Robolectric.buildActivity(Activity.class).setup().get();
    ContextRingView ring=new ContextRingView(activity,Color.BLACK,Color.RED,Color.RED);
    ring.layout(0,0,96,96);Bitmap bitmap=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);ring.draw(new Canvas(bitmap));
    int dot=0,edge=0;
    for(int x=0;x<96;x++){
      int pixel=bitmap.getPixel(x,48);
      if(Color.alpha(pixel)>180 && Color.red(pixel)<70 && Math.abs(x-48)<8)dot++;
      if(Color.alpha(pixel)>180 && Color.red(pixel)>180 && Color.green(pixel)<70 && x<48)edge++;
    }
    assertTrue("dots must remain legible: "+dot,dot>=4);
    assertTrue("dots must be finer than the outer line: "+dot+" / "+edge,dot<edge);
  }

}
