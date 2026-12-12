package app.remotessh;

import static org.junit.Assert.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class Protocol177RuntimeTest {
  @Test public void spendUsesExactAmountAndUnlimitedDoesNotPretendToBeAPercentage() {
    UsageLimits limits=new UsageLimits();
    limits.update(Json.obj("rateLimits",Json.obj("individualLimit",Json.obj("unit","usd","used","12.340000001","limit","unlimited","remainingPercent",100))),true);
    assertTrue(limits.details().contains("12.340000001 USD"));
    assertFalse(limits.summary().contains("%"));
    assertTrue(limits.summary().contains("∞"));
    limits.update(Json.obj("rateLimits",Json.obj("individualLimit",Json.obj("unit","usd","used","0","limit","0","remainingPercent",0))),true);
    assertTrue(limits.summary().contains("0%"));
    assertFalse(limits.summary().contains("∞"));
  }

  @Test public void independentGatesRetainAnAllowedTierWhenFastIsDisabled() {
    ModelSettings settings=ModelSettings.load(req -> {
      switch(req.optString("method")) {
        case "config/read": return Json.obj("config",Json.obj("features",Json.obj("fast_mode",false)));
        case "configRequirements/read": return Json.obj("supportsIndependentSpeedModes",true);
        default: return Json.obj("data",new JSONArray().put(Json.obj("name","ultrafast_mode","enabled",true)));
      }
    },"/project");
    assertFalse(settings.allowed("priority","/project"));
    assertTrue(settings.allowed("ultrafast","/project"));
    assertTrue(settings.allowed("flex","/project"));
    settings.independentSpeed=false;
    assertFalse(settings.allowed("ultrafast","/project"));
  }

  @Test public void scopedSettingsAndProgressDoNotOverwriteSelectionsOrLeak() {
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.profile=new Profile(); app.threadId="a"; app.remoteVersion.running="0.177.1";
    app.model="next"; app.serviceTier="default"; app.turnId="active";
    ThreadActivity activity=app.runtime.activity;
    activity.event(app,"thread/settings/updated",Json.obj("threadSettings",Json.obj("model","server","effort","high","serviceTier","ultrafast")));
    assertEquals("next",app.model); assertEquals("default",app.serviceTier);
    assertEquals("server",app.effectiveModel); assertEquals("ultrafast",app.effectiveServiceTier);
    activity.event(app,"model/safetyBuffering/updated",Json.obj("turnId","active","showBufferingUi",true));
    assertNotNull(activity.buffering);
    activity.event(app,"model/safetyBuffering/updated",Json.obj("turnId","old","showBufferingUi",false));
    assertNotNull(activity.buffering);
    UsageLimits limits=app.quotas.current();
    try {
      app.inConversation("b",()->{
        assertNull(app.runtime.activity.buffering);
        assertNotSame(limits,app.quotas.current());
        throw new IllegalStateException();
      });
      fail();
    } catch(IllegalStateException expected) { assertSame(activity,app.runtime.activity); }
    assertSame(limits,app.quotas.current());
    activity.event(app,"model/safetyBuffering/updated",Json.obj("turnId","active","showBufferingUi",false));
    assertNull(activity.buffering);
    activity.snapshot(Json.obj("thread",Json.obj("canAcceptDirectInput",false)));
    app.connected=true; app.readOnly=true;
    assertFalse(app.canResumeCurrentThread()); assertFalse(app.contextCompaction.canStart());
  }
}
