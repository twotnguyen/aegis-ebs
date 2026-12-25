package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRevision;
import aegis.persistence.AlertState;
import aegis.protocol.Priority;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CapXmlTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00.123Z");

  private static Alert alert(AlertState state, int rev, String category) {
    return new Alert("A-1", "BLD", "U-1", category, Priority.CRITICAL, state, rev, T0, T0.plusSeconds(3600));
  }

  private static AlertRevision rev(int n, String title, String body) {
    return new AlertRevision("A-1", n, title, body, "{}", T0.plusSeconds(60L * (n - 1)), "U-1");
  }

  static Document parse(String xml) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware(true);
    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
  }

  /** Validate against the official OASIS CAP-v1.2.xsd (test resource, unmodified). */
  static void assertValidCap(String xml) throws Exception {
    javax.xml.validation.SchemaFactory sf =
        javax.xml.validation.SchemaFactory.newInstance(javax.xml.XMLConstants.W3C_XML_SCHEMA_NS_URI);
    sf.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
    sf.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
    javax.xml.validation.Schema schema = sf.newSchema(CapXmlTest.class.getResource("/cap/CAP-v1.2.xsd"));
    schema.newValidator().validate(new javax.xml.transform.stream.StreamSource(new java.io.StringReader(xml)));
  }

  static String text(Document d, String name) {
    return d.getElementsByTagNameNS(CapXml.CAP_NS, name).item(0).getTextContent();
  }

  /** Child element names of the root, in document order (CAP 1.2 is an xs:sequence). */
  private static List<String> rootOrder(Document d) {
    List<String> out = new ArrayList<>();
    for (Node n = d.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e) out.add(e.getLocalName());
    }
    return out;
  }

  @Test
  void firstRevisionIsAnExerciseAlertInSchemaOrder() throws Exception {
    Document d = parse(CapXml.alert(alert(AlertState.ACTIVE, 1, "FIRE_DRILL"), rev(1, "Fire drill", "Use stair B"),
        List.of(), Json.MAPPER.readTree("{\"simulation\":true,\"scope\":{\"floorNumber\":5,\"zoneCode\":\"B\"}}"),
        "aegis-ebs@BLD"));
    assertEquals(CapXml.CAP_NS, d.getDocumentElement().getNamespaceURI());
    assertEquals(List.of("identifier", "sender", "sent", "status", "msgType", "scope", "restriction", "note", "info"),
        rootOrder(d));
    assertEquals("urn:aegis:BLD:A-1:1", text(d, "identifier"));
    assertEquals("2026-12-01T08:00:00+00:00", text(d, "sent"), "CAP dateTime: seconds + explicit offset");
    assertEquals("Exercise", text(d, "status"));
    assertEquals("Alert", text(d, "msgType"));
    assertEquals("Fire", text(d, "category"));
    assertEquals("Building BLD, floor 5, zone B", text(d, "areaDesc"));
    assertEquals("CRITICAL", text(d, "value"));
  }

  @Test
  void laterRevisionIsAnUpdateReferencingEveryPreviousOne() throws Exception {
    Document d = parse(CapXml.alert(alert(AlertState.ACTIVE, 3, "FIRE"), rev(3, "v3", "x"),
        List.of(rev(1, "v1", "x"), rev(2, "v2", "x")), Json.MAPPER.readTree("{\"simulation\":false}"), "S"));
    assertEquals("Update", text(d, "msgType"));
    assertEquals("Actual", text(d, "status"));
    assertEquals("S,urn:aegis:BLD:A-1:1,2026-12-01T08:00:00+00:00 S,urn:aegis:BLD:A-1:2,2026-12-01T08:01:00+00:00",
        text(d, "references"));
  }

  @Test
  void cancelledAlertIsACancelMessage() throws Exception {
    Document d = parse(CapXml.alert(alert(AlertState.CANCELLED, 2, "FIRE"), rev(2, "v2", "x"),
        List.of(rev(1, "v1", "x")), Json.MAPPER.readTree("{}"), "S"));
    assertEquals("Cancel", text(d, "msgType"));
  }

  @Test
  void hostileTextIsEscapedAndUnknownEnumsFallBack() throws Exception {
    String xml = CapXml.alert(alert(AlertState.ACTIVE, 1, "ALIENS"), rev(1, "<script>&\"x\"</script>", "]]> & <b>"),
        List.of(), Json.MAPPER.readTree("{\"urgency\":\"RIGHT NOW\",\"severity\":\"Minor\"}"), "S");
    assertFalse(xml.contains("<script>"), "markup must be escaped");
    Document d = parse(xml);
    assertEquals("<script>&\"x\"</script>", text(d, "headline"));
    assertEquals("]]> & <b>", text(d, "instruction"));
    assertEquals("Other", text(d, "category"));
    assertEquals("Immediate", text(d, "urgency"), "invalid value replaced by CAP default");
    assertEquals("Minor", text(d, "severity"));
  }

  @Test
  void everyMessageTypeValidatesAgainstTheOfficialSchema() throws Exception {
    assertValidCap(CapXml.alert(alert(AlertState.ACTIVE, 1, "FIRE_DRILL"), rev(1, "t", "b"), List.of(),
        Json.MAPPER.readTree("{\"simulation\":true,\"scope\":{\"floorNumber\":5}}"), "aegis-ebs@BLD"));
    assertValidCap(CapXml.alert(alert(AlertState.ACTIVE, 2, "GAS_LEAK"), rev(2, "t", null),
        List.of(rev(1, "t", "b")), Json.MAPPER.readTree("{\"simulation\":false}"), "aegis-ebs@BLD"));
    assertValidCap(CapXml.alert(alert(AlertState.CANCELLED, 2, "X"), rev(2, "<t>", "&"),
        List.of(rev(1, "t", "b")), Json.MAPPER.readTree("{}"), "aegis-ebs@BLD"));
  }

  @Test
  void schemaValidationReallyRejectsBrokenCap() {
    org.junit.jupiter.api.Assertions.assertThrows(org.xml.sax.SAXException.class, () -> assertValidCap(
        "<alert xmlns=\"urn:oasis:names:tc:emergency:cap:1.2\"><identifier>x</identifier></alert>"));
  }

  @Test
  void atomFeedLinksEachActiveAlertToItsCapDocument() throws Exception {
    Alert a = alert(AlertState.ACTIVE, 1, "FIRE");
    Document d = parse(CapXml.atomFeed("urn:feed", "http://h:1", T0, List.of(a), Map.of("A-1", rev(1, "t", "b"))));
    assertEquals(CapXml.ATOM_NS, d.getDocumentElement().getNamespaceURI());
    Element link = (Element) d.getElementsByTagNameNS(CapXml.ATOM_NS, "link").item(0);
    assertEquals("http://h:1/cap/A-1.xml", link.getAttribute("href"));
    assertEquals("application/cap+xml", link.getAttribute("type"));
    assertTrue(d.getElementsByTagNameNS(CapXml.ATOM_NS, "entry").getLength() == 1);
  }

  @Test
  void allClearAndOfficeInfraCategoriesEmitValidCapResponseTypes() throws Exception {
    String allClear = CapXml.alert(alert(AlertState.ACTIVE, 1, "ALL_CLEAR"),
        rev(1, "DA AN TOAN", "Su co da duoc khac phuc"), List.of(),
        Json.MAPPER.readTree("{\"simulation\":true}"), "aegis-ebs@BLD");
    assertValidCap(allClear);
    Document acDoc = parse(allClear);
    assertEquals("Safety", text(acDoc, "category"));
    assertEquals("AllClear", text(acDoc, "responseType"));

    String power = CapXml.alert(alert(AlertState.ACTIVE, 1, "POWER_OUTAGE"),
        rev(1, "Cup dien tang 5", "Luu du lieu"), List.of(),
        Json.MAPPER.readTree("{\"simulation\":true}"), "aegis-ebs@BLD");
    assertValidCap(power);
    Document pDoc = parse(power);
    assertEquals("Infra", text(pDoc, "category"));
    assertEquals("Prepare", text(pDoc, "responseType"));

    String fire = CapXml.alert(alert(AlertState.ACTIVE, 1, "FIRE"),
        rev(1, "Chay tang 5", "So tan"), List.of(),
        Json.MAPPER.readTree("{\"simulation\":true}"), "aegis-ebs@BLD");
    assertValidCap(fire);
    assertEquals("Evacuate", text(parse(fire), "responseType"));
  }

  @Test
  void urgencyAndSeverityMapFromPriorityAndAllClearAndPassSchema() throws Exception {
    Alert crit = new Alert("A-C", "BLD", "U-1", "FIRE", Priority.CRITICAL, AlertState.ACTIVE, 1, T0, T0.plusSeconds(600));
    Alert emer = new Alert("A-E", "BLD", "U-1", "GAS_LEAK", Priority.EMERGENCY, AlertState.ACTIVE, 1, T0, T0.plusSeconds(600));
    Alert warn = new Alert("A-W", "BLD", "U-1", "POWER_OUTAGE", Priority.WARNING, AlertState.ACTIVE, 1, T0, T0.plusSeconds(600));
    Alert info = new Alert("A-I", "BLD", "U-1", "MAINTENANCE", Priority.INFO, AlertState.ACTIVE, 1, T0, T0.plusSeconds(600));
    Alert clear = new Alert("A-AC", "BLD", "U-1", "ALL_CLEAR", Priority.INFO, AlertState.ACTIVE, 1, T0, T0.plusSeconds(600));

    String critXml = CapXml.alert(crit, rev(1, "Fire", "Evac"), List.of(), Json.obj(), "aegis-ebs@BLD");
    assertValidCap(critXml);
    Document dCrit = parse(critXml);
    assertEquals("Immediate", text(dCrit, "urgency"));
    assertEquals("Extreme", text(dCrit, "severity"));

    String emerXml = CapXml.alert(emer, rev(1, "Gas", "Evac"), List.of(), Json.obj(), "aegis-ebs@BLD");
    assertValidCap(emerXml);
    Document dEmer = parse(emerXml);
    assertEquals("Immediate", text(dEmer, "urgency"));
    assertEquals("Severe", text(dEmer, "severity"));

    String warnXml = CapXml.alert(warn, rev(1, "Power", "Save"), List.of(), Json.obj(), "aegis-ebs@BLD");
    assertValidCap(warnXml);
    Document dWarn = parse(warnXml);
    assertEquals("Expected", text(dWarn, "urgency"));
    assertEquals("Moderate", text(dWarn, "severity"));

    String infoXml = CapXml.alert(info, rev(1, "Maint", "Note"), List.of(), Json.obj(), "aegis-ebs@BLD");
    assertValidCap(infoXml);
    Document dInfo = parse(infoXml);
    assertEquals("Future", text(dInfo, "urgency"));
    assertEquals("Minor", text(dInfo, "severity"));

    String clearXml = CapXml.alert(clear, rev(1, "All Clear", "Safe"), List.of(), Json.obj(), "aegis-ebs@BLD");
    assertValidCap(clearXml);
    Document dClear = parse(clearXml);
    assertEquals("Past", text(dClear, "urgency"));
    assertEquals("Minor", text(dClear, "severity"));
    assertEquals("AllClear", text(dClear, "responseType"));
  }

  @Test
  void signedCapXmlValidatesAgainstCap12XsdAndDetectsOneCharTamper() throws Exception {
    Path tmp = java.nio.file.Files.createTempDirectory("aegis-cap-dsig");
    try {
      Path ksPath = TestSupport.generateKeystore(tmp);
      java.security.KeyStore ks = TlsGateway.loadKeyStore(ksPath, "changeit");
      java.security.PrivateKey priv = (java.security.PrivateKey) ks.getKey("aegis", "changeit".toCharArray());
      java.security.cert.X509Certificate cert = (java.security.cert.X509Certificate) ks.getCertificate("aegis");

      String unsigned = CapXml.alert(alert(AlertState.ACTIVE, 1, "FIRE"),
          rev(1, "Fire on Floor 5", "Evacuate via Stair B immediately."),
          List.of(), Json.MAPPER.readTree("{\"simulation\":true,\"scope\":{\"floorNumber\":5,\"zoneCode\":\"F05-A\"}}"),
          "aegis-ebs@BLD");

      String signed = CapXml.signAlert(unsigned, priv, cert);
      assertTrue(signed.contains("Signature"), "signed CAP XML must contain XML-DSig Signature element");
      assertValidCap(signed);
      assertTrue(CapXml.verifySignature(signed, cert.getPublicKey()),
          "valid XML-DSig signature must verify with matching RSA public key");
      assertFalse(CapXml.verifySignature(unsigned, cert.getPublicKey()),
          "unsigned CAP XML must fail signature verification");

      // 1-character tamper in headline/instruction MUST break verification
      String tampered = signed.replace("Stair B", "Stair C");
      assertFalse(signed.equals(tampered), "tamper replacement must change XML");
      assertFalse(CapXml.verifySignature(tampered, cert.getPublicKey()),
          "1-char tamper in signed CAP XML must fail verification");

      // Wrong RSA public key MUST fail verification
      java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("RSA");
      kpg.initialize(2048);
      java.security.PublicKey wrongKey = kpg.generateKeyPair().getPublic();
      assertFalse(CapXml.verifySignature(signed, wrongKey),
          "signature verified with wrong RSA public key must return false");
    } finally {
      try (var walk = java.nio.file.Files.walk(tmp)) {
        walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
          try { java.nio.file.Files.deleteIfExists(p); } catch (Exception ignored) { }
        });
      }
    }
  }
}
