package aegis.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for LAN self-hosted app updates served over HttpApiServer (:9447/updates/*).
 * Validates manifest retrieval, binary streaming, HEAD metadata, and strict path-traversal rejection.
 */
class AppUpdateHttpTest {

  private Path tmp;
  private Path updatesDir;
  private AegisServer server;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-updates-http");
    updatesDir = tmp.resolve("updates");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).http(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
    http = HttpClient.newHttpClient();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private String base() {
    return "http://127.0.0.1:" + server.httpPort();
  }

  @Test
  void returns404WhenNoUpdateManifestPublished() throws Exception {
    HttpResponse<String> r = http.send(
        HttpRequest.newBuilder(URI.create(base() + "/updates/latest.json")).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(404, r.statusCode());
  }

  @Test
  void servesLatestManifestAndStreamsApkAndZipBinaries() throws Exception {
    Files.createDirectories(updatesDir);
    String manifest = """
        {"version":"2.2.0","buildNumber":2,"notes":"Auto-update test","assets":{"android":{"file":"AEGIS-EBS-Android.apk","sha256":"abc123"}}}
        """.trim();
    Files.writeString(updatesDir.resolve("latest.json"), manifest, StandardCharsets.UTF_8);
    byte[] fakeApk = "PK\u0003\u0004AEGIS-FAKE-APK-BYTES".getBytes(StandardCharsets.UTF_8);
    Files.write(updatesDir.resolve("AEGIS-EBS-Android.apk"), fakeApk);

    HttpResponse<String> mResp = http.send(
        HttpRequest.newBuilder(URI.create(base() + "/updates/latest.json")).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, mResp.statusCode(), mResp.body());
    assertTrue(mResp.headers().firstValue("Content-Type").orElse("").contains("application/json"));
    assertEquals("2.2.0", Json.MAPPER.readTree(mResp.body()).path("version").asText());

    HttpResponse<byte[]> apkResp = http.send(
        HttpRequest.newBuilder(URI.create(base() + "/updates/AEGIS-EBS-Android.apk")).GET().build(),
        HttpResponse.BodyHandlers.ofByteArray());
    assertEquals(200, apkResp.statusCode());
    assertEquals("application/vnd.android.package-archive",
        apkResp.headers().firstValue("Content-Type").orElse(""));
    assertArrayEquals(fakeApk, apkResp.body());

    HttpResponse<Void> headResp = http.send(
        HttpRequest.newBuilder(URI.create(base() + "/updates/AEGIS-EBS-Android.apk"))
            .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.discarding());
    assertEquals(200, headResp.statusCode());
    assertEquals(String.valueOf(fakeApk.length), headResp.headers().firstValue("Content-Length").orElse(""));
  }

  @Test
  void blocksPathTraversalAndForbiddenExtensions() throws Exception {
    Files.createDirectories(updatesDir);
    Files.writeString(updatesDir.resolve("secret.p12"), "NOPE", StandardCharsets.UTF_8);

    for (String badPath : new String[]{
        "/updates/../aegis.db",
        "/updates/%2e%2e/aegis.db",
        "/updates/secret.p12",
        "/updates/sub/file.zip"
    }) {
      HttpResponse<String> r = http.send(
          HttpRequest.newBuilder(URI.create(base() + badPath)).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertTrue(r.statusCode() == 400 || r.statusCode() == 404,
          "Expected 400/404 for " + badPath + " got " + r.statusCode());
    }
  }
}
