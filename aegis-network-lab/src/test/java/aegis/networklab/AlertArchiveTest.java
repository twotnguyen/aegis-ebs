package aegis.networklab;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertArchiveTest {

  @TempDir
  static Path certDir;

  private static SSLContext serverCtx;
  private static SSLContext clientCtx;
  private static SSLContext rogueServerCtx;

  @BeforeAll
  static void generateCerts() throws Exception {
    LabKeytool.LabKeystores trusted = LabKeytool.generate(certDir.resolve("trusted"), "archive-server");
    LabKeytool.LabKeystores rogue = LabKeytool.generate(certDir.resolve("rogue"), "rogue-archive");
    serverCtx = LabTlsContexts.server(trusted.serverKeystore(), trusted.password());
    clientCtx = LabTlsContexts.client(trusted.trustKeystore(), trusted.password());
    rogueServerCtx = LabTlsContexts.server(rogue.serverKeystore(), rogue.password());
  }

  private static final class EvilGadget implements Serializable {
    private static final long serialVersionUID = 1L;
    static final AtomicBoolean readObjectExecuted = new AtomicBoolean(false);

    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
      readObjectExecuted.set(true);
      in.defaultReadObject();
    }
  }

  @Test
  void snapshotRoundTripsOverTcp() throws Exception {
    List<AlertContent> data = List.of(
        new AlertContent("A1", 1, "SIMULATION fire", "Leave by stair B", "CRITICAL", "2026-12-01T00:00:00Z"),
        new AlertContent("A2", 3, "SIMULATION gas", "Floor 5 only", "WARNING", "2026-12-01T00:01:00Z"));
    try (ServerSocket server = AlertArchive.serve(0, () -> data)) {
      assertEquals(data, AlertArchive.fetch("127.0.0.1", server.getLocalPort(), 3000));
    }
  }

  @Test
  void classOutsideAllowListIsRejected() throws Exception {
    try (ServerSocket hostile = new ServerSocket(0)) {
      Thread t = new Thread(() -> {
        try (Socket s = hostile.accept();
             ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(s.getOutputStream()))) {
          ArrayList<Object> evil = new ArrayList<>();
          evil.add(new HashMap<String, String>()); // stand-in for a gadget class
          out.writeObject(evil);
          out.flush();
        } catch (Exception ignored) { }
      });
      t.start();
      assertThrows(InvalidClassException.class,
          () -> AlertArchive.fetch("127.0.0.1", hostile.getLocalPort(), 3000));
      t.join(3000);
    }
  }

  @Test
  void snapshotRoundTripsOverPinnedTlsLoopback() throws Exception {
    List<AlertContent> data = List.of(
        new AlertContent("TLS-A1", 1, "SIMULATION fire", "Leave by stair B", "CRITICAL", "2026-12-01T00:00:00Z"),
        new AlertContent("TLS-A2", 4, "SIMULATION gas", "Floor 5 only", "WARNING", "2026-12-01T00:02:00Z"));
    try (SSLServerSocket server = AlertArchive.serveTls(serverCtx, 0, true, () -> data)) {
      assertTrue(server.getInetAddress().isLoopbackAddress(), "loopbackOnly=true must bind 127.0.0.1");
      assertFalse(server.getNeedClientAuth(), "needClientAuth must be false");
      assertEquals(data, AlertArchive.fetchTls(clientCtx, "127.0.0.1", server.getLocalPort(), 3000));
      assertEquals(data, AlertArchive.fetchTls(clientCtx, "localhost", server.getLocalPort(), 3000, true));
      assertEquals(data, AlertArchive.fetchTls(clientCtx, "127.0.0.1", server.getLocalPort(), 3000, false));
    }
  }

  @Test
  void tlsRejectsUnpinnedCertificate() throws Exception {
    List<AlertContent> data = List.of(
        new AlertContent("R1", 1, "Rogue alert", "Untrusted", "HIGH", "2026-12-01T00:00:00Z"));
    try (SSLServerSocket rogue = AlertArchive.serveTls(rogueServerCtx, 0, true, () -> data)) {
      assertThrows(SSLException.class,
          () -> AlertArchive.fetchTls(clientCtx, "127.0.0.1", rogue.getLocalPort(), 3000));
    }
  }

  @Test
  void tlsRejectsHashMapGadgetWithInvalidClassException() throws Exception {
    ArrayList<Object> evil = new ArrayList<>();
    evil.add(new HashMap<String, String>());
    assertHostileTlsPayloadRejected(evil);
  }

  @Test
  void tlsRejectsPriorityQueueGadgetWithInvalidClassException() throws Exception {
    ArrayList<Object> evil = new ArrayList<>();
    PriorityQueue<String> pq = new PriorityQueue<>();
    pq.add("gadget-entry");
    evil.add(pq);
    assertHostileTlsPayloadRejected(evil);
  }

  @Test
  void tlsRejectsCustomSerializableGadgetWithoutRunningReadObject() throws Exception {
    EvilGadget.readObjectExecuted.set(false);
    ArrayList<Object> evil = new ArrayList<>();
    evil.add(new EvilGadget());
    assertHostileTlsPayloadRejected(evil);
    assertFalse(EvilGadget.readObjectExecuted.get(),
        "JEP 290 ObjectInputFilter must block foreign class BEFORE readObject runs");
  }

  @Test
  void tlsRejectsNonAlertContentElementEvenIfAllowedByFilter() throws Exception {
    ArrayList<Object> evil = new ArrayList<>();
    evil.add("java.lang.String passes filter but is not AlertContent");
    assertHostileTlsPayloadRejected(evil);
  }

  @Test
  void tlsHostnameVerificationEnforcesSanAndCanBeDisabledForPinnedCert() throws Exception {
    Path mismatchDir = certDir.resolve("san-mismatch");
    java.nio.file.Files.createDirectories(mismatchDir);
    Path ks = mismatchDir.resolve("server.p12");
    Path crt = mismatchDir.resolve("server.crt");
    Path ts = mismatchDir.resolve("trust.p12");
    String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    runKeytool(List.of(keytool, "-genkeypair",
        "-alias", "san-test", "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
        "-dname", "CN=only-other.local, O=CMP180",
        "-ext", "SAN=dns:only-other.local",
        "-validity", "365", "-keystore", ks.toString(), "-storetype", "PKCS12",
        "-storepass", LabKeytool.LAB_PASSWORD, "-keypass", LabKeytool.LAB_PASSWORD));
    runKeytool(List.of(keytool, "-exportcert", "-alias", "san-test",
        "-keystore", ks.toString(), "-storepass", LabKeytool.LAB_PASSWORD,
        "-rfc", "-file", crt.toString()));
    runKeytool(List.of(keytool, "-importcert", "-alias", "san-test",
        "-file", crt.toString(), "-keystore", ts.toString(), "-storetype", "PKCS12",
        "-storepass", LabKeytool.LAB_PASSWORD, "-noprompt"));

    SSLContext otherServer = LabTlsContexts.server(ks, LabKeytool.LAB_PASSWORD);
    SSLContext otherClient = LabTlsContexts.client(ts, LabKeytool.LAB_PASSWORD);
    List<AlertContent> data = List.of(
        new AlertContent("SAN-1", 1, "Pinned only", "SAN mismatch test", "LOW", "2026-12-01T00:00:00Z"));

    try (SSLServerSocket server = AlertArchive.serveTls(otherServer, 0, true, () -> data)) {
      assertThrows(SSLException.class,
          () -> AlertArchive.fetchTls(otherClient, "127.0.0.1", server.getLocalPort(), 3000, true),
          "verifyHostname=true must reject SAN mismatch on 127.0.0.1");
      assertEquals(data,
          AlertArchive.fetchTls(otherClient, "127.0.0.1", server.getLocalPort(), 3000, false),
          "verifyHostname=false must allow pinned self-signed cert when SAN omits dialled IP");
    }
  }

  @Test
  void tlsSlowClientDoesNotStallOtherFetches() throws Exception {
    List<AlertContent> data = List.of(
        new AlertContent("CONC-1", 1, "Concurrent fetch", "Must not stall behind slow peer",
            "HIGH", "2026-12-01T00:00:00Z"));
    try (SSLServerSocket server = AlertArchive.serveTls(serverCtx, 0, true, () -> data);
         Socket stalled1 = new Socket("127.0.0.1", server.getLocalPort());
         Socket stalled2 = new Socket("127.0.0.1", server.getLocalPort())) {
      // Stalled clients open TCP and never send TLS ClientHello; wait briefly so server accepts them.
      Thread.sleep(100);
      List<Thread> workers = new ArrayList<>();
      List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
      for (int i = 0; i < 6; i++) {
        Thread w = new Thread(() -> {
          try {
            assertEquals(data, AlertArchive.fetchTls(clientCtx, "127.0.0.1", server.getLocalPort(), 2000));
          } catch (Throwable ex) {
            errors.add(ex);
          }
        });
        w.start();
        workers.add(w);
      }
      for (Thread w : workers) w.join(4000);
      assertTrue(errors.isEmpty(), "healthy fetches must not stall behind slow peers: " + errors);
    }
  }

  private static void runKeytool(List<String> cmd) throws Exception {
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    int code = p.waitFor();
    assertEquals(0, code, "keytool failed: " + out);
  }

  private static void assertHostileTlsPayloadRejected(Object payload) throws Exception {
    try (SSLServerSocket hostile = (SSLServerSocket) serverCtx.getServerSocketFactory().createServerSocket()) {
      hostile.setReuseAddress(true);
      hostile.setNeedClientAuth(false);
      hostile.bind(new InetSocketAddress("127.0.0.1", 0));
      Thread t = new Thread(() -> {
        try (SSLSocket s = (SSLSocket) hostile.accept()) {
          s.startHandshake();
          try (ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(s.getOutputStream()))) {
            out.writeObject(payload);
            out.flush();
          }
        } catch (Exception ignored) { }
      });
      t.start();
      assertThrows(InvalidClassException.class,
          () -> AlertArchive.fetchTls(clientCtx, "127.0.0.1", hostile.getLocalPort(), 3000));
      t.join(3000);
    }
  }
}
