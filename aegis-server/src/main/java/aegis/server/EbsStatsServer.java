package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.DeliveryState;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.rmi.AccessException;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.UnicastRemoteObject;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Exports {@link EbsStatsService} with its own TLS RMI registry on ONE loopback port
 * ({@code 127.0.0.1}), protected by:
 * <ul>
 *   <li>TLS server/client socket factories ({@link TlsRmiClientSocketFactory});</li>
 *   <li>Strict JEP 290 {@code sun.rmi.registry.registryFilter} on the Registry itself;</li>
 *   <li>Strict {@link #SERVER_FILTER} on exported {@link EbsStatsService} calls;</li>
 *   <li>Optional constant-time bearer token ({@code --rmi-token}).</li>
 * </ul>
 */
final class EbsStatsServer implements EbsStatsService {

  /**
   * Strict JEP 290 deserialization filter installed on the RMI Registry itself
   * ({@code sun.rmi.registry.registryFilter}) BEFORE {@link LocateRegistry#createRegistry}.
   * Allows only standard RMI stub/ref plumbing + {@link TlsRmiClientSocketFactory}; rejects all else.
   */
  static final String REGISTRY_FILTER =
      "maxdepth=10;maxrefs=200;maxarray=100;maxbytes=65536;"
          + "java.lang.String;java.lang.Number;java.lang.Integer;java.lang.Long;"
          + "java.lang.reflect.Proxy;"
          + "java.rmi.Remote;java.rmi.server.RemoteObject;java.rmi.server.RemoteObjectInvocationHandler;"
          + "java.rmi.server.RemoteStub;java.rmi.server.UnicastRemoteObject;"
          + "java.rmi.server.ObjID;java.rmi.server.UID;java.rmi.server.RMIClientSocketFactory;"
          + "java.rmi.dgc.VMID;java.rmi.dgc.Lease;"
          + "sun.rmi.server.UnicastRef;sun.rmi.server.UnicastRef2;"
          + "sun.rmi.transport.LiveRef;sun.rmi.transport.tcp.TCPEndpoint;"
          + "aegis.server.TlsRmiClientSocketFactory;aegis.server.EbsStatsService;jdk.proxy*;!*";

  static {
    installRegistryFilter();
  }

  static void installRegistryFilter() {
    if (System.getProperty("sun.rmi.registry.registryFilter") == null) {
      System.setProperty("sun.rmi.registry.registryFilter", REGISTRY_FILTER);
    }
  }

  /**
   * Server-side JEP 290 deserialization filter for incoming RMI calls to {@link EbsStatsService}:
   * methods take only primitive {@code int} or optional {@code String} token, so only basic
   * JDK/RMI transport types are permitted and every foreign class is {@code REJECTED}.
   */
  static final ObjectInputFilter SERVER_FILTER = ObjectInputFilter.Config.createFilter(
      "maxdepth=5;maxrefs=100;maxarray=100;maxbytes=65536;"
          + "java.lang.String;java.lang.Number;java.lang.Integer;java.lang.Long;"
          + "java.rmi.server.ObjID;java.rmi.server.UID;java.rmi.dgc.VMID;java.rmi.dgc.Lease;!*");

  private static final class TlsLoopbackServerSocketFactory implements RMIServerSocketFactory {
    private final SSLContext sslContext;
    private final boolean requireMtls;

    TlsLoopbackServerSocketFactory(SSLContext sslContext, boolean requireMtls) {
      this.sslContext = sslContext;
      this.requireMtls = requireMtls;
    }

    @Override
    public ServerSocket createServerSocket(int port) throws IOException {
      SSLServerSocket ss = (SSLServerSocket) sslContext.getServerSocketFactory()
          .createServerSocket(port, 50, InetAddress.getLoopbackAddress());
      ss.setNeedClientAuth(requireMtls);
      return ss;
    }

    @Override public boolean equals(Object o) { return o == this; }
    @Override public int hashCode() { return System.identityHashCode(this); }
  }

  private final ServerConfig config;
  private final SessionRegistry sessions;
  private final ServerStore store;
  private final AuditRepo audit;
  private final LongSupplier hintsSent;
  private Registry registry;
  private int port;

  EbsStatsServer(ServerConfig config, SessionRegistry sessions, ServerStore store, AuditRepo audit,
                 LongSupplier hintsSent) {
    this.config = config;
    this.sessions = sessions;
    this.store = store;
    this.audit = audit;
    this.hintsSent = hintsSent;
  }

  /** Port 0 = pick a free one. Returns the bound TLS port. */
  int start(int requestedPort) throws Exception {
    installRegistryFilter();
    // the stub tells clients where to connect: must match the loopback bind
    if (System.getProperty("java.rmi.server.hostname") == null) {
      System.setProperty("java.rmi.server.hostname", "127.0.0.1");
    }
    SSLContext ssl = TlsGateway.sslContext(config);
    RMIServerSocketFactory ssf = new TlsLoopbackServerSocketFactory(ssl, config.requireMtls());
    TlsRmiClientSocketFactory csf = new TlsRmiClientSocketFactory();
    port = requestedPort != 0 ? requestedPort : freeLoopbackPort();
    registry = LocateRegistry.createRegistry(port, csf, ssf);
    EbsStatsService stub = (EbsStatsService) UnicastRemoteObject.exportObject(
        this, port, csf, ssf, SERVER_FILTER);
    registry.rebind(NAME, stub);
    return port;
  }

  /** Helper for clients/tests: looks up {@link EbsStatsService} over pinned TLS. */
  static EbsStatsService connect(String host, int port, SSLContext clientSsl) throws Exception {
    TlsRmiClientSocketFactory.setClientContext(clientSsl);
    return (EbsStatsService) LocateRegistry.getRegistry(host, port, new TlsRmiClientSocketFactory())
        .lookup(NAME);
  }

  int port() { return port; }

  void stop() {
    try {
      if (registry != null) {
        registry.unbind(NAME);
        UnicastRemoteObject.unexportObject(registry, true);
      }
      UnicastRemoteObject.unexportObject(this, true);
    } catch (NoSuchObjectException ignored) {
      // never exported / already stopped
    } catch (Exception ignored) {
      // shutting down anyway
    }
  }

  private static int freeLoopbackPort() throws IOException {
    try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return s.getLocalPort();
    }
  }

  private void verifyToken(String provided) throws RemoteException {
    String expected = config.rmiToken();
    if (expected == null || expected.isBlank()) return;
    if (provided == null || !MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.UTF_8),
        provided.getBytes(StandardCharsets.UTF_8))) {
      throw new AccessException("RMI authentication failed: invalid or missing token");
    }
  }

  @Override
  public Overview overview() throws RemoteException {
    return overview(null);
  }

  @Override
  public Overview overview(String token) throws RemoteException {
    verifyToken(token);
    try {
      return new Overview(config.buildingId(), sessions.onlineDeviceCount(), sessions.size(),
          store.activeAlerts(config.buildingId()).size(), hintsSent.getAsLong());
    } catch (SQLException e) {
      throw new RemoteException("stats query failed"); // no SQL details over the wire
    }
  }

  @Override
  public List<AlertRow> activeAlerts() throws RemoteException {
    return activeAlerts(null);
  }

  @Override
  public List<AlertRow> activeAlerts(String token) throws RemoteException {
    verifyToken(token);
    try {
      Map<String, Map<DeliveryState, Integer>> stats = store.activeAlertStats(config.buildingId());
      List<AlertRow> out = new ArrayList<>();
      for (Alert a : store.activeAlerts(config.buildingId())) {
        Map<String, Integer> states = new LinkedHashMap<>();
        stats.getOrDefault(a.id(), Map.of()).forEach((k, v) -> states.put(k.name(), v));
        out.add(new AlertRow(a.id(), a.category(), String.valueOf(a.priority()), states));
      }
      return out;
    } catch (SQLException e) {
      throw new RemoteException("stats query failed");
    }
  }

  @Override
  public List<AuditRow> recentAudit(int limit) throws RemoteException {
    return recentAudit(limit, null);
  }

  @Override
  public List<AuditRow> recentAudit(int limit, String token) throws RemoteException {
    verifyToken(token);
    try {
      List<AuditRow> out = new ArrayList<>();
      for (AuditEvent e : audit.recent(Math.max(1, Math.min(200, limit)))) {
        out.add(new AuditRow(String.valueOf(e.occurredAt()), e.actorId(), e.action(), e.outcome()));
      }
      return out;
    } catch (SQLException e) {
      throw new RemoteException("audit query failed");
    }
  }
}
