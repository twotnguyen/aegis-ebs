package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRevision;
import aegis.persistence.AlertState;
import aegis.protocol.Priority;
import com.fasterxml.jackson.databind.JsonNode;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.crypto.KeySelector;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.crypto.dsig.keyinfo.KeyInfo;
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory;
import javax.xml.crypto.dsig.keyinfo.X509Data;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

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
    return serialize(d, true);
  }

  /**
   * Signs a CAP 1.2 XML alert document with a W3C Enveloped XML-DSig RSA-SHA256 signature
   * ({@code <Signature xmlns="http://www.w3.org/2000/09/xmldsig#">}) appended as the last
   * child of {@code <alert>}, matching the CAP 1.2 XSD {@code <any namespace="...xmldsig#"/>} slot.
   */
  public static String signAlert(String xml, PrivateKey privateKey, X509Certificate cert) {
    Objects.requireNonNull(xml, "xml");
    Objects.requireNonNull(privateKey, "privateKey");
    try {
      Document doc = parseXml(xml);
      XMLSignatureFactory fac = XMLSignatureFactory.getInstance("DOM");
      Reference ref = fac.newReference(
          "",
          fac.newDigestMethod(DigestMethod.SHA256, null),
          List.of(
              fac.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null),
              fac.newTransform(CanonicalizationMethod.INCLUSIVE_WITH_COMMENTS, (TransformParameterSpec) null)),
          null,
          null);
      SignedInfo si = fac.newSignedInfo(
          fac.newCanonicalizationMethod(CanonicalizationMethod.INCLUSIVE_WITH_COMMENTS, (C14NMethodParameterSpec) null),
          fac.newSignatureMethod(SignatureMethod.RSA_SHA256, null),
          Collections.singletonList(ref));
      KeyInfo ki = null;
      if (cert != null) {
        KeyInfoFactory kif = fac.getKeyInfoFactory();
        X509Data x509 = kif.newX509Data(Collections.singletonList(cert));
        ki = kif.newKeyInfo(Collections.singletonList(x509));
      }
      DOMSignContext dsc = new DOMSignContext(privateKey, doc.getDocumentElement());
      XMLSignature signature = fac.newXMLSignature(si, ki);
      signature.sign(dsc);
      // Preserve exact whitespace after signing (indent=no) so canonical digest remains intact
      return serialize(doc, false);
    } catch (Exception e) {
      throw new IllegalStateException("failed to sign CAP XML alert", e);
    }
  }

  /**
   * Verifies a W3C Enveloped XML-DSig signature on a CAP 1.2 XML alert using the trusted
   * {@code publicKey}. Rejects unsigned XML, multi-signature wrapping, detached/partial references,
   * wrong keys, or any 1-character document tamper.
   */
  public static boolean verifySignature(String signedXml, PublicKey publicKey) {
    if (signedXml == null || signedXml.isBlank() || publicKey == null) return false;
    try {
      Document doc = parseXml(signedXml);
      Element root = doc.getDocumentElement();
      if (root == null || !CAP_NS.equals(root.getNamespaceURI()) || !"alert".equals(root.getLocalName())) {
        return false;
      }
      if (containsCommentNode(doc)) {
        return false;
      }
      NodeList nl = doc.getElementsByTagNameNS(XMLSignature.XMLNS, "Signature");
      if (nl.getLength() != 1) return false;
      Node sigNode = nl.item(0);
      if (sigNode.getParentNode() != root) return false;
      XMLSignatureFactory fac = XMLSignatureFactory.getInstance("DOM");
      DOMValidateContext valContext = new DOMValidateContext(
          KeySelector.singletonKeySelector(publicKey), sigNode);
      valContext.setProperty("org.jcp.xml.dsig.secureValidation", Boolean.TRUE);
      XMLSignature signature = fac.unmarshalXMLSignature(valContext);
      SignedInfo si = signature.getSignedInfo();
      if (si == null
          || si.getCanonicalizationMethod() == null
          || !CanonicalizationMethod.INCLUSIVE_WITH_COMMENTS.equals(si.getCanonicalizationMethod().getAlgorithm())
          || si.getSignatureMethod() == null
          || !SignatureMethod.RSA_SHA256.equals(si.getSignatureMethod().getAlgorithm())) {
        return false;
      }
      List<?> refs = si.getReferences();
      if (refs.size() != 1) return false;
      Reference ref = (Reference) refs.get(0);
      if (!"".equals(ref.getURI())
          || ref.getDigestMethod() == null
          || !DigestMethod.SHA256.equals(ref.getDigestMethod().getAlgorithm())) {
        return false;
      }
      List<?> transforms = ref.getTransforms();
      if (transforms == null || transforms.size() != 2
          || !Transform.ENVELOPED.equals(((Transform) transforms.get(0)).getAlgorithm())
          || !CanonicalizationMethod.INCLUSIVE_WITH_COMMENTS.equals(((Transform) transforms.get(1)).getAlgorithm())) {
        return false;
      }
      return signature.validate(valContext);
    } catch (Exception e) {
      return false;
    }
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
      link.setAttribute("href", stripIllegalXmlChars(baseUrl + "/cap/" + a.id() + ".xml"));
    }
    return serialize(d, true);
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
    child(d, parent, name).setTextContent(stripIllegalXmlChars(value));
  }

  private static void atom(Document d, Element parent, String name, String value) {
    parent.appendChild(d.createElementNS(ATOM_NS, name)).setTextContent(stripIllegalXmlChars(value));
  }

  /** Strips characters illegal in XML 1.0 (control chars except HT/LF/CR, FFFE/FFFF, lone surrogates). */
  static String stripIllegalXmlChars(String s) {
    if (s == null || s.isEmpty()) return s;
    StringBuilder sb = null;
    int len = s.length();
    for (int i = 0; i < len; ) {
      char c = s.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) {
          if (sb != null) sb.append(c).append(s.charAt(i + 1));
          i += 2;
          continue;
        }
        if (sb == null) {
          sb = new StringBuilder(len);
          sb.append(s, 0, i);
        }
        i++;
        continue;
      }
      boolean valid = !Character.isLowSurrogate(c)
          && (c == 0x09 || c == 0x0A || c == 0x0D
              || (c >= 0x20 && c <= 0xD7FF)
              || (c >= 0xE000 && c <= 0xFFFD));
      if (valid) {
        if (sb != null) sb.append(c);
      } else if (sb == null) {
        sb = new StringBuilder(len);
        sb.append(s, 0, i);
      }
      i++;
    }
    return sb == null ? s : sb.toString();
  }

  private static boolean containsCommentNode(Node node) {
    if (node.getNodeType() == Node.COMMENT_NODE) return true;
    for (Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
      if (containsCommentNode(c)) return true;
    }
    return false;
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

  private static Document parseXml(String xml) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware(true);
    f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
    f.setXIncludeAware(false);
    f.setExpandEntityReferences(false);
    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    f.setFeature("http://xml.org/sax/features/external-general-entities", false);
    f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
    f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
    return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
  }

  private static String serialize(Document d, boolean indent) {
    try {
      TransformerFactory tf = TransformerFactory.newInstance();
      tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
      Transformer t = tf.newTransformer();
      t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
      t.setOutputProperty(OutputKeys.INDENT, indent ? "yes" : "no");
      StringWriter w = new StringWriter();
      t.transform(new DOMSource(d), new StreamResult(w));
      return w.toString();
    } catch (TransformerException e) {
      throw new IllegalStateException(e);
    }
  }
}
