package aegis.server;

import aegis.persistence.AuditRepo;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;

/**
 * Durable audit trail (audit_events). Best-effort: an audit write failure is
 * logged but never breaks the command path; correlationId ties every event to
 * the originating wire messageId/requestId.
 */
public final class AuditService {
  private static final Logger LOG = LoggerFactory.getLogger(AuditService.class);

  private final AuditRepo repo;

  public AuditService(AuditRepo repo) { this.repo = repo; }

  public void append(String actorId, String action, String scope, String outcome,
                     String correlationId, JsonNode payload) {
    appendReturningId(actorId, action, scope, outcome, correlationId, payload);
  }

  public String appendReturningId(String actorId, String action, String scope, String outcome,
                                  String correlationId, JsonNode payload) {
    try {
      return repo.append(actorId, action, scope, outcome, correlationId,
          payload == null ? null : Json.write(payload)).id();
    } catch (SQLException e) {
      LOG.warn("audit append failed action={} correlation={}: {}", action, correlationId, e.toString());
      return null;
    }
  }

  public void append(String actorId, String action, String scope, String outcome, String correlationId) {
    append(actorId, action, scope, outcome, correlationId, null);
  }

  public AuditRepo.ChainVerification verifyChain() throws SQLException {
    return repo.verifyChain();
  }

  public String headHash() throws SQLException {
    return repo.headHash();
  }
}
