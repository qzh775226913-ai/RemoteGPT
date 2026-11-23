package app.remotessh;

import static org.junit.Assert.*;

import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class HostedSessionLaunchTest {
  private static final String FOLDER = "0123456789abcdef01234567";
  private static final String SOURCE = "0123456789abcdef0123456789abcdef";
  private final RemoteApp app = (RemoteApp) RuntimeEnvironment.getApplication();

  private HostedSessionLaunch launch(Profile profile, HostedSessionLaunch.Handoff handoff, String identity) {
    HostedSessionLaunch launch = new HostedSessionLaunch(profile, Set.of(profile.id), new byte[0], new byte[0], handoff);
    launch.acceptAttachment(Json.obj("method", "remote/attached", "params", Json.obj("folder", FOLDER, "identity", identity)));
    return launch;
  }

  private HostedSessionLaunch switchFromWifi(String newIdentity, boolean readOnly) {
    app.profile = new Profile();
    app.threadId = "origin-thread";
    app.readOnly = readOnly;
    app.draftText = "continue composing";
    app.draftFiles.add(new FileAttachment("notes.txt", "/fixture/notes.txt", 8));
    HostedSessionLaunch source = launch(app.profile, null, SOURCE);
    Profile target = new Profile();
    target.lastThread = "stale-profile-thread";
    HostedSessionLaunch.Handoff handoff = HostedSessionLaunch.capture(app, target, source);
    app.profile = target;
    app.threadId = "";
    app.draftText = "";
    app.draftFiles.clear();
    app.conversationStore.clear();
    return launch(target, handoff, newIdentity);
  }

  @Test public void sameAttachmentResumesOriginalWriterAndKeepsItsDraft() {
    HostedSessionLaunch target = switchFromWifi(SOURCE, false);
    JSONObject session = Json.obj("threads", new JSONArray().put("origin-thread"));
    assertEquals("origin-thread", target.restoreTarget(app, session, app.profile.lastThread));
    assertTrue(ReflectionHelpers.getField(app, "resumeAfterReconnect"));
    ConversationState original = app.conversationStore.get("origin-thread");
    assertEquals("continue composing", original.draft);
    assertEquals("/fixture/notes.txt", original.files.get(0).path);
    assertTrue(app.draftText.isEmpty());
    assertTrue(app.draftFiles.isEmpty());
  }

  @Test public void sameAttachmentPreservesReadOnlySelectionWithoutRequestingWrite() {
    HostedSessionLaunch target = switchFromWifi(SOURCE, true);
    JSONObject session = Json.obj("threads", new JSONArray().put("origin-thread"));
    assertEquals("origin-thread", target.restoreTarget(app, session, app.profile.lastThread));
    assertFalse(ReflectionHelpers.getField(app, "resumeAfterReconnect"));
  }

  @Test public void matchingFolderNameOnDifferentSourceKeepsTargetProfileSelection() {
    HostedSessionLaunch target = switchFromWifi("f".repeat(32), false);
    JSONObject session = Json.obj("threads", new JSONArray().put("origin-thread"));
    assertEquals("stale-profile-thread", target.restoreTarget(app, session, app.profile.lastThread));
    assertFalse(ReflectionHelpers.getField(app, "resumeAfterReconnect"));
    assertNull(app.conversationStore.get("origin-thread"));
  }
}
