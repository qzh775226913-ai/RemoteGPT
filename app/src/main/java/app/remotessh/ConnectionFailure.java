package app.remotessh;

import java.io.EOFException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Locale;

/** Keeps the actual failure separate from remote stderr, which may contain harmless warnings. */
final class ConnectionFailure {
  enum StreamEnd {
    UNKNOWN(0, ""),
    SSH_SESSION(R.string.diagnostic_ssh_session_ended, "SSH 会话已断开，未收到远端命令的退出码。"),
    SSH_EOF(R.string.diagnostic_ssh_eof, "SSH 底层连接的读取流已结束（EOF）。"),
    SSH_TIMEOUT(R.string.diagnostic_ssh_timeout, "SSH 等待传输数据超时。"),
    SSH_RESET(R.string.diagnostic_ssh_reset, "SSH 的 TCP 连接被重置或中止。"),
    SSH_UNREACHABLE(R.string.diagnostic_ssh_unreachable, "SSH 的 TCP 连接报告网络或主机不可达。"),
    SSH_ACCESS_DENIED(R.string.diagnostic_ssh_access_denied, "SSH 的 TCP 套接字操作被拒绝。"),
    SSH_PEER_DISCONNECT(R.string.diagnostic_ssh_peer_disconnect, "远端发送了 SSH 断开消息。"),
    SSH_PACKET(R.string.diagnostic_ssh_packet, "SSH 库拒绝了收到的数据包。"),
    HOSTED_CHANNEL(R.string.diagnostic_hosted_channel_ended, "远端托管连接通道已关闭。"),
    REMOTE_COMMAND(R.string.diagnostic_remote_command_ended, "远端启动命令已退出。");

    final int label;
    final String fallback;
    StreamEnd(int label, String fallback) { this.label = label; this.fallback = fallback; }
  }

  /** Select a local label without publishing the raw SSH library message. */
  static StreamEnd sshEnd(Throwable failure) {
    if (failure instanceof SocketTimeoutException) return StreamEnd.SSH_TIMEOUT;
    if (failure instanceof EOFException) return StreamEnd.SSH_EOF;
    if (failure instanceof NoRouteToHostException) return StreamEnd.SSH_UNREACHABLE;
    String message = failure == null ? null : failure.getMessage();
    if (message == null) return StreamEnd.SSH_SESSION;
    if (message.equals("End of IO Stream Read")) return StreamEnd.SSH_EOF;
    if (message.startsWith("SSH_MSG_DISCONNECT:")) return StreamEnd.SSH_PEER_DISCONNECT;
    if (message.equals("Packet corrupt") || message.equals("MAC Error")) return StreamEnd.SSH_PACKET;
    if (failure instanceof SocketException) {
      String lower = message.toLowerCase(Locale.ROOT);
      if (lower.contains("econnreset") || lower.contains("econnaborted") || lower.contains("epipe")
          || lower.contains("connection reset") || lower.contains("connection abort") || lower.contains("broken pipe"))
        return StreamEnd.SSH_RESET;
      if (lower.contains("enetunreach") || lower.contains("ehostunreach") || lower.contains("enetdown")
          || lower.contains("unreachable") || lower.contains("no route to host")) return StreamEnd.SSH_UNREACHABLE;
      if (lower.contains("eacces") || lower.contains("eperm") || lower.contains("permission denied")
          || lower.contains("operation not permitted")) return StreamEnd.SSH_ACCESS_DENIED;
      if (lower.contains("etimedout") || lower.contains("timed out")) return StreamEnd.SSH_TIMEOUT;
    }
    return StreamEnd.SSH_SESSION;
  }

  static Throwable unwrap(Throwable e) {
    while ((e instanceof java.util.concurrent.CompletionException
            || e instanceof java.util.concurrent.ExecutionException)
        && e.getCause() != null) e = e.getCause();
    return e;
  }

  static boolean isWriterConflict(Throwable failure) {
    Throwable cause = unwrap(failure);
    if (!(cause instanceof RpcException)) return false;
    RpcException error = (RpcException) cause;
    return "thread/resume".equals(error.method) && error.code == -32600
        && error.getMessage().toLowerCase(java.util.Locale.ROOT).contains("already has an active writer");
  }

  static String operation(String method) { return operation(method, false); }

