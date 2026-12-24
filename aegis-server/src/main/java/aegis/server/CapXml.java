package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRevision;
import aegis.persistence.AlertState;
import aegis.protocol.Priority;
import com.fasterxml.jackson.databind.JsonNode;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OASIS Common Alerting Protocol v1.2 export — the interchange format real alerting networks
 * (FEMA IPAWS, Google Public Alerts, EU-Alert feeds) consume. Built with DOM so every value is
 * XML-escaped; field order follows the CAP 1.2 schema sequence.
 */
public final class CapXml {

  public static final String CAP_NS = "urn:oasis:names:tc:emergency:cap:1.2";
  public static final String ATOM_NS = "http://www.w3.org/2005/Atom";

  /** CAP dateTime: seconds precision with explicit offset, e.g. 2026-12-01T08:00:00+00:00. */
  private static final DateTimeFormatter CAP_TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(ZoneOffset.UTC);

  private static final Set<String> URGENCY = Set.of("Immediate", "Expected", "Future", "Past", "Unknown");
  private static final Set<String> SEVERITY = Set.of("Extreme", "Severe", "Moderate", "Minor", "Unknown");
  private static final Set<String> CERTAINTY = Set.of("Observed", "Likely", "Possible", "Unlikely", "Unknown");
  /** Project categories -> CAP <category> enumeration. */
  private static final Map<String, String> CATEGORY = Map.ofEntries(
      Map.entry("FIRE", "Fire"),
      Map.entry("FIRE_DRILL", "Fire"),
      Map.entry("EARTHQUAKE", "Geo"),
      Map.entry("FLOOD", "Met"),
      Map.entry("GAS_LEAK", "CBRNE"),
      Map.entry("CHEMICAL", "CBRNE"),
      Map.entry("HAZMAT", "CBRNE"),
      Map.entry("SECURITY", "Security"),
      Map.entry("MEDICAL", "Health"),
      Map.entry("EVACUATION", "Safety"),
      Map.entry("ALL_CLEAR", "Safety"),
      Map.entry("MAINTENANCE", "Infra"),
      Map.entry("POWER_OUTAGE", "Infra"),
      Map.entry("NETWORK_OUTAGE", "Infra"),
      Map.entry("WATER_LEAK", "Infra"),
      Map.entry("ANNOUNCEMENT", "Other"));

  /** Project categories -> OASIS CAP 1.2 <responseType> enumeration (XSD valid). */
  private static final Map<String, String> RESPONSE_TYPE = Map.ofEntries(
      Map.entry("ALL_CLEAR", "AllClear"),
      Map.entry("FIRE", "Evacuate"),
      Map.entry("FIRE_DRILL", "Evacuate"),
      Map.entry("EVACUATION", "Evacuate"),
      Map.entry("EARTHQUAKE", "Evacuate"),
      Map.entry("GAS_LEAK", "Evacuate"),
      Map.entry("CHEMICAL", "Evacuate"),
      Map.entry("HAZMAT", "Evacuate"),
      Map.entry("SECURITY", "Shelter"),
      Map.entry("POWER_OUTAGE", "Prepare"),
      Map.entry("NETWORK_OUTAGE", "Prepare"),
      Map.entry("WATER_LEAK", "Prepare"),
      Map.entry("MAINTENANCE", "Prepare"));

  private CapXml() { }

  public static String identifier(Alert a, int revision) {
    return "urn:aegis:" + a.buildingId() + ":" + a.id() + ":" + revision;
  }

  public static String time(Instant t) {
    return CAP_TIME.format(t.truncatedTo(ChronoUnit.SECONDS));
  }

  public static String defaultUrgency(String category, Priority priority) {
    if ("ALL_CLEAR".equals(category)) return "Past";
    if (priority == null) return "Immediate";
    return switch (priority) {
      case CRITICAL, EMERGENCY -> "Immediate";
      case WARNING -> "Expected";
      case INFO -> "Future";
    };
  }

  public static String defaultSeverity(String category, Priority priority) {
    if ("ALL_CLEAR".equals(category)) return "Minor";
    if (priority == null) return "Severe";
    return switch (priority) {
      case CRITICAL -> "Extreme";
      case EMERGENCY -> "Severe";
      case WARNING -> "Moderate";
      case INFO -> "Minor";
    };
  }

