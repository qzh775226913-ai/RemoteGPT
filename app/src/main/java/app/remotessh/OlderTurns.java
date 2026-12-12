package app.remotessh;

import java.util.*;
import java.util.function.BiConsumer;
import org.json.*;

/** Assemble one older page on the RPC reader. Only publish complete pages. */
final class OlderTurns {
  private final RpcClient rpc;
  private final JSONObject params;
  private final BiConsumer<JSONObject, Throwable> done;
  private final Set<String> cursors = new HashSet<>();
  private JSONObject page;
  private JSONArray turns;

  OlderTurns(RpcClient rpc, JSONObject params, BiConsumer<JSONObject, Throwable> done) {
    this.rpc=rpc; this.params=params; this.done=done;
  }
  void load() {
    JSONObject wire=HistoryProtocol.copy(params);
    try { wire.put("itemsView","notLoaded"); } catch (JSONException ignored) {}
    rpc.request("thread/turns/list",wire,(result,error) -> {
      if (error!=null) { fail(error); return; }
      page=result; turns=page.optJSONArray("data");
      if (turns==null) { fail(new JSONException("Missing turns")); return; }
      next(0);
    });
  }
  private void next(int index) {
    if (index>=turns.length()) { done.accept(page,null); return; }
    JSONObject turn=turns.optJSONObject(index);
    String id=ProviderCatalog.id(turn,"id");
    if (id.isEmpty()) { fail(new JSONException("Missing turn id")); return; }
    cursors.clear();
    items(index,id,"",new JSONArray());
  }
  private void items(int index,String id,String cursor,JSONArray items) {
    JSONObject wire=Json.obj("threadId",params.optString("threadId"),"turnId",id,
        "limit",32,"sortDirection","asc","deferOutput",Json.obj("commandExecution",true,"mcpToolCall",true));
    if (!cursor.isEmpty()) try { wire.put("cursor",cursor); } catch (JSONException ignored) {}
    rpc.request("thread/items/list",wire,(result,error) -> {
      if (error!=null) { fail(error); return; }
      String next=ProviderCatalog.id(result,"nextCursor");
      try {
        JSONArray data=result.getJSONArray("data");
        for (int i=0; i<data.length(); i++) {
          JSONObject row=data.getJSONObject(i);
          if (!id.equals(row.getString("turnId"))) throw new JSONException("Item belongs to a different turn");
          JSONObject item=row.getJSONObject("item");
          if (row.optBoolean("outputDeferred")) item.put("outputDeferred",true);
          items.put(item);
        }
        if (next.isEmpty()) turns.getJSONObject(index).put("items",items);
        else if (!cursors.add(next)) throw new JSONException("Repeated item cursor");
      } catch (JSONException invalid) { fail(invalid); return; }
      if (next.isEmpty()) next(index+1);
      else items(index,id,next,items);
    });
  }
  private void fail(Throwable error) {
    if (ProviderCatalog.methodMissing(error) || error instanceof RpcException && ((RpcException)error).code==-32602)
      rpc.request("thread/turns/list",params,done);
    else done.accept(null,error);
  }
}
