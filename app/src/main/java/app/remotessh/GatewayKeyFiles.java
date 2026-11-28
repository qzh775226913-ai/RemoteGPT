package app.remotessh;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.UUID;

/** Secret values cross the authenticated SFTP channel and are never read back. */
final class GatewayKeyFiles implements AutoCloseable {
  private final ChannelSftp files;
  private final String root, directory;
  final String path;

  static GatewayKeyFiles open(SshTransport ssh, GatewayKeyConfig config) throws Exception {
    ChannelSftp files = ssh.sftp();
    try { return new GatewayKeyFiles(files, config); }
    catch (Exception failure) { files.disconnect(); throw failure; }
  }

  private GatewayKeyFiles(ChannelSftp files, GatewayKeyConfig config) throws Exception {
    this.files = files;
    String home = files.getHome();
    root = (home.endsWith("/") ? home : home + "/") + ".remote-gpt";
    directory = root + "/gateway-keys";
    path = directory + "/" + config.slot + ".key";
    if (config.enrolled() && !path.equals(config.configuredPath)) throw new IOException("Unexpected gateway key path");
  }

  boolean exists() throws Exception {
    if (!checkDirectory(root) || !checkDirectory(directory)) return false;
    SftpATTRS info = attributes(path);
    if (info == null) return false;
    if (!info.isReg() || (info.getPermissions() & 0777) != 0600) throw new IOException("Gateway key file is not private");
    return true;
  }

  void replace(byte[] token) throws Exception {
    ensureDirectory(root);
    ensureDirectory(directory);
    exists();
    String temporary = path + "." + UUID.randomUUID();
    try {
      files.put(new ByteArrayInputStream(token), temporary);
      files.chmod(0600, temporary);
      files.rename(temporary, path);
    } finally {
      try { files.rm(temporary); }
      catch (SftpException ignored) { }
    }
  }

  void remove() throws Exception {
    if (!exists()) return;
    try { files.rm(path); }
    catch (SftpException failure) {
      if (failure.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw failure;
    }
  }

  private boolean checkDirectory(String path) throws Exception {
    SftpATTRS info = attributes(path);
    if (info == null) return false;
    int permissions = info.getPermissions() & 0777;
    boolean safe = path.equals(root) ? (permissions & 0022) == 0 : permissions == 0700;
    if (!info.isDir() || !safe) throw new IOException("Gateway key directory is not private");
    return true;
  }

  private void ensureDirectory(String path) throws Exception {
    if (checkDirectory(path)) return;
    RemoteAsset.privateDirectory(files, path);
    if (!checkDirectory(path)) throw new IOException("Gateway key directory is unavailable");
  }

  private SftpATTRS attributes(String path) throws SftpException {
    try { return files.lstat(path); }
    catch (SftpException failure) {
      if (failure.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return null;
      throw failure;
    }
  }

  @Override public void close() { files.disconnect(); }
}