  static String operation(String method, boolean localized) {
    switch (method) {
      case "thread/resume":
        return DiagnosticText.text(localized, R.string.diagnostic_resume_conversation, "接续对话");
      case "thread/read":
        return DiagnosticText.text(localized, R.string.diagnostic_read_history, "读取对话历史");
      case "thread/list":
        return DiagnosticText.text(localized, R.string.diagnostic_load_conversations, "加载对话列表");
      case "thread/start":
        return DiagnosticText.text(localized, R.string.diagnostic_create_conversation, "创建对话");
      case "turn/steer":
        return DiagnosticText.text(localized, R.string.diagnostic_steer, "发送引导消息");
      case "turn/start":
        return DiagnosticText.text(localized, R.string.diagnostic_send, "发送消息");
      case "turn/interrupt":
        return DiagnosticText.text(localized, R.string.diagnostic_stop, "停止回复");
      case "model/list":
        return DiagnosticText.text(localized, R.string.diagnostic_load_models, "加载模型");
      case "sftp/list":
        return DiagnosticText.text(localized, R.string.diagnostic_browse_directory, "浏览远端目录");
      case "sftp/mkdir":
        return DiagnosticText.text(localized, R.string.diagnostic_create_directory, "创建项目目录");
      default:
        return method;
    }
  }

  static String operationError(String method, org.json.JSONObject params, Throwable failure) { return operationError(method, params, failure, false); }

  static String operationError(String method, org.json.JSONObject params, Throwable failure, boolean localized) {
    Throwable e = unwrap(failure);
    String code =
        e instanceof RpcException
            ? String.valueOf(((RpcException) e).code)
            : e instanceof com.jcraft.jsch.SftpException
                ? "SFTP_" + ((com.jcraft.jsch.SftpException) e).id
                : e instanceof IllegalArgumentException
                    ? "INVALID_ARGUMENT"
                    : e instanceof java.net.SocketTimeoutException
                        ? "TIMEOUT"
                        : e.getMessage() != null && e.getMessage().contains("超时")
                            ? "RPC_TIMEOUT"
                            : "CLIENT_" + e.getClass().getSimpleName();
    boolean writerConflict = isWriterConflict(e);
    String headline = writerConflict
        ? DiagnosticText.text(localized, R.string.diagnostic_writer_conflict, "对话写入被占用 · ")
        : operation(method, localized) + DiagnosticText.text(localized, R.string.diagnostic_failed, "失败 · ");
    String result = headline + code
            + DiagnosticText.text(localized, R.string.diagnostic_operation, "\n\n操作：")
            + operation(method, localized)
            + (localized ? " (" : "（")
            + method
            + DiagnosticText.text(localized, R.string.diagnostic_error_code, "）\n错误代码：")
            + code
            + DiagnosticText.text(localized, R.string.diagnostic_reason, "\n原因：")
            + reason(e, localized);
    if (params.has("threadId")) result += DiagnosticText.text(localized, R.string.diagnostic_thread, "\n线程：") + params.optString("threadId");
    if (params.has("path")) result += DiagnosticText.text(localized, R.string.diagnostic_path, "\n路径：") + params.optString("path");
    if (e instanceof RpcException) {
      Object data = ((RpcException) e).data;
      if (data != null && data != org.json.JSONObject.NULL) result += DiagnosticText.text(localized, R.string.diagnostic_server_details, "\n服务器详情：") + data;
    }
    if (writerConflict)
      result +=
          DiagnosticText.text(localized, R.string.diagnostic_writer_guidance, "\n\nApp 会尝试以只读方式显示历史。即使对话空闲，原 Codex 进程仍可能持有写入权。请在原会话确认任务已完成，正常退出 Codex，再点接续。仅关闭 SSH 窗口可能会保留 tmux 中的会话。");
    else if (method.equals("thread/resume")) result += DiagnosticText.text(localized, R.string.diagnostic_resume_guidance, "\n\n当前对话已保留。可以刷新列表后重试，或在同一项目新建对话。");
    return result;
  }

  static String reason(Throwable error) { return reason(error, false); }

  static String reason(Throwable error, boolean localized) {
    error = unwrap(error);
    if (error instanceof RpcClient.MalformedMessage)
      return DiagnosticText.text(localized, R.string.diagnostic_invalid_rpc, "远端 JSON-RPC 格式无效");
    if (error instanceof RpcClient.StreamEnded)
      return DiagnosticText.text(localized, R.string.diagnostic_stream_end, "远端通信流已关闭，未收到退出原因。");
    String name = error.getClass().getSimpleName();
    String message = error.getMessage();
    if (name.equals("NetworkOnMainThreadException"))
      return DiagnosticText.text(localized, R.string.diagnostic_main_thread, "连接初始化失败：网络操作运行在主线程（NetworkOnMainThreadException）");
    return message == null || message.trim().isEmpty() ? name : name + ": " + message;
  }

