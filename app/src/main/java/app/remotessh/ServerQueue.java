package app.remotessh;

import java.util.*;
import org.json.*;

/** An explicit transfer to the server. Never copy a submitted input into the local auto-send queue. */
final class ServerQueue {
  boolean pending, uncertain;
  int count;

  static final class Submission {
    final String text;
    final List<String> images;
    final List<FileAttachment> files;
    final JSONObject params;
    Submission(RemoteApp app) {
      text = app.draftText;
      images = new ArrayList<>(app.draftImages); files = new ArrayList<>(app.draftFiles);
      JSONArray input = new JSONArray();
      String body = FileAttachment.message(text.trim(),files);
      if (!body.isEmpty()) input.put(Json.obj("type","text","text",body));
      app.runtime.mentions.append(input, text);
      for (String path : images) input.put(Json.obj("type","localImage","path",path));
      params = Json.obj("threadId",app.threadId,"clientUserMessageId",UUID.randomUUID().toString(),"input",input);
    }
    void accepted(RemoteApp app) {
      if (text.equals(app.draftText)) app.draftText="";
      app.draftImages.removeAll(images); app.draftFiles.removeAll(files);
      for (String image : images) app.draftImagePreviews.remove(image);
    }
  }

  boolean add(RemoteApp app, Runnable complete) {
    if (pending || uncertain || app.attaching || app.steering || app.runtime.changingThread
        || app.replaying || app.runtime.archived || app.isRestartingRemote()
        || !app.connected || app.threadId.isEmpty() || app.recoveryInProgress() || app.readOnly
        || !app.queuedMessage().isEmpty() || !app.runtime.activity.directInput) return false;
    Submission transfer = new Submission(app);
    if (transfer.params.optJSONArray("input").length()==0) return false;
    pending=true; app.changed();
    app.requestQuiet("thread/queue/add", transfer.params, response -> {
      pending=false;
      JSONObject queued = response.optJSONObject("queuedSubmission");
      if (queued != null && !ProviderCatalog.id(queued,"id").isEmpty()
          && transfer.params.optString("clientUserMessageId").equals(queued.optString("clientUserMessageId"))) {
        transfer.accepted(app); count++;
      } else uncertain=true;
      complete.run(); app.changed();
    }, error -> {
      pending=false;
      uncertain=!(ConnectionFailure.unwrap(error) instanceof RpcException);
      app.error = UiText.get(ProviderCatalog.methodMissing(error) ? R.string.ui_queue_local : R.string.ui_queue_failed);
      complete.run(); app.changed();
    });
    return true;
  }

  static String preview(JSONObject row) {
    JSONArray input = row.optJSONArray("input");
    StringBuilder value = new StringBuilder();
    if (input != null) for (int i=0; i<input.length(); i++) {
      JSONObject part=input.optJSONObject(i);
      if (part == null) continue;
      if (value.length()>0) value.append('\n');
      value.append(part.optString("text",part.optString("name",part.optString("path",part.optString("type")))));
    }
    return value.toString();
  }
  static JSONArray front(List<JSONObject> rows, String id) {
    JSONArray order = new JSONArray().put(id);
    for (JSONObject row : rows) if (!id.equals(row.optString("id"))) order.put(row.optString("id"));
    return order;
  }
}
