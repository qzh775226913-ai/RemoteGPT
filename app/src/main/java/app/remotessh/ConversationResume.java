package app.remotessh;

import java.util.function.Consumer;
import org.json.JSONObject;

/** Coordinates a resume that replaces the selected conversation's initial history read. */
final class ConversationResume {
  private final RemoteApp app;
  private volatile Object openingHistory;

  ConversationResume(RemoteApp app) { this.app = app; }

  void beginHistory(boolean selected) { openingHistory = selected ? new Object() : null; }

  boolean finishHistory() {
    boolean wasReading = openingHistory != null;
    openingHistory = null;
    return wasReading;
  }

  boolean canInterruptHistory() {
    return openingHistory != null && app.threadId.equals(app.loadingThread)
        && app.connected && !app.attaching && !app.isRestartingRemote();
  }

  Object historyRequest(String method, String thread) {
    return method.equals("thread/read") && thread.equals(app.loadingThread) ? openingHistory : null;
  }

  boolean accepts(Object request) { return request == null || request == openingHistory; }

  void request(String id, boolean replacingHistory, Consumer<JSONObject> success) {
    Runnable resume = () -> app.request("thread/resume", Json.obj("threadId", id), success);
    if (replacingHistory && app.currentTransport() != null && !app.remoteRunning) {
      for (int i = 0; i < app.threads.length(); i++) {
        JSONObject summary = app.threads.optJSONObject(i);
        if (summary == null || !id.equals(summary.optString("id"))) continue;
        rememberMetadata(summary, ProviderCatalog.id(summary, "modelProvider"));
        break;
      }
      if (app.modelProvider.isEmpty() && !app.remoteRunning) {
        app.requestQuiet("thread/read", Json.obj("threadId", id, "includeTurns", false), metadata -> {
          rememberMetadata(Json.object(metadata, "thread"), ProviderCatalog.threadProvider(metadata));
          resume.run();
        }, ignored -> resume.run());
        return;
      }
    }
    resume.run();
  }

  private void rememberMetadata(JSONObject thread, String provider) {
    if (!provider.isEmpty()) app.modelProvider = provider;
    String status = Json.object(thread, "status").optString("type");
    if (!status.isEmpty()) app.remoteRunning = status.equals("active");
  }

  void readOrReconnectWriter(String id, boolean restoring) {
    SshTransport transport = app.currentTransport();
    String folder = app.hostedSessionFolder();
    if (transport == null || folder.isEmpty() || app.conversationStore.isScoped()
        || !id.equals(app.loadingThread) || restoring) {
      app.readThread(id);
      return;
    }
    int generation = app.connectionGeneration();
    app.executeBackground(() -> {
      boolean alternate = transport.hasAlternateWriter(folder, id);
      app.main.post(() -> {
        if (generation != app.connectionGeneration()) return;
        if (alternate && id.equals(app.threadId) && id.equals(app.loadingThread) && !app.attaching) {
          app.busy = false;
          app.reconnectAndResume();
        } else app.inConversation(id, () -> app.readThread(id));
      });
    });
  }
}
