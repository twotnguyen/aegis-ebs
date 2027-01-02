package aegis.server;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure-Java SMTP over TLS ({@code :465} implicit TLS) and STARTTLS ({@code :587}) client built
 * directly on {@link Socket} / {@link SSLSocket} with zero external dependencies (CMP180).
 *
 * <p>Enforces {@code HTTPS} TLS endpoint identification (hostname/SAN verification), supports
 * {@code AUTH PLAIN} and {@code AUTH LOGIN}, MIME UTF-8 Base64 Subject &amp; body encoding,
 * RFC 5321 dot-stuffing, strict CRLF header-injection defense, and a hard socket timeout (8s).
 */
public final class SmtpTlsClient {
  public static final int DEFAULT_TIMEOUT_MS = 8_000;
  private static final int MAX_RESPONSE_LINES = 64;

  private final SSLContext sslContext;
  private final int timeoutMs;

  public SmtpTlsClient() {
    this(null, DEFAULT_TIMEOUT_MS);
  }

  public SmtpTlsClient(SSLContext sslContext, int timeoutMs) {
    this.sslContext = sslContext;
    this.timeoutMs = Math.max(500, Math.min(timeoutMs, DEFAULT_TIMEOUT_MS));
  }

  /**
   * Sends a single UTF-8 MIME email over implicit TLS ({@code startTls == false}) or
   * explicit STARTTLS ({@code startTls == true}). Never includes credentials in exceptions.
   */
  public void send(String host, int port, boolean startTls,
                   String username, String password,
                   String from, List<String> recipients,
                   String subject, String bodyText) throws IOException {
    String cleanHost = sanitizeHeaderValue(host);
    if (cleanHost.isEmpty()) throw new IllegalArgumentException("SMTP host must not be blank");
    if (port < 1 || port > 65535) throw new IllegalArgumentException("SMTP port must be 1..65535");
    String cleanFrom = sanitizeAddress(from);
    if (recipients == null || recipients.isEmpty()) {
      throw new IllegalArgumentException("at least one SMTP recipient is required");
    }
    List<String> cleanRecipients = new ArrayList<>(recipients.size());
    for (String r : recipients) {
      cleanRecipients.add(sanitizeAddress(r));
    }
    String cleanSubject = sanitizeHeaderValue(subject == null ? "" : subject);
    String safeBody = bodyText == null ? "" : bodyText;

    SSLSocketFactory sslFactory = resolveSslFactory();
    Socket sock = null;
    try {
      if (startTls) {
        sock = new Socket();
        sock.connect(new InetSocketAddress(cleanHost, port), timeoutMs);
        sock.setSoTimeout(timeoutMs);
      } else {
        SSLSocket sslSock = (SSLSocket) sslFactory.createSocket();
        sslSock.connect(new InetSocketAddress(cleanHost, port), timeoutMs);
        sslSock.setSoTimeout(timeoutMs);
        configureHttpsEndpointId(sslSock);
        sslSock.startHandshake();
        sock = sslSock;
      }

      BufferedReader in = readerOf(sock);
      BufferedWriter out = writerOf(sock);

      expectCode(readResponse(in), 220, "greeting");
      List<String> ehloCaps = sendAndExpect(in, out, "EHLO aegis-ebs.local", 250, "EHLO");

      if (startTls) {
        boolean advertised = ehloCaps.stream()
            .anyMatch(line -> line.toUpperCase(Locale.ROOT).contains("STARTTLS"));
        if (!advertised) {
          throw new IOException("SMTP server did not advertise STARTTLS");
        }
        sendAndExpect(in, out, "STARTTLS", 220, "STARTTLS");
        SSLSocket tlsSock = (SSLSocket) sslFactory.createSocket(sock, cleanHost, port, true);
        tlsSock.setSoTimeout(timeoutMs);
        configureHttpsEndpointId(tlsSock);
        tlsSock.startHandshake();
        sock = tlsSock;
        in = readerOf(sock);
        out = writerOf(sock);
        ehloCaps = sendAndExpect(in, out, "EHLO aegis-ebs.local", 250, "EHLO-TLS");
      }

      String cleanUser = username == null ? "" : sanitizeHeaderValue(username);
      if (!cleanUser.isEmpty()) {
        String cleanPass = password == null ? "" : sanitizeHeaderValue(password);
        authenticate(in, out, ehloCaps, cleanUser, cleanPass);
      }

      sendAndExpect(in, out, "MAIL FROM:<" + cleanFrom + ">", 250, "MAIL FROM");
      for (String rcpt : cleanRecipients) {
        SmtpResponse rr = sendCommand(in, out, "RCPT TO:<" + rcpt + ">");
        if (rr.code() != 250 && rr.code() != 251) {
          throw new IOException("SMTP RCPT TO rejected (" + rr.code() + ")");
        }
      }
      sendAndExpect(in, out, "DATA", 354, "DATA");

      String mimeMessage = buildMimeMessage(cleanFrom, cleanRecipients, cleanSubject, safeBody);
      String stuffed = dotStuff(mimeMessage);
      out.write(stuffed);
      if (!stuffed.endsWith("\r\n")) {
        out.write("\r\n");
      }
      out.write(".\r\n");
      out.flush();
      expectCode(readResponse(in), 250, "DATA commit");

      try {
        out.write("QUIT\r\n");
        out.flush();
        readResponse(in);
      } catch (IOException ignored) {
        // best-effort QUIT after 250 DATA commit
      }
    } finally {
      if (sock != null) {
        try { sock.close(); } catch (IOException ignored) { }
      }
    }
  }