  /**
   * One CAP alert for the CURRENT revision. {@code previous} (oldest first, may be empty) builds
   * the CAP {@code <references>} chain required for Update/Cancel messages.
   */
  public static String alert(Alert a, AlertRevision current, List<AlertRevision> previous,
                             JsonNode meta, String sender) {
    Document d = newDocument();
    Element root = d.createElementNS(CAP_NS, "alert");
    d.appendChild(root);
    boolean simulation = meta.path("simulation").asBoolean(true);
    boolean cancelled = a.state() == AlertState.CANCELLED;

    text(d, root, "identifier", identifier(a, current.revision()));
    text(d, root, "sender", sender);
    text(d, root, "sent", time(current.createdAt()));
    // CAP's own word for drills: Exercise. Real alerts would be Actual.
    text(d, root, "status", simulation ? "Exercise" : "Actual");
    text(d, root, "msgType", cancelled ? "Cancel" : current.revision() > 1 ? "Update" : "Alert");
    text(d, root, "scope", "Restricted");
    text(d, root, "restriction", "Occupants of building " + a.buildingId());
    if (simulation) text(d, root, "note", "SIMULATION / TRAINING ONLY - not a real emergency");
    if (!previous.isEmpty()) {
      StringBuilder refs = new StringBuilder();
      for (AlertRevision r : previous) {
        if (refs.length() > 0) refs.append(' ');
        refs.append(sender).append(',').append(identifier(a, r.revision())).append(',')
            .append(time(r.createdAt()));
      }
      text(d, root, "references", refs.toString());
    }

    Element info = child(d, root, "info");
    text(d, info, "language", "vi-VN");
    text(d, info, "category", CATEGORY.getOrDefault(a.category(), "Other"));
    text(d, info, "event", a.category());
    String responseType = RESPONSE_TYPE.get(a.category());
    if (responseType != null) text(d, info, "responseType", responseType);
    text(d, info, "urgency", pick(meta, "urgency", URGENCY, defaultUrgency(a.category(), a.priority())));
    text(d, info, "severity", pick(meta, "severity", SEVERITY, defaultSeverity(a.category(), a.priority())));
    text(d, info, "certainty", pick(meta, "certainty", CERTAINTY, "Observed"));
    if (a.expiresAt() != null) text(d, info, "expires", time(a.expiresAt()));
    text(d, info, "senderName", "AEGIS-EBS " + a.buildingId());
    text(d, info, "headline", current.title());
    if (current.body() != null) text(d, info, "instruction", current.body());
    Element priority = child(d, info, "parameter");
    text(d, priority, "valueName", "AEGIS-PRIORITY");
    text(d, priority, "value", a.priority().name());

    Element area = child(d, info, "area");
    JsonNode scope = meta.path("scope");
    StringBuilder desc = new StringBuilder("Building ").append(a.buildingId());
    if (scope.hasNonNull("floorNumber")) desc.append(", floor ").append(scope.get("floorNumber").asInt());
    if (scope.hasNonNull("zoneCode")) desc.append(", zone ").append(scope.get("zoneCode").asText());
    text(d, area, "areaDesc", desc.toString());
    return serialize(d);
  }

  /** Atom 1.0 index of active alerts, each entry linking to its CAP document. */
  public static String atomFeed(String feedId, String baseUrl, Instant updated, List<Alert> alerts,
                                Map<String, AlertRevision> currentById) {
    Document d = newDocument();
    Element feed = d.createElementNS(ATOM_NS, "feed");
    d.appendChild(feed);
    atom(d, feed, "id", feedId);
    atom(d, feed, "title", "AEGIS-EBS active alerts (SIMULATION)");
    atom(d, feed, "updated", time(updated));
    for (Alert a : alerts) {
      AlertRevision r = currentById.get(a.id());
      if (r == null) continue;
      Element e = (Element) feed.appendChild(d.createElementNS(ATOM_NS, "entry"));
      atom(d, e, "id", identifier(a, r.revision()));
      atom(d, e, "title", r.title());
      atom(d, e, "updated", time(r.createdAt()));
      Element link = (Element) e.appendChild(d.createElementNS(ATOM_NS, "link"));
      link.setAttribute("rel", "alternate");
      link.setAttribute("type", "application/cap+xml");
      link.setAttribute("href", baseUrl + "/cap/" + a.id() + ".xml");
    }
    return serialize(d);
  }

  // ---- DOM helpers -----------------------------------------------------------

  private static String pick(JsonNode meta, String field, Set<String> allowed, String fallback) {
    String v = meta.path(field).asText(fallback);
    return allowed.contains(v) ? v : fallback; // never emit a value outside the CAP enumeration
  }

  private static Element child(Document d, Element parent, String name) {
    return (Element) parent.appendChild(d.createElementNS(CAP_NS, name));
  }

  private static void text(Document d, Element parent, String name, String value) {
    child(d, parent, name).setTextContent(value);
  }

  private static void atom(Document d, Element parent, String name, String value) {
    parent.appendChild(d.createElementNS(ATOM_NS, name)).setTextContent(value);
  }

  private static Document newDocument() {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      return f.newDocumentBuilder().newDocument();
    } catch (ParserConfigurationException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String serialize(Document d) {
    try {
      TransformerFactory tf = TransformerFactory.newInstance();
      tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
      Transformer t = tf.newTransformer();
      t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
      t.setOutputProperty(OutputKeys.INDENT, "yes");
      StringWriter w = new StringWriter();
      t.transform(new DOMSource(d), new StreamResult(w));
      return w.toString();
    } catch (TransformerException e) {
      throw new IllegalStateException(e);
    }
  }
}
