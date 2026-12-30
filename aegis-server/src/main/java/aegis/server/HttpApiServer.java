package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertRevision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Read-only HTTP surface for the outside world, on the JDK's built-in server:
 * <ul>
 *   <li>{@code GET /cap/active} — Atom 1.0 index of active alerts (OASIS CAP feed model);</li>
 *   <li>{@code GET /cap/{alertId}.xml} — CAP 1.2 document (XML-DSig RSA-SHA256 signed when RSA keystore present);</li>
 *   <li>{@code GET /metrics} — Prometheus text exposition format 0.0.4 (scrape target);</li>
 *   <li>{@code GET /healthz} — liveness + HA role + database reachability for orchestrators.</li>
 * </ul>
 * No endpoint changes state or exposes credentials; alert content is what devices already get.
 */
final class HttpApiServer {

  private static final Logger LOG = LoggerFactory.getLogger(HttpApiServer.class);
  private static final Pattern ALERT_PATH = Pattern.compile("/cap/([A-Za-z0-9-]{1,64})\\.xml");
  private static final Pattern UPDATE_FILE_PATH = Pattern.compile("/updates/([A-Za-z0-9._-]{1,128})");
  private static final long MAX_UPDATE_ASSET_BYTES = 256L * 1024 * 1024;

  private final ServerConfig config;
  private volatile AlertRepo alerts;
  private volatile ServerStore store;
  private final MetricsRegistry metrics;
  private final SessionRegistry sessions;
  private final LongSupplier hintsSent;
  private final Clock clock;
  private final Supplier<HaRole> roleSupplier;
  private final Supplier<Instant> lastSyncSupplier;
  private final LongSupplier haEpochSupplier;
  private final PrivateKey rsaSigningKey;
  private final X509Certificate rsaSigningCert;
  private HttpServer http;
  private ExecutorService executor;

  HttpApiServer(ServerConfig config, AlertRepo alerts, ServerStore store, MetricsRegistry metrics,
                SessionRegistry sessions, LongSupplier hintsSent, Clock clock) {
    this(config, alerts, store, metrics, sessions, hintsSent, clock,
        config::haRole, () -> null, () -> 1L);
  }

  HttpApiServer(ServerConfig config, AlertRepo alerts, ServerStore store, MetricsRegistry metrics,
                SessionRegistry sessions, LongSupplier hintsSent, Clock clock,
                Supplier<HaRole> roleSupplier, Supplier<Instant> lastSyncSupplier) {
    this(config, alerts, store, metrics, sessions, hintsSent, clock,
        roleSupplier, lastSyncSupplier, () -> 1L);
  }

  HttpApiServer(ServerConfig config, AlertRepo alerts, ServerStore store, MetricsRegistry metrics,
                SessionRegistry sessions, LongSupplier hintsSent, Clock clock,
                Supplier<HaRole> roleSupplier, Supplier<Instant> lastSyncSupplier,
                LongSupplier haEpochSupplier) {
    this.config = config;
    this.alerts = alerts;
    this.store = store;
    this.metrics = metrics;
    this.sessions = sessions;
    this.hintsSent = hintsSent;
    this.clock = clock;
    this.roleSupplier = roleSupplier == null ? config::haRole : roleSupplier;
    this.lastSyncSupplier = lastSyncSupplier == null ? () -> null : lastSyncSupplier;
    this.haEpochSupplier = haEpochSupplier == null ? () -> 1L : haEpochSupplier;
    RsaSigningMaterial mat = loadRsaSigningMaterial(config);
    this.rsaSigningKey = mat == null ? null : mat.privateKey();
    this.rsaSigningCert = mat == null ? null : mat.certificate();
  }

  void attachActiveState(AlertRepo alerts, ServerStore store) {
    this.alerts = alerts;
    this.store = store;
  }

  private record RsaSigningMaterial(PrivateKey privateKey, X509Certificate certificate) {}