  static boolean upstreamForbidden(String diagnostic) {
    return SshTransport.DIAGNOSTICS_WITHHELD_403.equals(diagnostic) || diagnostic != null && diagnostic.contains("403")
        && (diagnostic.contains("responses_websocket") || diagnostic.contains("backend-api/codex/responses"));
  }

  static String describe(Throwable error, String phase, int exitStatus, String stderr) { return describe(error, phase, exitStatus, stderr, false); }

  static String describe(Throwable error, String phase, int exitStatus, String stderr, boolean localized) {
    return describe(error, phase, exitStatus, stderr, false, false, StreamEnd.UNKNOWN, localized);
  }

  static String describe(Throwable error, String phase, int exitStatus, String stderr,
      boolean established, boolean hosted, StreamEnd ended, boolean localized) {
    if (stderr != null) stderr = stderr.replaceAll("\u001B\\[[0-?]*[ -/]*[@-~]", "");
    boolean withheld = SshTransport.DIAGNOSTICS_WITHHELD.equals(stderr)
        || SshTransport.DIAGNOSTICS_WITHHELD_403.equals(stderr);
    String title = established
        ? DiagnosticText.text(localized, R.string.diagnostic_connection_interrupted, "连接中断 · 远端会话通信")
        : DiagnosticText.text(localized, R.string.diagnostic_connection_failed, "连接失败 · ") + DiagnosticText.phase(localized, phase);
    String reason = reason(error, localized);
    if (unwrap(error) instanceof RpcClient.StreamEnded && ended != StreamEnd.UNKNOWN)
      reason = DiagnosticText.text(localized, ended.label, ended.fallback);
    String result = title + DiagnosticText.text(localized, R.string.diagnostic_connection_reason, "\n\n原因：") + reason;
    if (upstreamForbidden(stderr)) result += DiagnosticText.text(localized, R.string.diagnostic_upstream_guidance, "\n\n远端 Codex 连接模型服务时收到 HTTP 403。请在相同远端账号下检查 Codex 登录状态、账户访问权限及代理或网络策略。");
    else if (established && hosted) result += DiagnosticText.text(localized, R.string.diagnostic_hosted_reconnect, "\n\n重连会尝试恢复仍在远端运行的会话。");
    if (phase.contains("TCP") || reason(error).contains("ConnectException") || reason(error).contains("UnknownHostException"))
      result += DiagnosticText.text(localized, R.string.diagnostic_tcp_guidance, "\n\n尚未进入 SSH 身份认证。请核对目标地址和端口；若同手机其他 SSH 客户端能连接同一地址，检查 Tailscale → 头像 → 按应用分流，确保 Remote（app.remotessh）未被排除，并检查系统是否禁止本应用联网。也可重新连接 Tailscale 后重试。");
    else if (phase.contains("SSH")) result += DiagnosticText.text(localized, R.string.diagnostic_ssh_guidance, "\n\n如使用 Tailscale：确认手机 VPN 已连接、主机在线、访问规则允许目标端口。MagicDNS 解析失败可改填 100.x 地址；普通 SSH 用密码/私钥，Tailscale SSH 用免密码方式。若要求重新验证，请打开 Tailscale App 完成验证后重试。");
    if (exitStatus >= 0) result += DiagnosticText.text(localized, R.string.diagnostic_exit_code, "\n远端退出码：") + exitStatus;
    if (exitStatus == 127) result += stderr != null && stderr.contains("python3")
        ? DiagnosticText.text(localized, R.string.diagnostic_python_guidance, "\nSSH 已连接，但找不到 python3。请在同一 SSH 账号安装 Python 3.8 或以上并加入非交互 PATH，或手动关闭远端持久会话后重连。")
        : DiagnosticText.text(localized, R.string.diagnostic_program_guidance, "\nSSH 已连接，但远端 shell 找不到启动程序。请在相同远端账号的终端执行 command -v codex，将输出的绝对路径填入启动命令（例如 /opt/homebrew/bin/codex app-server）。如果没有输出，需要先在该账号安装 Codex。");
    if (withheld) result += DiagnosticText.text(localized, R.string.diagnostic_output_withheld, "\n\n为保护认证信息，已隐藏可能含有敏感内容的远端诊断输出。");
    else if (stderr != null && !stderr.trim().isEmpty())
      result += DiagnosticText.text(localized, R.string.diagnostic_remote_output, "\n\n远端诊断输出（警告不一定是失败原因）：\n") + stderr.trim();
    return result;
  }
}
