package aegis.networklab;

import org.junit.jupiter.api.Test;

import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HintSignerTest {

  private static final long NOW = 1_800_000_000_000L;
  private final HintSigner signer = new HintSigner();
  private final LabDatagramCodec codec = new LabDatagramCodec();

  private PublicKey key() throws Exception {
    return HintSigner.decodePublicKey(signer.publicKeyBase64());
  }

  @Test
  void signedHintSurvivesTheWireAndVerifies() throws Exception {
    AlertHint h = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW);
    AlertHint back = codec.decodeHint(codec.encode(h));
    assertEquals(h, back);
    assertTrue(HintSigner.verify(back, key(), NOW + 1000));
  }

  @Test
  void tamperedFieldsAreRejected() throws Exception {
    AlertHint h = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW);
    assertFalse(HintSigner.verify(new AlertHint("A-2", 3, "AEGIS-BLD-A", NOW, h.signature()), key(), NOW));
    assertFalse(HintSigner.verify(new AlertHint("A-1", 4, "AEGIS-BLD-A", NOW, h.signature()), key(), NOW));
    assertFalse(HintSigner.verify(new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW + 1, h.signature()), key(), NOW));
  }

  @Test
  void otherKeyUnsignedAndStaleHintsAreRejected() throws Exception {
    AlertHint h = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW);
    PublicKey attacker = HintSigner.decodePublicKey(new HintSigner().publicKeyBase64());
    assertFalse(HintSigner.verify(h, attacker, NOW), "signed by someone else");
    assertFalse(HintSigner.verify(new AlertHint("A-1", 3, "AEGIS-BLD-A"), key(), NOW), "unsigned");
    assertFalse(HintSigner.verify(h, key(), NOW + HintSigner.MAX_SKEW_MILLIS + 1), "replayed later");
    assertFalse(HintSigner.verify(new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, "!!notbase64!!"), key(), NOW));
  }

  @Test
  void codecRejectsHalfSignedOrMalformedDatagrams() {
    byte[] noIssuedAt = "{\"type\":\"ALERT_HINT\",\"alertId\":\"A\",\"revision\":1,\"serverId\":\"S\",\"sig\":\"AAAAAAAAAAAAAAAAAAAA\"}"
        .getBytes();
    assertThrows(LabCodecException.class, () -> codec.decodeHint(noIssuedAt));
    byte[] badSig = "{\"type\":\"ALERT_HINT\",\"alertId\":\"A\",\"revision\":1,\"serverId\":\"S\",\"issuedAt\":1,\"sig\":\"<script>\"}"
        .getBytes();
    assertThrows(LabCodecException.class, () -> codec.decodeHint(badSig));
  }

  @Test
  void badPublicKeyEncodingIsAnError() {
    assertThrows(java.security.GeneralSecurityException.class, () -> HintSigner.decodePublicKey("%%%"));
  }

  @Test
  void scopedHintFloorAndZoneSurvivesTheWireAndVerifies() throws Exception {
    AlertHint h = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, 5, "F05-A");
    assertEquals(5, h.floorNumber());
    assertEquals("F05-A", h.zoneCode());
    assertEquals("ALERT_HINT|A-1|3|AEGIS-BLD-A|" + NOW + "|5|F05-A",
        new String(HintSigner.canonical("A-1", 3, "AEGIS-BLD-A", NOW, 5, "F05-A"),
            java.nio.charset.StandardCharsets.UTF_8));
    byte[] wire = codec.encode(h);
    String json = new String(wire, java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(json.contains("\"floorNumber\":5"), json);
    assertTrue(json.contains("\"zoneCode\":\"F05-A\""), json);
    AlertHint back = codec.decodeHint(wire);
    assertEquals(h, back);
    assertTrue(HintSigner.verify(back, key(), NOW + 1000));
  }

  @Test
  void scopedHintFloorOnlyAndZoneOnlyVerifyAndMatchCanonicalFormat() throws Exception {
    AlertHint floorOnly = signer.sign("A-2", 4, "AEGIS-BLD-A", NOW, 5, null);
    assertEquals(5, floorOnly.floorNumber());
    assertEquals(null, floorOnly.zoneCode());
    assertEquals("ALERT_HINT|A-2|4|AEGIS-BLD-A|" + NOW + "|5|",
        new String(HintSigner.canonical("A-2", 4, "AEGIS-BLD-A", NOW, 5, null),
            java.nio.charset.StandardCharsets.UTF_8));
    AlertHint floorBack = codec.decodeHint(codec.encode(floorOnly));
    assertEquals(floorOnly, floorBack);
    assertTrue(HintSigner.verify(floorBack, key(), NOW));

    AlertHint zoneOnly = signer.sign("A-3", 5, "AEGIS-BLD-A", NOW, null, "F05-A");
    assertEquals(null, zoneOnly.floorNumber());
    assertEquals("F05-A", zoneOnly.zoneCode());
    assertEquals("ALERT_HINT|A-3|5|AEGIS-BLD-A|" + NOW + "|0|F05-A",
        new String(HintSigner.canonical("A-3", 5, "AEGIS-BLD-A", NOW, null, "F05-A"),
            java.nio.charset.StandardCharsets.UTF_8));
    AlertHint zoneBack = codec.decodeHint(codec.encode(zoneOnly));
    assertEquals(zoneOnly, zoneBack);
    assertTrue(HintSigner.verify(zoneBack, key(), NOW));
  }

  @Test
  void unscopedHintUsesLegacyCanonicalFormatAndDeterministicSignature() throws Exception {
    AlertHint legacy = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW);
    AlertHint explicitNulls = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, null, null);
    AlertHint zeroAndEmpty = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, 0, "");
    AlertHint negAndBlank = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, -1, "   ");

    assertEquals("ALERT_HINT|A-1|3|AEGIS-BLD-A|" + NOW,
        new String(HintSigner.canonical("A-1", 3, "AEGIS-BLD-A", NOW, null, null),
            java.nio.charset.StandardCharsets.UTF_8));
    assertEquals(legacy, explicitNulls);
    assertEquals(legacy, zeroAndEmpty);
    assertEquals(legacy, negAndBlank);
    assertEquals(legacy.signature(), explicitNulls.signature());

    String json = new String(codec.encode(legacy), java.nio.charset.StandardCharsets.UTF_8);
    assertFalse(json.contains("floorNumber"), json);
    assertFalse(json.contains("zoneCode"), json);
    assertTrue(HintSigner.verify(codec.decodeHint(codec.encode(legacy)), key(), NOW));
  }

  @Test
  void tamperedScopeFieldsAreRejectedByEd25519() throws Exception {
    AlertHint scoped = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, 5, "F05-A");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, scoped.signature(), 6, "F05-A"), key(), NOW),
        "tampered floorNumber");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, scoped.signature(), 5, "F05-B"), key(), NOW),
        "tampered zoneCode");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, scoped.signature(), null, "F05-A"), key(), NOW),
        "stripped floorNumber");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, scoped.signature(), 5, null), key(), NOW),
        "stripped zoneCode");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, scoped.signature(), null, null), key(), NOW),
        "stripped all scope");

    AlertHint unscoped = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW);
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, unscoped.signature(), 5, null), key(), NOW),
        "injected floorNumber onto unscoped hint");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, unscoped.signature(), null, "F05-A"), key(), NOW),
        "injected zoneCode onto unscoped hint");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, unscoped.signature(), 5, "F05-A"), key(), NOW),
        "injected floor+zone onto unscoped hint");

    AlertHint floorOnly = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, 5, null);
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, floorOnly.signature(), 5, "F05-A"), key(), NOW),
        "injected zoneCode onto floor-only hint");

    AlertHint zoneOnly = signer.sign("A-1", 3, "AEGIS-BLD-A", NOW, null, "F05-A");
    assertFalse(HintSigner.verify(
        new AlertHint("A-1", 3, "AEGIS-BLD-A", NOW, zoneOnly.signature(), -1, "F05-A"), key(), NOW),
        "negative floor tampered onto zone-only hint");
  }
}
