package app.remotessh;

import android.text.InputType;
import android.widget.*;
import java.math.BigDecimal;
import java.util.*;
import org.json.*;

/** Native MCP primitive form, retaining JSON types and validating constraints before acceptance. */
final class ElicitationForm {
  final LinearLayout view;

  private final Map<String, JSONObject> fields = new LinkedHashMap<>();
  private final Map<String, EditText> inputs = new LinkedHashMap<>();
  private final Map<String, List<CompoundButton>> options = new LinkedHashMap<>();
  private final Map<String, List<String>> values = new LinkedHashMap<>();
  private final Set<String> required = new HashSet<>();
  private boolean supported = true;

  ElicitationForm(DialogUi ui, JSONObject schema, JSONObject saved) {
    view = ui.column();
    if (!schema.optString("type", "object").equals("object") || schema.optJSONObject("properties") == null) supported = false;
    JSONArray must = schema.optJSONArray("required");
    if (must != null) for (int i = 0; i < must.length(); i++) required.add(must.optString(i));
    JSONObject props = Json.object(schema, "properties");
    if (props.length() > 64) supported = false;
    Iterator<String> names = props.keys();
    while (supported && names.hasNext()) {
      String name = names.next(); JSONObject field = props.optJSONObject(name);
      if (field == null) { supported = false; break; }
      for (String keyword : new String[]{"$ref", "allOf", "anyOf", "pattern", "if", "dependentRequired"})
        if (field.has(keyword)) supported = false;
      fields.put(name, field);
      String title = ProviderCatalog.id(field, "title"); if (title.isEmpty()) title = name;
      TextView label = ui.text(title + (required.contains(name) ? " *" : ""), 16, ui.fg);
      label.setTextIsSelectable(true); view.addView(label);
      String description = ProviderCatalog.id(field, "description");
      if (!description.isEmpty()) { TextView detail = ui.text(description, 13, ui.muted); detail.setTextIsSelectable(true); view.addView(detail); }
      Object initial = saved != null && saved.has(name) ? saved.opt(name) : field.opt("default");
      String type = field.optString("type");
      JSONObject choices = type.equals("array") ? Json.object(field, "items") : field;
      JSONArray enums = choices.optJSONArray("enum"), titled = choices.optJSONArray(type.equals("array") ? "anyOf" : "oneOf");
      if (type.equals("boolean") || enums != null || titled != null) {
        List<String> ids = new ArrayList<>(), labels = new ArrayList<>();
        if (type.equals("boolean")) { ids.add("true"); ids.add("false"); labels.add(UiText.get(R.string.ui_yes)); labels.add(UiText.get(R.string.ui_no)); }
        else if (enums != null) {
          JSONArray titles = choices.optJSONArray("enumNames");
          for (int i = 0; i < enums.length(); i++) { ids.add(enums.optString(i)); labels.add(titles == null ? enums.optString(i) : titles.optString(i, enums.optString(i))); }
        } else for (int i = 0; i < titled.length(); i++) {
          JSONObject option = titled.optJSONObject(i);
          if (option == null || option.isNull("const")) { supported = false; break; }
          ids.add(option.optString("const")); labels.add(option.optString("title", option.optString("const")));
        }
        List<CompoundButton> buttons = new ArrayList<>();
        LinearLayout container = type.equals("array") ? ui.column() : new RadioGroup(ui.activity);
        for (int i = 0; i < ids.size(); i++) {
          CompoundButton button = type.equals("array") ? new CheckBox(ui.activity) : new RadioButton(ui.activity);
          button.setId(android.view.View.generateViewId()); button.setText(labels.get(i)); button.setTextColor(ui.fg);
          container.addView(button); buttons.add(button);
          if (contains(initial, ids.get(i))) button.setChecked(true);
        }
        view.addView(container); options.put(name, buttons); values.put(name, ids);
      } else if (type.equals("string") || type.equals("number") || type.equals("integer")) {
        EditText input = new EditText(ui.activity); input.setTextColor(ui.fg);
        input.setInputType(type.equals("string") ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            : InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED | (type.equals("number") ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        if (secret(field)) input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (initial != null && initial != JSONObject.NULL) input.setText(String.valueOf(initial));
        input.setSaveEnabled(false); view.addView(input); inputs.put(name, input);
      } else supported = false;
    }
    if (!fields.keySet().containsAll(required)) supported = false;
    if (!supported) view.addView(ui.text(UiText.get(R.string.ui_form_unsupported), 14, ui.muted));
  }

  private static boolean contains(Object value, String id) {
    if (value instanceof JSONArray) {
      JSONArray all = (JSONArray) value;
      for (int i = 0; i < all.length(); i++) if (id.equals(all.optString(i))) return true;
      return false;
    }
    return value != null && id.equals(String.valueOf(value));
  }
  static boolean secret(JSONObject field) { return field.optBoolean("writeOnly") || field.optBoolean("isSecret") || field.optString("format").equals("password"); }

  boolean supported() { return supported; }
  JSONObject saved() { return collect(false); }
  JSONObject answer() { return supported ? collect(true) : null; }
  private JSONObject collect(boolean validate) {
    JSONObject answer = new JSONObject(); boolean valid = true;
    for (Map.Entry<String, JSONObject> entry : fields.entrySet()) {
      String name = entry.getKey(); JSONObject field = entry.getValue();
      if (!validate && secret(field)) continue;
      String type = field.optString("type"); Object value = null;
      EditText input = inputs.get(name);
      if (input != null) {
        String raw = input.getText().toString(); input.setError(null);
        if (!raw.isEmpty()) {
          try { value = type.equals("string") ? raw : new BigDecimal(raw); }
          catch (NumberFormatException error) { valid = false; }
        }
      } else if (options.containsKey(name)) {
        List<CompoundButton> buttons = options.get(name); List<String> ids = values.get(name);
        JSONArray selected = new JSONArray();
        for (int i = 0; i < buttons.size(); i++) if (buttons.get(i).isChecked()) selected.put(ids.get(i));
        if (type.equals("array")) value = selected.length() == 0 && !required.contains(name) ? null : selected;
        else if (selected.length() > 0) value = type.equals("boolean") ? Boolean.valueOf(selected.optString(0)) : selected.optString(0);
      }
      boolean fieldValid = (value != null || !required.contains(name)) && validValue(field, value);
      if (validate && !fieldValid) {
        valid = false;
        if (input != null) input.setError(UiText.get(R.string.ui_form_invalid));
      }
      if (value != null) try { answer.put(name, value); } catch (JSONException error) { valid = false; }
    }
    return validate && !valid ? null : answer;
  }

  static boolean validValue(JSONObject field, Object value) {
    if (value == null) return true;
    if (value instanceof BigDecimal) {
      BigDecimal number = (BigDecimal) value;
      if (field.optString("type").equals("integer") && number.stripTrailingZeros().scale() > 0) return false;
      try {
        return (field.isNull("minimum") || number.compareTo(new BigDecimal(field.getString("minimum"))) >= 0)
            && (field.isNull("maximum") || number.compareTo(new BigDecimal(field.getString("maximum"))) <= 0);
      } catch (JSONException | NumberFormatException error) { return false; }
    }
    if (value instanceof JSONArray) {
      int size = ((JSONArray) value).length();
      return size >= field.optInt("minItems", 0) && size <= field.optInt("maxItems", Integer.MAX_VALUE);
    }
    if (value instanceof String) {
      String s = (String) value; int size = s.codePointCount(0, s.length());
      if (size < field.optInt("minLength", 0) || size > field.optInt("maxLength", Integer.MAX_VALUE)) return false;
      switch (field.optString("format")) {
        case "email": return android.util.Patterns.EMAIL_ADDRESS.matcher(s).matches();
        case "uri": try { return new java.net.URI(s).isAbsolute(); } catch (Exception error) { return false; }
        case "date": try { java.time.LocalDate.parse(s); return true; } catch (Exception error) { return false; }
        case "date-time": try { java.time.OffsetDateTime.parse(s); return true; } catch (Exception error) { return false; }
        default: return true;
      }
    }
    return true;
  }
}
