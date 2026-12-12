package app.remotessh;

import static org.junit.Assert.*;
import android.app.Activity;
import android.widget.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35)
public class Protocol177InteractionTest {
  private DialogUi ui() { return new DialogUi(Robolectric.buildActivity(Activity.class).setup().get(),0,1,2,3,4); }

  @Test public void freshHumanDecisionsStayVisibleDuringForcedApproval() {
    RemoteApp app=(RemoteApp)RuntimeEnvironment.getApplication();
    app.connected=true; app.profile=new Profile(); app.threadId="A";
    assertTrue(app.forcedApprovals.enable("A"));
    JSONObject req=Json.obj("id",123,"method","item/commandExecution/requestApproval",
        "params", Json.obj("threadId","A","kind","humanCommand","approvalId","callback"));
    app.approvals.add(req);
    assertSame(req,app.visibleApproval());
    assertFalse(ServerInteraction.automatic(req));
    assertFalse(ServerInteraction.decisionAllowed(req,"acceptForSession"));
    assertTrue(ServerInteraction.decisionAllowed(req,"accept"));
    assertFalse(ServerInteraction.supported(Json.obj("method","mcpServer/elicitation/request","params",Json.obj("mode","openai/userVerification"))));
  }
  @Test public void selectedPermissionsNeverIncludeUncheckedAccess() throws Exception {
    PermissionGrantForm form=new PermissionGrantForm(ui(),Json.obj("network",Json.obj("enabled",true),
        "fileSystem",Json.obj("read",new JSONArray().put("/a"),"write",new JSONArray().put("/b"))));
    assertEquals(0,form.result().getJSONObject("permissions").length());
    ((CheckBox)form.view.getChildAt(1)).setChecked(true);
    JSONObject grant=form.result();
    assertEquals("turn",grant.getString("scope"));
    assertEquals("{\"fileSystem\":{\"read\":[\"/a\"]}}",grant.getJSONObject("permissions").toString().replace("\\/","/"));
    JSONObject p=PermissionMode.DEFAULT.startParams();
    PermissionMode.applyProfile(p,":workspace");
    assertFalse(p.has("sandbox")); assertEquals(":workspace",p.getString("permissions"));
  }
  @Test public void typedFormValidatesRequiredFieldsAndDoesNotSavePasswords() throws Exception {
    JSONObject fields=Json.obj("count",Json.obj("type","integer","minimum",1,"maximum",5),
        "secret",Json.obj("type","string","format","password"),"ok",Json.obj("type","boolean","default",false));
    ElicitationForm form=new ElicitationForm(ui(),Json.obj("type","object","properties",fields,"required",new JSONArray().put("count")),null);
    assertNull(form.answer());
    EditText count=(EditText)form.view.getChildAt(1); count.setText("8"); assertNull(form.answer());
    count.setText("4"); ((EditText)form.view.getChildAt(3)).setText("temporary");
    assertTrue(form.answer().get("count") instanceof Number); assertEquals(false,form.answer().get("ok"));
    assertFalse(form.saved().has("secret"));
    assertFalse(ServerRequestDialog.browserUrl("javascript:alert(1)"));
    assertTrue(ServerRequestDialog.browserUrl("https://example.org/verify"));
  }
}
