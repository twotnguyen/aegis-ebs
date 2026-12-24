package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.DeliveryState;

import java.io.IOException;
import java.io.ObjectInputFilter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.UnicastRemoteObject;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Exports {@link EbsStatsService} with its own RMI registry on ONE port, bound to loopback.
 * shortcut: loopback only (the stats include actor ids), add a LAN bind + auth if a remote
 * console is ever needed.
 */
final class EbsStatsServer implements EbsStatsService {

  /**
   * Server-side JEP 290 deserialization filter for incoming RMI calls to {@link EbsStatsService}:
   * all methods take either no arguments or a primitive {@code int}, so only basic JDK/RMI
   * transport types are permitted and every foreign class is {@code REJECTED}.
   */
  static final ObjectInputFilter SERVER_FILTER = ObjectInputFilter.Config.createFilter(
      "maxdepth=5;maxrefs=100;maxarray=100;maxbytes=65536;"
          + "java.lang.String;java.lang.Number;java.lang.Integer;java.lang.Long;"
          + "java.rmi.server.ObjID;java.rmi.server.UID;java.rmi.dgc.VMID;java.rmi.dgc.Lease;!*");

  /** Same instance for registry + object so both share one listening port. */
  private static final RMIServerSocketFactory LOOPBACK = new RMIServerSocketFactory() {
    @Override public ServerSocket createServerSocket(int port) throws IOException {
      return new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
    }
    @Override public boolean equals(Object o) { return o == this; }
    @Override public int hashCode() { return 1; }
  };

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

  /** Port 0 = pick a free one. Returns the bound port. */
  int start(int requestedPort) throws IOException {
    // the stub tells clients where to connect: must match the loopback bind
    if (System.getProperty("java.rmi.server.hostname") == null) {
      System.setProperty("java.rmi.server.hostname", "127.0.0.1");
    }
    port = requestedPort != 0 ? requestedPort : freeLoopbackPort();
    registry = LocateRegistry.createRegistry(port, null, LOOPBACK);
    EbsStatsService stub = (EbsStatsService) UnicastRemoteObject.exportObject(
        this, port, null, LOOPBACK, SERVER_FILTER);
    registry.rebind(NAME, stub);
    return port;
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

  @Override
  public Overview overview() throws RemoteException {
    try {
      return new Overview(config.buildingId(), sessions.onlineDeviceCount(), sessions.size(),
          store.activeAlerts(config.buildingId()).size(), hintsSent.getAsLong());
    } catch (SQLException e) {
      throw new RemoteException("stats query failed"); // no SQL details over the wire
    }
  }

  @Override
  public List<AlertRow> activeAlerts() throws RemoteException {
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
