package app.remotessh;

import static org.junit.Assert.*;
import android.app.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import org.json.JSONArray;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="en-w411dp-h891dp-xhdpi")
public class RemoteBrowserTest {
  private View find(View root, String label) {
    if (root instanceof TextView && label.contentEquals(((TextView)root).getText())) return root;
    if (root instanceof ViewGroup) for (int i=0;i<((ViewGroup)root).getChildCount();i++) {
      View result=find(((ViewGroup)root).getChildAt(i),label);if(result!=null)return result;
    }
    return null;
  }

  @Test public void longPressOffersRenameAndPinAndSearchTracksQuery() {
    Activity activity=Robolectric.buildActivity(Activity.class).setup().get();
    UiText.initialize(activity);
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.profile=new Profile();app.profile.cwd="/project";app.connected=true;
    app.threads=new JSONArray().put(Json.obj("id","thread-a","name","Alpha","cwd","/project"));
    RemoteBrowser browser=new RemoteBrowser(activity,app,false,new RemoteBrowser.Actions() {
      public void connect(Profile p) {} public void add() {} public void settings() {}
      public void directories() {} public void diagnostics() {} public void chat() {}
    });
    browser.show();
    Dialog browserWindow=ShadowDialog.getLatestDialog();
    View row=find(browserWindow.getWindow().getDecorView(),"Alpha");
    assertNotNull(row);
    assertTrue(((View)row.getParent()).performLongClick());
    AlertDialog actions=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    assertEquals(UiText.get(R.string.ui_rename_conversation),actions.getListView().getAdapter().getItem(0));
    assertEquals(UiText.get(R.string.ui_pin_conversation),actions.getListView().getAdapter().getItem(1));
    actions.getListView().performItemClick(null,1,1);
    assertTrue(app.threadDirectory.pinned("thread-a"));
    EditText search=findInput(browserWindow.getWindow().getDecorView());
    assertNotNull(search);app.nextCursor="stale-page";search.setText("Alpha");
    assertEquals("Alpha",app.historySearch);
    assertEquals("",app.nextCursor);
    app.historySearch="";
    browser.refresh();
    assertEquals("",search.getText().toString());
    browser.dismiss();
  }

  @Test @Config(qualifiers="en-w240dp-h720dp-mdpi")
  @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
  public void providerFilterSharesTheProjectHeadingAndFitsLongNames() throws Exception {
    var owner = Robolectric.buildActivity(Activity.class).setup();
    Activity activity = owner.get();
    UiText.initialize(activity);
    RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();
    app.language.select("zh-Hans");
    app.profile = new Profile();
    app.connected = true;
    app.providers.supported = true;
    app.threadDirectory.providerFilter = "";
    String providerName = "A remote provider with a long display name";
    app.providers.entries.put("gateway", new ProviderCatalog.Entry(Json.obj("id", "gateway", "name", providerName)));
    RemoteBrowser browser = new RemoteBrowser(activity, app, false, new RemoteBrowser.Actions() {
      public void connect(Profile p) {} public void add() {} public void settings() {}
      public void directories() {} public void diagnostics() {} public void chat() {}
    });
    try {
      browser.show();
      View root = ShadowDialog.getLatestDialog().getWindow().getDecorView();
      TextView all = (TextView) find(root, UiText.get(R.string.ui_all_providers));
      assertNotNull(all);
      assertNotNull(all.getCompoundDrawablesRelative()[2]);
      assertEquals(48, all.getMinHeight());
      layoutProviderHeading(root, all, "remote-project-filter-all");

      assertTrue(all.performClick());
      AlertDialog choice = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      assertEquals(providerName, choice.getListView().getAdapter().getItem(1));
      choice.getListView().performItemClick(null, 1, 1);
      assertEquals("gateway", app.threadDirectory.providerFilter);
      browser.refresh();
      TextView selected = (TextView) find(root, providerName);
      assertNotNull(selected);
      assertEquals(UiText.get(R.string.ui_provider_history_filter_value, providerName), selected.getContentDescription());
      selected.setTextSize(20);
      ((TextView) find(root, UiText.get(R.string.ui_project_273))).setTextSize(29);
      layoutProviderHeading(root, selected, "remote-project-filter-narrow");
      assertEquals(1, selected.getLineCount());
      assertTrue(selected.getLayout().getEllipsisCount(0) > 0);
    } finally {
      browser.dismiss();
      owner.pause().stop().destroy();
    }
  }

  private void layoutProviderHeading(View root, TextView filter, String screenshot) throws Exception {
    TextView title = (TextView) find(root, UiText.get(R.string.ui_project_273));
    assertNotNull(title);
    View heading = (View) title.getParent();
    View end = (View) filter.getParent();
    assertSame(heading, end.getParent());
    root.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, 240, 720);
    assertEquals(title.getRight(), end.getLeft());
    assertEquals(heading.getWidth(), end.getRight());
    assertEquals(end.getWidth(), filter.getRight());
    assertTrue(filter.getWidth() >= 48);
    assertTrue(filter.getHeight() >= 48);
    assertEquals(title.getTop() + title.getHeight() / 2f,
        end.getTop() + filter.getTop() + filter.getHeight() / 2f, 1f);
    assertEquals(0, title.getLayout().getEllipsisCount(0));

    Bitmap frame = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(frame);
    canvas.drawColor(Color.rgb(245, 246, 247));
    root.draw(canvas);
    File file = new File("build/screenshots", screenshot + ".png");
    file.getParentFile().mkdirs();
    try (FileOutputStream output = new FileOutputStream(file)) {
      assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, output));
      Rect bounds = new Rect(0, 0, filter.getWidth(), filter.getHeight());
      ((ViewGroup) root).offsetDescendantRectToMyCoords(filter, bounds);
      int iconInk = 0, dotInk = 0, textInk = 0;
      int suffixStart = bounds.right - filter.getCompoundPaddingEnd() + filter.getCompoundDrawablePadding();
      for (int y = bounds.top; y < bounds.bottom; y++)
        for (int x = bounds.left; x < bounds.right; x++)
          if (Color.red(frame.getPixel(x, y)) < 180) {
            if (x < suffixStart) textInk++;
            else if (x < suffixStart + 7) dotInk++;
            else iconInk++;
          }
      assertTrue("Filter icon must be drawn in " + bounds, iconInk > 10);
      assertTrue("Filter separator must be drawn in " + bounds, dotInk > 0);
      assertTrue("Filter state must be drawn in " + bounds, textInk > 10);
    } finally {
      frame.recycle();
    }
  }

  private EditText findInput(View root) {
    if (root instanceof EditText) return (EditText)root;
    if (root instanceof ViewGroup) for (int i=0;i<((ViewGroup)root).getChildCount();i++) {
      EditText result=findInput(((ViewGroup)root).getChildAt(i));if(result!=null)return result;
    }
    return null;
  }
}
