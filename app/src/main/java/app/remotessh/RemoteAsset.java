package app.remotessh;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpException;
import java.io.ByteArrayInputStream;
import java.util.UUID;

/** Installs app-owned, content-addressed assets through an authenticated SFTP channel. */
final class RemoteAsset {
  private RemoteAsset() {}

  static void privateDirectory(ChannelSftp files, String path) throws SftpException {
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

  static void install(ChannelSftp files, String path, byte[] content) throws SftpException {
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
}
