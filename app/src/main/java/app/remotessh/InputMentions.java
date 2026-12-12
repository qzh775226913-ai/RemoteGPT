package app.remotessh;

import java.util.*;
import org.json.*;

/** Only explicit directory selections can attach a structured skill or plugin to a draft. */
final class InputMentions {
  final Map<String,JSONObject> selected = new LinkedHashMap<>();

  String insert(String draft, String type, String name, String path) {
    if (name.isEmpty() || path.isEmpty()) return draft;
    String label = (type.equals("skill") ? "$" : "@") + name;
    String token = "[" + label + "](" + path + ")";
    selected.put(token, Json.obj("type",type,"name",name,"path",path));
    if (draft.contains(token)) return draft;
    return (draft.isEmpty() ? "" : draft + " ") + token + " ";
  }

  void append(JSONArray input, String text) {
    for (Map.Entry<String,JSONObject> entry : selected.entrySet())
      if (text.contains(entry.getKey())) input.put(entry.getValue());
  }

  void retain(String text, String pending) {
    selected.keySet().removeIf(token -> !text.contains(token) && !pending.contains(token));
  }
}
