package app.remotessh;

import android.content.res.AssetManager;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Deploys the hosted launcher and verifies continuity across authenticated SSH routes. */
final class HostedSessionLaunch {
  private static final String HOST = "remote_session.py", ROUTE = "remote_session_route.py",
      WRITER = "remote_session_writer.py";
  private final byte[] hostScript, routeScript, writerScript;
  private final String targetThread;
  private String deployedHost = "";
  private final Profile profile;
  private final Set<String> legacyIds;
  private Handoff handoff;
  private volatile Attachment attached;
  private boolean attachmentReported;

  private static final class Attachment {
    final String folder, identity, source;
    Attachment(String folder, String identity, String source) {
      this.folder = folder;
      this.identity = identity;
      this.source = source;
    }
    boolean sameSource(Attachment other) {
      return other != null && (source.isEmpty() || other.source.isEmpty()
          ? folder.equals(other.folder) && identity.equals(other.identity) : source.equals(other.source));
    }
  }

  static final class Handoff {
    private final Attachment source;
    private final ConversationState conversation;
    private Handoff(Attachment source, ConversationState conversation) {
      this.source = source;
      this.conversation = conversation;
    }
  }

  static Handoff capture(RemoteApp app, Profile target, HostedSessionLaunch previous) {
    if (!target.persistent || app.profile == null || !app.profile.persistent
        || previous == null || previous.attached == null || !previous.profile.id.equals(app.profile.id)
        || target.id.equals(app.profile.id)) return null;
    app.checkpoint();
    return new Handoff(previous.attached, app.threadId.isEmpty() ? null : app.conversationStore.get(app.threadId));
  }

  static HostedSessionLaunch load(AssetManager assets, Vault vault, String previousId,
      Profile profile, Handoff handoff, String targetThread) throws IOException {
    Set<String> ids = new LinkedHashSet<>();
    synchronized (vault) {
      if (!previousId.isEmpty() && !previousId.equals(profile.id)) ids.add(previousId);
      for (Profile candidate : vault.profiles)
        if (candidate.user.equals(profile.user) && candidate.command.equals(profile.command)
            && !profile.lastThread.isEmpty() && candidate.lastThread.equals(profile.lastThread)
            && !candidate.id.equals(profile.id)) ids.add(candidate.id);
      ids.add(profile.id);
      for (Profile candidate : vault.profiles) ids.add(candidate.id);
    }
    return new HostedSessionLaunch(profile, ids, read(assets, HOST), read(assets, ROUTE),
        read(assets, WRITER), handoff, targetThread);
  }

  HostedSessionLaunch(Profile profile, Set<String> legacyIds, byte[] hostScript, byte[] routeScript,
      byte[] writerScript, Handoff handoff, String targetThread) {
    this.profile = profile;
    this.legacyIds = legacyIds;
    this.hostScript = hostScript;
    this.routeScript = routeScript;
    this.writerScript = writerScript;
    this.handoff = handoff;
    this.targetThread = targetThread;
  }

  private static byte[] read(AssetManager assets, String name) throws IOException {
    try (InputStream input = assets.open(name); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
      MediaFiles.copy(input, bytes, 65536);
      return bytes.toByteArray();
    }
  }

  JSONArray identities() { return new JSONArray(legacyIds); }

  String command(ChannelSftp files) throws Exception {
    String root = files.getHome() + "/.remote-gpt";
    privateDirectory(files, root);
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] hostHash = digest.digest(hostScript);
    byte[] routeHash = digest.digest(routeScript);
    digest.update(hostHash);
    digest.update(routeHash);
    String hash = Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest(writerScript));
    String directory = root + "/host-" + hash;
    privateDirectory(files, directory);
    install(files, directory + "/" + ROUTE, routeScript);
    install(files, directory + "/" + WRITER, writerScript);
    String host = directory + "/" + HOST;
    install(files, host, hostScript);
    deployedHost = host;
    String thread = handoff != null && handoff.conversation != null ? handoff.conversation.threadId : targetThread;
    JSONObject args = Json.obj("identities", identities(), "threadId", thread);
    if (handoff != null) args = Json.obj("identities", identities(), "threadId", thread,
        "folder", handoff.source.folder, "identity", handoff.source.identity);
    return "python3 " + SshTransport.quote(host) + " " + SshTransport.quote(args.toString())
        + " " + SshTransport.quote(profile.command);
  }

  String writerProbe(String folder, String thread) {
    if (deployedHost.isEmpty() || !folder.matches("[0-9a-f]{24}")) return "";
    return "python3 " + SshTransport.quote(deployedHost) + " --alternate-writer "
        + SshTransport.quote(folder) + " " + SshTransport.quote(thread);
  }

  private static void privateDirectory(ChannelSftp files, String path) throws SftpException {
    try { files.stat(path); }
    catch (SftpException missing) {
      if (missing.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw missing;
      try { files.mkdir(path); }
      catch (SftpException concurrentCreate) {
        if (!files.stat(path).isDir()) throw concurrentCreate;
      }
    }
    files.chmod(0700, path);
  }

  private static void install(ChannelSftp files, String path, byte[] content) throws SftpException {
    try { files.stat(path); return; }
    catch (SftpException missing) {
      if (missing.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw missing;
    }
    String temporary = path + "." + UUID.randomUUID();
    try {
      files.put(new ByteArrayInputStream(content), temporary);
      files.chmod(0600, temporary);
      try { files.rename(temporary, path); }
      catch (SftpException concurrentInstall) { files.stat(path); }
    } finally {
      try { files.rm(temporary); }
      catch (SftpException ignored) { }
    }
  }

  boolean acceptAttachment(JSONObject event) {
    if (event.has("id") || !event.optString("method").equals("remote/attached")) return false;
    if (!attachmentReported) {
      attachmentReported = true;
      JSONObject params = Json.object(event, "params");
      String folder = params.optString("folder"), identity = params.optString("identity");
      String source = params.optString("source");
      if (folder.matches("[0-9a-f]{24}") && identity.matches("[0-9a-f]{32}"))
        attached = new Attachment(folder, identity, source.matches("[0-9a-f]{32}") ? source : "");
    }
    return true;
  }

  String restoreTarget(RemoteApp app, JSONObject session, String fallback) {
    Handoff prior = handoff;
    handoff = null;
    if (prior == null || !prior.source.sameSource(attached) || prior.conversation == null) return fallback;
    ConversationState previous = prior.conversation;
    app.inConversation(previous.threadId, () -> previous.applyDraft(app));
    JSONArray baselineThreads = session.optJSONArray("threads");
    if (!previous.readOnly && baselineThreads != null)
      for (int n = 0; n < baselineThreads.length(); n++)
        if (previous.threadId.equals(baselineThreads.optString(n))) {
          app.resumeHostedWriter();
          break;
        }
    return previous.threadId;
  }
}