  private static RsaSigningMaterial loadRsaSigningMaterial(ServerConfig config) {
    try {
      KeyStore ks = TlsGateway.loadKeyStore(config.keystore(), config.keystorePassword());
      char[] pass = config.keystorePassword().toCharArray();
      Enumeration<String> aliases = ks.aliases();
      while (aliases.hasMoreElements()) {
        String alias = aliases.nextElement();
        if (!ks.isKeyEntry(alias)) continue;
        Key key = ks.getKey(alias, pass);
        if (key instanceof PrivateKey pk && "RSA".equalsIgnoreCase(pk.getAlgorithm())) {
          Certificate cert = ks.getCertificate(alias);
          return new RsaSigningMaterial(pk, cert instanceof X509Certificate x ? x : null);
        }
      }
    } catch (Exception e) {
      LOG.debug("CAP XML-DSig RSA keypair not loaded from keystore: {}", e.toString());
    }
    return null;
  }

  int start(int port) throws Exception {
    InetSocketAddress bindAddr = config.lanStatus() ? new InetSocketAddress(port)
        : new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    if (config.wsTls()) {
      SSLContext serverSsl = TlsGateway.sslContext(config);
      HttpsServer https = HttpsServer.create(bindAddr, 64);
      https.setHttpsConfigurator(new HttpsConfigurator(serverSsl) {
        @Override
        public void configure(HttpsParameters params) {
          SSLParameters sslParams = getSSLContext().getDefaultSSLParameters();
          sslParams.setNeedClientAuth(false);
          params.setSSLParameters(sslParams);
        }
      });
      http = https;
    } else {
      http = HttpServer.create(bindAddr, 64);
    }
    executor = Executors.newVirtualThreadPerTaskExecutor();
    http.setExecutor(executor);
    http.createContext("/", this::handle);
    http.start();
    return http.getAddress().getPort();
  }

  boolean isTls() { return config.wsTls(); }

  int port() { return http == null ? -1 : http.getAddress().getPort(); }

  void stop() {
    if (http != null) http.stop(0);
    if (executor != null) executor.shutdownNow();
  }

  private void handle(HttpExchange ex) throws IOException {
    try {
      if (!"GET".equals(ex.getRequestMethod()) && !"HEAD".equals(ex.getRequestMethod())) {
        ex.getResponseHeaders().set("Allow", "GET, HEAD");
        send(ex, 405, "text/plain", "method not allowed\n");
        return;
      }
      String path = ex.getRequestURI().getPath();
      var m = ALERT_PATH.matcher(path);
      var um = UPDATE_FILE_PATH.matcher(path);
      switch (path) {
        case "/healthz" -> health(ex);
        case "/metrics" -> send(ex, 200, "text/plain; version=0.0.4; charset=utf-8", prometheus());
        case "/cap/active" -> {
          if (store == null || alerts == null) {
            send(ex, 503, "text/plain", "node is in STANDBY mode\n");
          } else {
            send(ex, 200, "application/atom+xml; charset=utf-8", feed(ex));
          }
        }
        default -> {
          if (m.matches()) {
            if (store == null || alerts == null) {
              send(ex, 503, "text/plain", "node is in STANDBY mode\n");
            } else {
              capAlert(ex, m.group(1));
            }
          } else if (um.matches()) {
            serveUpdateAsset(ex, um.group(1));
          } else {
            send(ex, 404, "text/plain", "not found\n");
          }
        }
      }
    } catch (SQLException | RuntimeException e) {
      LOG.warn("http {} failed", ex.getRequestURI(), e);
      try {
        send(ex, 500, "text/plain", "internal error\n"); // details stay in the server log
      } catch (IOException ignored) {
        // client already gone
      }
    } finally {
      ex.close();
    }
  }

  private void health(HttpExchange ex) throws IOException {
    HaRole role = roleSupplier.get();
    long epoch = haEpochSupplier.getAsLong();
    if (role == HaRole.STANDBY) {
      ObjectNode o = Json.obj()
          .put("status", "STANDBY")
          .put("role", HaRole.STANDBY.name())
          .put("db", false);
      if (epoch > 0L) o.put("haEpoch", epoch);
      Instant sync = lastSyncSupplier.get();
      if (sync != null) o.put("lastSyncAt", Json.ts(sync));
      send(ex, 200, "application/json", Json.write(o) + "\n");
      return;
    }
    boolean db;
    ServerStore st = this.store;
    try {
      db = st != null && st.buildingExists(config.buildingId());
    } catch (SQLException e) {
      db = false;
    }
    ObjectNode o = Json.obj()
        .put("status", db ? "UP" : "DOWN")
        .put("role", role.name())
        .put("db", db);
    if (epoch > 0L) o.put("haEpoch", epoch);
    send(ex, db ? 200 : 503, "application/json", Json.write(o) + "\n");
  }

