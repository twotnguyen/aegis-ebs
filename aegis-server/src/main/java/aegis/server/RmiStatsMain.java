package aegis.server;

import java.io.ObjectInputFilter;
import java.rmi.registry.LocateRegistry;
import java.util.List;

/**
 * Bài 9 client: {@code java -cp ... aegis.server.RmiStatsMain [--port 9446] [--audit 10]}.
 * Looks up the remote object in the server's registry and prints its read-only stats.
 */
public final class RmiStatsMain {

  /** RMI replies are Java-deserialized: accept only the stats records and the JDK types RMI needs. */
  static final String FILTER = "maxdepth=20;maxrefs=100000;maxbytes=4194304;"
      // the stub is a JDK dynamic proxy (jdk.proxyN.$ProxyM); its interfaces are filtered separately
      + "aegis.server.EbsStatsService;aegis.server.EbsStatsService$*;jdk.proxy*;"
      + "java.util.*;java.lang.**;java.rmi.**;java.io.*;!*";

  private RmiStatsMain() { }

  public static void main(String[] args) throws Exception {
    int port = 9446;
    int auditRows = 10;
    for (int i = 0; i + 1 < args.length; i++) {
      switch (args[i]) {
        case "--port" -> port = Integer.parseInt(args[++i]);
        case "--audit" -> auditRows = Integer.parseInt(args[++i]);
        default -> { }
      }
    }
    ObjectInputFilter.Config.setSerialFilter(ObjectInputFilter.Config.createFilter(FILTER));
    EbsStatsService stats = (EbsStatsService) LocateRegistry.getRegistry("127.0.0.1", port)
        .lookup(EbsStatsService.NAME);

    EbsStatsService.Overview o = stats.overview();
    System.out.println("AEGIS EBS — RMI stats (rmi://127.0.0.1:" + port + "/" + EbsStatsService.NAME + ")");
    System.out.printf("  building %s | devices online %d | sessions %d | active alerts %d | multicast hints %d%n",
        o.buildingId(), o.onlineDevices(), o.openSessions(), o.activeAlerts(), o.multicastHintsSent());

    List<EbsStatsService.AlertRow> alerts = stats.activeAlerts();
    System.out.println("\nActive alerts:");
    if (alerts.isEmpty()) System.out.println("  (none)");
    for (EbsStatsService.AlertRow a : alerts) {
      System.out.printf("  %-36s %-10s %-12s %s%n", a.alertId(), a.priority(), a.category(), a.states());
    }

    System.out.println("\nRecent audit:");
    for (EbsStatsService.AuditRow r : stats.recentAudit(auditRows)) {
      System.out.printf("  %-30s %-26s %-8s %s%n", r.occurredAt(), r.action(), r.outcome(), r.actorId());
    }
  }
}
