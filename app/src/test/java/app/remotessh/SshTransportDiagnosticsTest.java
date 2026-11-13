package app.remotessh;

import static org.junit.Assert.*;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class SshTransportDiagnosticsTest {
  @Test public void configurationAccessSuppressesRawRemoteOutputButKeepsSafe403Classification() throws Exception {
    SshTransport transport = new SshTransport();
    try {
      Field field = SshTransport.class.getDeclaredField("diagnostics"); field.setAccessible(true);
      ByteArrayOutputStream raw = (ByteArrayOutputStream) field.get(transport);
      raw.write("403 responses_websocket DUMMY_SECRET_FOR_TEST".getBytes(StandardCharsets.UTF_8));
      assertTrue(transport.diagnostic().contains("DUMMY_SECRET_FOR_TEST"));
      transport.protectDiagnostics();
      assertEquals(SshTransport.DIAGNOSTICS_WITHHELD_403, transport.diagnostic());
      String description = ConnectionFailure.describe(new IOException("closed"), "SSH", -1, transport.diagnostic());
      assertTrue(description.contains("HTTP 403"));
      assertFalse(description.contains("DUMMY_SECRET_FOR_TEST"));
      assertFalse(description.contains(SshTransport.DIAGNOSTICS_WITHHELD_403));
    } finally { transport.close(); }
  }

  @Test public void ordinaryProtectedOutputIsNeverReturnedRaw() throws Exception {
    SshTransport transport = new SshTransport();
    try {
      Field field = SshTransport.class.getDeclaredField("diagnostics"); field.setAccessible(true);
      ((ByteArrayOutputStream) field.get(transport)).write("unknown-auth-header: DUMMY_SECRET_FOR_TEST".getBytes(StandardCharsets.UTF_8));
      transport.protectDiagnostics();
      assertEquals(SshTransport.DIAGNOSTICS_WITHHELD, transport.diagnostic());
      assertFalse(ConnectionFailure.describe(new IOException("closed"), "SSH", -1, transport.diagnostic()).contains("DUMMY_SECRET_FOR_TEST"));
    } finally { transport.close(); }
  }
}