  private String feed(HttpExchange ex) throws SQLException {
    List<Alert> active = store.activeAlerts(config.buildingId());
    Map<String, AlertRevision> current = new LinkedHashMap<>();
    for (Alert a : active) {
      alerts.findRevision(a.id(), a.currentRevision()).ifPresent(r -> current.put(a.id(), r));
    }
    String host = Optional.ofNullable(ex.getRequestHeaders().getFirst("Host"))
        .filter(h -> h.matches("[A-Za-z0-9.:\\[\\]-]{1,255}")) // reflect only a sane Host header
        .orElse("localhost:" + port());
    String scheme = config.wsTls() ? "https://" : "http://";
    return CapXml.atomFeed("urn:aegis:" + config.buildingId() + ":active", scheme + host,
        clock.instant(), active, current);
  }

  private Path resolveUpdatesDir() {
    String prop = System.getProperty("aegis.updates.dir");
    if (prop != null && !prop.isBlank()) return Path.of(prop.trim()).toAbsolutePath().normalize();
    String env = System.getenv("AEGIS_UPDATES_DIR");
    if (env != null && !env.isBlank()) return Path.of(env.trim()).toAbsolutePath().normalize();
    if (config.dbFile() != null) {
      Path parent = config.dbFile().toAbsolutePath().normalize().getParent();
      if (parent != null) return parent.resolve("updates").normalize();
    }
    return Path.of("updates").toAbsolutePath().normalize();
  }

