package app.remotessh;

import static org.junit.Assert.*;

import java.io.*;
import java.util.concurrent.CompletionException;
import org.junit.Test;

public class ConnectionFailureTest {
  @Test public void websocketForbiddenIsNotMisdiagnosedAsSshAuthentication() {
    String diagnostic = "\u001b[31mERROR responses_websocket: HTTP error: 403 Forbidden, url: wss://chatgpt.com/backend-api/codex/responses";
    assertTrue(ConnectionFailure.upstreamForbidden(diagnostic));
    assertFalse(ConnectionFailure.upstreamForbidden("[UNDICI-EHPA] Warning"));
    String message = ConnectionFailure.describe(new EOFException("exited"), "远端协议握手 / 通信", -1, diagnostic);
    assertTrue(message.contains("远端 Codex 连接模型服务时收到 HTTP 403"));
    assertTrue(message.contains("代理或网络策略"));assertFalse(message.contains("手机 SSH 密码"));
    assertFalse(message.contains("\u001b"));
  }

  @Test
  public void exceptionWithoutMessageKeepsItsType() {
    assertEquals("IOException", ConnectionFailure.reason(new IOException()));
  }

  @Test
  public void diagnosticWarningDoesNotReplaceActualFailure() {
    String result =
        ConnectionFailure.describe(
            new EOFException("process exited"), "远端协议握手", 127, "[UNDICI-EHPA] Warning");
    assertTrue(result.contains("EOFException: process exited"));
    assertTrue(result.contains("退出码：127"));
    assertTrue(result.indexOf("原因：") < result.indexOf("[UNDICI-EHPA]"));
    assertTrue(result.contains("绝对路径"));
  }

  @Test
  public void unwrapsFutureWithoutDiscardingMeaningfulException() {
    assertEquals(
        "IOException: connection reset",
        ConnectionFailure.reason(new CompletionException(new IOException("connection reset"))));
  }
  @Test public void tcpFailureExplainsRoutingBeforeAuthentication() {
    String message = ConnectionFailure.describe(new com.jcraft.jsch.JSchException("java.net.ConnectException: ECONNABORTED"), "连接主机（TCP）", -1, "");
    assertTrue(message.contains("尚未进入 SSH 身份认证"));
    assertTrue(message.contains("按应用分流"));
    assertFalse(message.contains("用免密码方式"));
  }
  @Test public void pythonExitDoesNotSuggestInstallingCodex() {
    String message = ConnectionFailure.describe(new EOFException("exited"), "远端协议握手", 127, "sh: python3: command not found");
    assertTrue(message.contains("Python 3.8"));
    assertFalse(message.contains("command -v codex"));
  }

  @Test public void establishedStreamEndDistinguishesTransportFromCommandExit() {
    RpcClient.StreamEnded eof = new RpcClient.StreamEnded();
    String phase = "远端协议握手 / 通信";
    String unknown = ConnectionFailure.describe(eof, phase, -1, "", true, true,
        ConnectionFailure.StreamEnd.UNKNOWN, false);
    assertTrue(unknown.startsWith("连接中断 · 远端会话通信"));
    assertTrue(unknown.contains("未收到退出原因"));
    assertTrue(unknown.contains("重连会尝试恢复"));
    assertFalse(unknown.contains("启动命令已退出"));

    String transport = ConnectionFailure.describe(eof, phase, -1, "", true, true,
        ConnectionFailure.StreamEnd.SSH_SESSION, false);
    assertTrue(transport.contains("SSH 会话已断开"));
    assertFalse(transport.contains("启动命令已退出"));

    String hosted = ConnectionFailure.describe(eof, phase, 0, "", true, true,
        ConnectionFailure.StreamEnd.HOSTED_CHANNEL, false);
    assertTrue(hosted.contains("远端托管连接通道已关闭"));
    assertFalse(hosted.contains("启动命令已退出"));

    String command = ConnectionFailure.describe(eof, phase, 1, "", true, false,
        ConnectionFailure.StreamEnd.REMOTE_COMMAND, false);
    assertTrue(command.contains("远端启动命令已退出"));
    assertFalse(command.contains("重连会尝试恢复"));
  }

  @Test public void redactedUpstreamForbiddenStillBlocksAutomaticRetry() {
    assertTrue(ConnectionFailure.upstreamForbidden(SshTransport.DIAGNOSTICS_WITHHELD_403));
    assertFalse(ConnectionFailure.upstreamForbidden(SshTransport.DIAGNOSTICS_WITHHELD));
  }

  @Test public void transportClassificationDistinguishesSocketAndPeerFailuresWithoutRawMessages() {
    assertEquals(ConnectionFailure.StreamEnd.SSH_TIMEOUT,
        ConnectionFailure.sshEnd(new java.net.SocketTimeoutException()));
    assertEquals(ConnectionFailure.StreamEnd.SSH_RESET,
        ConnectionFailure.sshEnd(new java.net.SocketException("read failed: ECONNRESET")));
    assertEquals(ConnectionFailure.StreamEnd.SSH_UNREACHABLE,
        ConnectionFailure.sshEnd(new java.net.SocketException("read failed: ENETUNREACH")));
    assertEquals(ConnectionFailure.StreamEnd.SSH_ACCESS_DENIED,
        ConnectionFailure.sshEnd(new java.net.SocketException("read failed: EACCES")));
    assertEquals(ConnectionFailure.StreamEnd.SSH_PACKET,
        ConnectionFailure.sshEnd(new IOException("MAC Error")));
    var peer = new com.jcraft.jsch.JSchException("SSH_MSG_DISCONNECT: 11 synthetic message containing private text");
    var ending = ConnectionFailure.sshEnd(peer);
    assertEquals(ConnectionFailure.StreamEnd.SSH_PEER_DISCONNECT, ending);
    String diagnostic = ConnectionFailure.describe(new RpcClient.StreamEnded(), "远端协议握手 / 通信",
        -1, "", true, true, ending, false);
    assertTrue(diagnostic.contains("远端发送了 SSH 断开消息"));
    assertFalse(diagnostic.contains("private text"));
  }
}
