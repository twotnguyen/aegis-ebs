package aegis.server;

import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import java.util.Map;

/**
 * Bài 9 (RMI): READ-ONLY management interface of a running server. No method changes state,
 * so a remote caller can observe but never publish, ACK or grant. Bound as {@link #NAME}.
 */
public interface EbsStatsService extends Remote {

  String NAME = "EbsStats";

  /** Building-level snapshot. */
  record Overview(String buildingId, int onlineDevices, int openSessions, int activeAlerts,
                  long multicastHintsSent) implements Serializable { }

  /** Delivery-state counts (state name -> count) for one active alert. */
  record AlertRow(String alertId, String category, String priority, Map<String, Integer> states)
      implements Serializable { }

  /** One audit line (payload omitted on purpose: it may contain operator details). */
  record AuditRow(String occurredAt, String actorId, String action, String outcome)
      implements Serializable { }

  Overview overview() throws RemoteException;

  List<AlertRow> activeAlerts() throws RemoteException;

  /** Newest first; limit is clamped to 1..200. */
  List<AuditRow> recentAudit(int limit) throws RemoteException;

  /** Token-authenticated variants (required when server is started with {@code --rmi-token}). */
  Overview overview(String token) throws RemoteException;

  List<AlertRow> activeAlerts(String token) throws RemoteException;

  List<AuditRow> recentAudit(int limit, String token) throws RemoteException;
}