  private void authenticate(BufferedReader in, BufferedWriter out, List<String> caps,
                            String username, String password) throws IOException {
    String authLine = caps.stream()
        .map(l -> l.toUpperCase(Locale.ROOT))
        .filter(l -> l.contains("AUTH ") || l.contains("AUTH="))
        .findFirst()
        .orElse("");
    boolean supportsPlain = authLine.contains("PLAIN");
    boolean supportsLogin = authLine.contains("LOGIN");

    if (supportsPlain || !supportsLogin) {
      String token = Base64.getEncoder().encodeToString(
          ("\0" + username + "\0" + password).getBytes(StandardCharsets.UTF_8));
      SmtpResponse r = sendCommand(in, out, "AUTH PLAIN " + token);
      if (r.code() != 235) {
        throw new IOException("SMTP AUTH PLAIN failed (code " + r.code() + ")");
      }
    } else {
      SmtpResponse r1 = sendCommand(in, out, "AUTH LOGIN");
      if (r1.code() != 334) {
        throw new IOException("SMTP AUTH LOGIN rejected (code " + r1.code() + ")");
      }
      SmtpResponse r2 = sendCommand(in, out,
          Base64.getEncoder().encodeToString(username.getBytes(StandardCharsets.UTF_8)));
      if (r2.code() != 334) {
        throw new IOException("SMTP AUTH LOGIN username rejected (code " + r2.code() + ")");
      }
      SmtpResponse r3 = sendCommand(in, out,
          Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8)));
      if (r3.code() != 235) {
        throw new IOException("SMTP AUTH LOGIN failed (code " + r3.code() + ")");
      }
    }
  }

  private static String buildMimeMessage(String from, List<String> recipients,
                                         String subject, String bodyText) {
    String encodedSubject = "=?UTF-8?B?"
        + Base64.getEncoder().encodeToString(subject.getBytes(StandardCharsets.UTF_8)) + "?=";
    String encodedBody = Base64.getMimeEncoder(76, new byte[]{'\r', '\n'})
        .encodeToString(bodyText.getBytes(StandardCharsets.UTF_8));
    String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC));
    StringBuilder sb = new StringBuilder(512 + encodedBody.length());
    sb.append("From: <").append(from).append(">\r\n");
    sb.append("To: ").append(String.join(", ", recipients)).append("\r\n");
    sb.append("Subject: ").append(encodedSubject).append("\r\n");
    sb.append("Date: ").append(date).append("\r\n");
    sb.append("Message-ID: <").append(UUID.randomUUID()).append("@aegis-ebs.local>\r\n");
    sb.append("MIME-Version: 1.0\r\n");
    sb.append("Content-Type: text/plain; charset=UTF-8\r\n");
    sb.append("Content-Transfer-Encoding: base64\r\n");
    sb.append("\r\n");
    sb.append(encodedBody).append("\r\n");
    return sb.toString();
  }

  /** Strips CR, LF, and NUL characters to prevent SMTP header/command injection. */
  public static String sanitizeHeaderValue(String raw) {
    if (raw == null) return "";
    StringBuilder sb = new StringBuilder(raw.length());
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c != '\r' && c != '\n' && c != '\0') {
        sb.append(c);
      }
    }
    return sb.toString().trim();
  }

  /** Validates and sanitizes an email address (rejects CRLF, angle brackets, spaces, missing '@'). */
  public static String sanitizeAddress(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("SMTP email address must not be blank");
    }
    String s = raw.trim();
    if (s.length() > 254) {
      throw new IllegalArgumentException("SMTP email address too long");
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\r' || c == '\n' || c == '\0' || c == '<' || c == '>' || Character.isWhitespace(c)) {
        throw new IllegalArgumentException("invalid character in SMTP email address");
      }
    }
    int at = s.indexOf('@');
    if (at <= 0 || at == s.length() - 1 || s.indexOf('@', at + 1) >= 0) {
      throw new IllegalArgumentException("malformed SMTP email address: " + s);
    }
    return s;
  }

  /** RFC 5321 Section 4.5.2 transparency: normalizes line endings to CRLF and doubles leading dots. */
  public static String dotStuff(String input) {
    if (input == null || input.isEmpty()) return "";
    String normalized = input.replace("\r\n", "\n").replace("\r", "\n");
    String[] lines = normalized.split("\n", -1);
    StringBuilder sb = new StringBuilder(normalized.length() + 32);
    for (int i = 0; i < lines.length; i++) {
      if (i > 0) sb.append("\r\n");
      String line = lines[i];
      if (line.startsWith(".")) sb.append('.');
      sb.append(line);
    }
    return sb.toString();
  }

  private SSLSocketFactory resolveSslFactory() throws IOException {
    if (sslContext != null) return sslContext.getSocketFactory();
    try {
      return SSLContext.getDefault().getSocketFactory();
    } catch (NoSuchAlgorithmException e) {
      throw new IOException("default SSLContext unavailable", e);
    }
  }

  private static void configureHttpsEndpointId(SSLSocket socket) {
    SSLParameters params = socket.getSSLParameters();
    params.setEndpointIdentificationAlgorithm("HTTPS");
    socket.setSSLParameters(params);
  }

  private static BufferedReader readerOf(Socket s) throws IOException {
    return new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
  }

  private static BufferedWriter writerOf(Socket s) throws IOException {
    return new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
  }

  private record SmtpResponse(int code, List<String> lines) {}

  private static List<String> sendAndExpect(BufferedReader in, BufferedWriter out,
                                            String cmd, int expectedCode, String step) throws IOException {
    SmtpResponse r = sendCommand(in, out, cmd);
    expectCode(r, expectedCode, step);
    return r.lines();
  }

  private static SmtpResponse sendCommand(BufferedReader in, BufferedWriter out, String cmd) throws IOException {
    out.write(cmd);
    out.write("\r\n");
    out.flush();
    return readResponse(in);
  }

  private static void expectCode(SmtpResponse r, int expectedCode, String step) throws IOException {
    if (r.code() != expectedCode) {
      throw new IOException("SMTP " + step + " failed with code " + r.code());
    }
  }

  private static SmtpResponse readResponse(BufferedReader in) throws IOException {
    List<String> lines = new ArrayList<>();
    int code = -1;
    for (int i = 0; i < MAX_RESPONSE_LINES; i++) {
      String line = in.readLine();
      if (line == null) {
        throw new IOException("SMTP server closed connection unexpectedly");
      }
      if (line.length() < 3 || !Character.isDigit(line.charAt(0))
          || !Character.isDigit(line.charAt(1)) || !Character.isDigit(line.charAt(2))) {
        throw new IOException("malformed SMTP response");
      }
      code = Integer.parseInt(line.substring(0, 3));
      lines.add(line);
      if (line.length() == 3 || line.charAt(3) != '-') {
        return new SmtpResponse(code, lines);
      }
    }
    throw new IOException("SMTP multi-line response exceeded safety limit");
  }
}
