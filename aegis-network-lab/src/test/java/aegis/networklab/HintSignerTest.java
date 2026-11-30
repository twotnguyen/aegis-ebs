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
}