  private void serveUpdateAsset(HttpExchange ex, String filename) throws IOException {
    if (filename.contains("..") || filename.startsWith(".")) {
      send(ex, 400, "text/plain", "invalid update filename\n");
      return;
    }
    String lower = filename.toLowerCase(Locale.ROOT);
    String contentType;
    if (lower.equals("latest.json") || lower.endsWith(".json")) {
      contentType = "application/json; charset=utf-8";
    } else if (lower.endsWith(".apk")) {
      contentType = "application/vnd.android.package-archive";
    } else if (lower.endsWith(".zip")) {
      contentType = "application/zip";
    } else if (lower.endsWith(".dmg") || lower.endsWith(".exe")) {
      contentType = "application/octet-stream";
    } else if (lower.endsWith(".txt")) {
      contentType = "text/plain; charset=utf-8";
    } else if (lower.endsWith(".sig")) {
      contentType = "application/octet-stream";
    } else if (lower.endsWith(".pem")) {
      contentType = "application/x-pem-file; charset=utf-8";
    } else {
      send(ex, 404, "text/plain", "unsupported update file type\n");
      return;
    }
    Path dir = resolveUpdatesDir();
    Path realDir;
    Path realFile;
    try {
      realDir = dir.toRealPath();
      Path candidate = dir.resolve(filename).normalize();
      if (!candidate.startsWith(dir)) {
        send(ex, 404, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"update asset not found\"}\n");
        return;
      }
      realFile = candidate.toRealPath();
    } catch (IOException e) {
      send(ex, 404, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"update asset not found\"}\n");
      return;
    }
    if (!realFile.startsWith(realDir) || !Files.isRegularFile(realFile) || !Files.isReadable(realFile)) {
      send(ex, 404, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"update asset not found\"}\n");
      return;
    }
    long size = Files.size(realFile);
    if (size <= 0 || size > MAX_UPDATE_ASSET_BYTES) {
      send(ex, 404, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"invalid update asset size\"}\n");
      return;
    }
    ex.getResponseHeaders().set("Content-Type", contentType);
    ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
    ex.getResponseHeaders().set("Cache-Control", "no-store");
    if (!lower.endsWith(".json")) {
      ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + filename + "\"");
    }
    boolean head = "HEAD".equals(ex.getRequestMethod());
    if (head) {
      ex.getResponseHeaders().set("Content-Length", String.valueOf(size));
      ex.sendResponseHeaders(200, -1);
      return;
    }
    ex.sendResponseHeaders(200, size);
    try (InputStream in = Files.newInputStream(realFile);
         OutputStream os = ex.getResponseBody()) {
      in.transferTo(os);
    }
  }

  private void capAlert(HttpExchange ex, String alertId) throws SQLException, IOException {
    Optional<Alert> alert = alerts.findById(alertId);
    if (alert.isEmpty() || !alert.get().buildingId().equals(config.buildingId())) {
      send(ex, 404, "text/plain", "unknown alert\n");
      return;
    }
    Alert a = alert.get();
    List<AlertRevision> revisions = alerts.revisions(a.id());
    AlertRevision current = revisions.stream().filter(r -> r.revision() == a.currentRevision())
        .findFirst().orElse(null);
    if (current == null) {
      send(ex, 404, "text/plain", "alert has no content\n");
      return;
    }
    List<AlertRevision> previous = revisions.stream().filter(r -> r.revision() < a.currentRevision()).toList();
    JsonNode meta = Json.MAPPER.readTree(current.metadataJson() == null ? "{}" : current.metadataJson());
    String xml = CapXml.alert(a, current, previous, meta, "aegis-ebs@" + config.buildingId());
    if (rsaSigningKey != null) {
      xml = CapXml.signAlert(xml, rsaSigningKey, rsaSigningCert);
    }
    send(ex, 200, "application/cap+xml; charset=utf-8", xml);
  }

  /** Prometheus text format: HELP/TYPE lines, counters end in _total, latency as a summary. */
  String prometheus() {
    StringBuilder b = new StringBuilder(1024);
    counter(b, "aegis_alerts_published_total", "Alerts committed by ALERT_PUBLISH.", metrics.publishedCount());
    counter(b, "aegis_ack_received_total", "Device receipts (ACK_RECEIVED).", metrics.ackReceivedCount());
    counter(b, "aegis_ack_user_total", "Human acknowledgements (ACK_USER).", metrics.ackUserCount());
    counter(b, "aegis_delivery_retries_total", "Delivery retransmissions.", metrics.retryCount());
    counter(b, "aegis_deliveries_failed_total", "Deliveries that exhausted retries.", metrics.failedCount());
    counter(b, "aegis_slow_client_drops_total", "Frames evicted from slow clients.", metrics.slowClientDrops());
    counter(b, "aegis_slow_client_disconnects_total", "Slow clients disconnected.", metrics.slowClientDisconnects());
    counter(b, "aegis_multicast_hints_sent_total", "Signed ALERT_HINT datagrams sent.", hintsSent.getAsLong());
    gauge(b, "aegis_devices_online", "Authenticated device sessions.", sessions.onlineDeviceCount());
    gauge(b, "aegis_sessions_open", "Open TLS sessions (any kind).", sessions.size());
    b.append("# HELP aegis_delivery_latency_ms Publish-to-ACK_RECEIVED latency (recent window).\n")
        .append("# TYPE aegis_delivery_latency_ms summary\n");
    for (double q : new double[] {0.5, 0.95, 0.99}) {
      b.append("aegis_delivery_latency_ms{quantile=\"").append(String.format(Locale.ROOT, "%.2f", q))
          .append("\"} ").append(metrics.percentile(q * 100)).append('\n');
    }
    return b.toString();
  }

  private static void counter(StringBuilder b, String name, String help, long v) {
    b.append("# HELP ").append(name).append(' ').append(help).append('\n')
        .append("# TYPE ").append(name).append(" counter\n").append(name).append(' ').append(v).append('\n');
  }

  private static void gauge(StringBuilder b, String name, String help, long v) {
    b.append("# HELP ").append(name).append(' ').append(help).append('\n')
        .append("# TYPE ").append(name).append(" gauge\n").append(name).append(' ').append(v).append('\n');
  }

  private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().set("Content-Type", type);
    ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
    ex.getResponseHeaders().set("Cache-Control", "no-store");
    boolean head = "HEAD".equals(ex.getRequestMethod());
    ex.sendResponseHeaders(status, head ? -1 : bytes.length);
    if (!head) {
      try (OutputStream os = ex.getResponseBody()) {
        os.write(bytes);
      }
    }
  }
}
