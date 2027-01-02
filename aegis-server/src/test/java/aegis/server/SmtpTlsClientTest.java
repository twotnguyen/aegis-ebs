package aegis.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-Java {@link SmtpTlsClient} tests against real local mock STARTTLS (:587)
 * and implicit TLS (:465) SMTP servers with verified hostname/SAN TLS handshakes.
 */
class SmtpTlsClientTest {

  @Test
  void startTlsAuthPlainSendsUtf8VietnameseMessageAndVerifiesTls(@TempDir Path tmp) throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    SSLContext serverSsl = TlsGateway.sslContext(
        ServerConfig.builder(tmp.resolve("unused.db"), ks, "changeit").build());
    SSLContext clientSsl = LoopbackEbspClient.pinnedContext(ks, "changeit");

    try (MockSmtpServer smtp = new MockSmtpServer(serverSsl, true, "PLAIN", "alerts@aegis.local", "s3cr3t-pass")) {
      SmtpTlsClient client = new SmtpTlsClient(clientSsl, 5_000);
      client.send(
          "127.0.0.1", smtp.port(), true,
          "alerts@aegis.local", "s3cr3t-pass",
          "alerts@aegis.local",
          List.of("boss@aegis.local", "ops@aegis.local"),
          "[AEGIS-EBS][CRITICAL] Cảnh báo cháy tầng 5",
          "Phát hiện cháy tại Phòng Kỹ thuật & Hành lang A.\nSơ tán ngay lập tức!\n.Dòng bắt đầu bằng dấu chấm");

      assertTrue(smtp.commands.stream().anyMatch(c -> c.startsWith("STARTTLS")),
          "expected STARTTLS upgrade: " + smtp.commands);
      assertTrue(smtp.commands.stream().anyMatch(c -> c.startsWith("AUTH PLAIN ")),
          "expected AUTH PLAIN: " + smtp.commands);
      assertTrue(smtp.commands.contains("MAIL FROM:<alerts@aegis.local>"));
      assertTrue(smtp.commands.contains("RCPT TO:<boss@aegis.local>"));
      assertTrue(smtp.commands.contains("RCPT TO:<ops@aegis.local>"));
      assertTrue(smtp.commands.contains("QUIT"));

      String rawData = smtp.receivedData.get();
      assertTrue(rawData.contains("Subject: =?UTF-8?B?"), "Subject must be UTF-8 Base64 MIME encoded");
      assertTrue(rawData.contains("Content-Transfer-Encoding: base64"), "Body must be Base64 UTF-8");

      // Decode Subject and Body to confirm lossless Vietnamese UTF-8
      String subjectLine = rawData.lines().filter(l -> l.startsWith("Subject: ")).findFirst().orElseThrow();
      String b64Subj = subjectLine.substring("Subject: =?UTF-8?B?".length(), subjectLine.length() - 2);
      assertEquals("[AEGIS-EBS][CRITICAL] Cảnh báo cháy tầng 5",
          new String(Base64.getDecoder().decode(b64Subj), StandardCharsets.UTF_8));

      int split = rawData.indexOf("\r\n\r\n");
      assertTrue(split > 0);
      String bodyB64 = rawData.substring(split + 4).replaceAll("\\s+", "");
      String decodedBody = new String(Base64.getDecoder().decode(bodyB64), StandardCharsets.UTF_8);
      assertTrue(decodedBody.contains("Phát hiện cháy tại Phòng Kỹ thuật & Hành lang A."));
      assertTrue(decodedBody.contains(".Dòng bắt đầu bằng dấu chấm"));
    }
  }

  @Test
  void implicitTlsAuthLoginWorksAndRejectsWrongPasswordWithoutLeakingSecret(@TempDir Path tmp) throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    SSLContext serverSsl = TlsGateway.sslContext(
        ServerConfig.builder(tmp.resolve("unused.db"), ks, "changeit").build());
    SSLContext clientSsl = LoopbackEbspClient.pinnedContext(ks, "changeit");

    try (MockSmtpServer smtp = new MockSmtpServer(serverSsl, false, "LOGIN", "user@aegis.local", "super-secret-pw")) {
      SmtpTlsClient client = new SmtpTlsClient(clientSsl, 5_000);
      client.send(
          "localhost", smtp.port(), false,
          "user@aegis.local", "super-secret-pw",
          "user@aegis.local",
          List.of("admin@aegis.local"),
          "Implicit TLS Test",
          "Body OK");

      assertTrue(smtp.commands.contains("AUTH LOGIN"), "expected AUTH LOGIN: " + smtp.commands);
      assertTrue(smtp.commands.contains("MAIL FROM:<user@aegis.local>"));
      assertTrue(smtp.commands.contains("RCPT TO:<admin@aegis.local>"));
    }

    try (MockSmtpServer smtp = new MockSmtpServer(serverSsl, false, "PLAIN", "user@aegis.local", "real-pass")) {
      SmtpTlsClient client = new SmtpTlsClient(clientSsl, 5_000);
      String wrongSecret = "WRONG-TOP-SECRET-VALUE-999";
      IOException ex = assertThrows(IOException.class, () -> client.send(
          "127.0.0.1", smtp.port(), false,
          "user@aegis.local", wrongSecret,
          "user@aegis.local", List.of("admin@aegis.local"),
          "Auth Fail", "Body"));
      assertFalse(ex.getMessage().contains(wrongSecret), "error must never leak SMTP password");
    }
  }

  @Test
  void crlfHeaderInjectionIsStrippedAndDotStuffingFollowsRfc5321(@TempDir Path tmp) throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    SSLContext serverSsl = TlsGateway.sslContext(
        ServerConfig.builder(tmp.resolve("unused.db"), ks, "changeit").build());
    SSLContext clientSsl = LoopbackEbspClient.pinnedContext(ks, "changeit");

    // Malicious CRLF in recipient address rejected/stripped
    assertThrows(IllegalArgumentException.class, () -> SmtpTlsClient.sanitizeAddress("evil@x.com\r\nRCPT TO:<b@x.com>"));
    assertEquals("Clean SubjectBcc: evil@x.com",
        SmtpTlsClient.sanitizeHeaderValue("Clean Subject\r\nBcc: evil@x.com"));
    assertEquals("line1\r\n..dotline\r\nline3",
        SmtpTlsClient.dotStuff("line1\n.dotline\r\nline3"));

    try (MockSmtpServer smtp = new MockSmtpServer(serverSsl, false, "PLAIN", "u@aegis.local", "pw")) {
      SmtpTlsClient client = new SmtpTlsClient(clientSsl, 5_000);
      client.send(
          "127.0.0.1", smtp.port(), false,
          "u@aegis.local", "pw",
          "u@aegis.local",
          List.of("admin@aegis.local"),
          "Alert\r\nBcc: attacker@evil.com",
          "Safe body");
      String raw = smtp.receivedData.get();
      assertFalse(raw.contains("\r\nBcc:"), "injected Bcc header must never appear on wire");
    }
  }

  @Test
  void stalledSmtpServerTimesOutCleanly() throws Exception {
    try (ServerSocket silent = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
      Thread acceptor = Thread.ofVirtual().start(() -> {
        try (Socket s = silent.accept()) {
          Thread.sleep(5_000);
        } catch (Exception ignored) { }
      });
      SmtpTlsClient client = new SmtpTlsClient(null, 600);
      long t0 = System.nanoTime();
      assertThrows(IOException.class, () -> client.send(
          "127.0.0.1", silent.getLocalPort(), true,
          "", "", "a@aegis.local", List.of("b@aegis.local"), "Timeout", "Body"));
      long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
      assertTrue(elapsedMs < 3_000, "timeout should fail promptly, took " + elapsedMs + "ms");
      acceptor.interrupt();
    }
  }

  /** Minimal RFC 5321 mock SMTP server supporting implicit TLS and STARTTLS + PLAIN/LOGIN. */
  static final class MockSmtpServer implements AutoCloseable {
    private final ServerSocket listener;
    private final SSLContext ssl;
    private final boolean startTls;
    private final String authMech;
    private final String expectedUser;
    private final String expectedPass;
    final List<String> commands = new CopyOnWriteArrayList<>();
    final AtomicReference<String> receivedData = new AtomicReference<>("");
    final List<String> allMessages = new CopyOnWriteArrayList<>();
    private final Thread thread;
    private volatile boolean stopped;

    MockSmtpServer(SSLContext ssl, boolean startTls, String authMech, String user, String pass) throws Exception {
      this.ssl = ssl;
      this.startTls = startTls;
      this.authMech = authMech;
      this.expectedUser = user;
      this.expectedPass = pass;
      if (startTls) {
        this.listener = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
      } else {
        SSLServerSocket ss = (SSLServerSocket) ssl.getServerSocketFactory()
            .createServerSocket(0, 16, InetAddress.getLoopbackAddress());
        this.listener = ss;
      }
      this.thread = Thread.ofVirtual().name("mock-smtp").start(this::acceptLoop);
    }

    int port() { return listener.getLocalPort(); }

    private void acceptLoop() {
      while (!stopped) {
        try {
          Socket sock = listener.accept();
          Thread.ofVirtual().start(() -> handleClient(sock));
        } catch (IOException e) {
          if (stopped) break;
        }
      }
    }

    private void handleClient(Socket rawSock) {
      Socket sock = rawSock;
      try {
        sock.setSoTimeout(5_000);
        BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
        out.print("220 mock-smtp.local ESMTP Ready\r\n");
        out.flush();
        boolean tlsUpgraded = !startTls;
        String line;
        while ((line = in.readLine()) != null) {
          commands.add(line);
          if (line.startsWith("EHLO ") || line.startsWith("HELO ")) {
            out.print("250-mock-smtp.local\r\n");
            if (startTls && !tlsUpgraded) {
              out.print("250-STARTTLS\r\n");
            }
            out.print("250 AUTH " + authMech + "\r\n");
            out.flush();
          } else if (line.equalsIgnoreCase("STARTTLS") && startTls && !tlsUpgraded) {
            out.print("220 Ready to start TLS\r\n");
            out.flush();
            SSLSocket sslSock = (SSLSocket) ssl.getSocketFactory().createSocket(
                sock, sock.getInetAddress().getHostAddress(), sock.getPort(), true);
            sslSock.setUseClientMode(false);
            sslSock.startHandshake();
            sock = sslSock;
            tlsUpgraded = true;
            in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true);
          } else if (line.startsWith("AUTH PLAIN ")) {
            String decoded = new String(Base64.getDecoder().decode(line.substring(11).trim()), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\0", -1);
            if (parts.length == 3 && expectedUser.equals(parts[1]) && expectedPass.equals(parts[2])) {
              out.print("235 Authentication successful\r\n");
            } else {
              out.print("535 Authentication credentials invalid\r\n");
            }
            out.flush();
          } else if (line.equalsIgnoreCase("AUTH LOGIN")) {
            out.print("334 VXNlcm5hbWU6\r\n");
            out.flush();
            String u = new String(Base64.getDecoder().decode(in.readLine().trim()), StandardCharsets.UTF_8);
            out.print("334 UGFzc3dvcmQ6\r\n");
            out.flush();
            String p = new String(Base64.getDecoder().decode(in.readLine().trim()), StandardCharsets.UTF_8);
            if (expectedUser.equals(u) && expectedPass.equals(p)) {
              out.print("235 Authentication successful\r\n");
            } else {
              out.print("535 Authentication credentials invalid\r\n");
            }
            out.flush();
          } else if (line.startsWith("MAIL FROM:") || line.startsWith("RCPT TO:")) {
            out.print("250 OK\r\n");
            out.flush();
          } else if (line.equalsIgnoreCase("DATA")) {
            out.print("354 End data with <CR><LF>.<CR><LF>\r\n");
            out.flush();
            StringBuilder body = new StringBuilder();
            String dl;
            while ((dl = in.readLine()) != null) {
              if (".".equals(dl)) break;
              if (dl.startsWith("..")) dl = dl.substring(1);
              body.append(dl).append("\r\n");
            }
            String data = body.toString();
            receivedData.set(data);
            allMessages.add(data);
            out.print("250 Queued\r\n");
            out.flush();
          } else if (line.equalsIgnoreCase("QUIT")) {
            out.print("221 Bye\r\n");
            out.flush();
            break;
          } else {
            out.print("500 Unrecognized command\r\n");
            out.flush();
          }
        }
      } catch (Exception ignored) {
      } finally {
        try { sock.close(); } catch (IOException ignored) { }
      }
    }

    @Override
    public void close() {
      stopped = true;
      try { listener.close(); } catch (IOException ignored) { }
      thread.interrupt();
    }
  }
}
