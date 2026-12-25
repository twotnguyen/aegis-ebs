package aegis.client;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Test helpers: polling await + keytool-generated TLS fixtures. */
final class TestUtil {

  private TestUtil() {}

  static void await(String what, long timeoutMs, BooleanSupplier cond) {
    long end = System.currentTimeMillis() + timeoutMs;
    while (System.currentTimeMillis() < end) {
      if (cond.getAsBoolean()) return;
      try { Thread.sleep(20); }
      catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw new AssertionError("interrupted", ie); }
    }
    throw new AssertionError("timed out after " + timeoutMs + "ms waiting for: " + what);
  }

  record TlsPair(Path keystore, Path truststore, String password) {}

  record CaPki(
      Path caKeystore,
      Path caCert,
      Path truststore,
      Path serverKeystore,
      Path clientKeystore,
      String password) {}

  /** Self-signed localhost cert: server keystore + client truststore (PKCS12). */
  static TlsPair generateTls(Path dir) throws Exception {
    java.nio.file.Files.createDirectories(dir);
    String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    Path ks = dir.resolve("server.p12");
    Path ts = dir.resolve("truststore.p12");
    Path cert = dir.resolve("server.crt");
    run(keytool, "-genkeypair", "-alias", "aegis-test", "-keyalg", "RSA", "-keysize", "2048",
        "-validity", "1", "-keystore", ks.toString(), "-storetype", "PKCS12",
        "-storepass", "changeit", "-dname", "CN=localhost",
        "-ext", "SAN=dns:localhost,ip:127.0.0.1");
    run(keytool, "-exportcert", "-rfc", "-alias", "aegis-test", "-keystore", ks.toString(),
        "-storepass", "changeit", "-file", cert.toString());
    run(keytool, "-importcert", "-noprompt", "-alias", "aegis-test", "-file", cert.toString(),
        "-keystore", ts.toString(), "-storetype", "PKCS12", "-storepass", "changeit");
    return new TlsPair(ks, ts, "changeit");
  }

  /**
   * Generates a full Internal Root CA + CA-signed server cert (with SAN &amp; EKU=serverAuth)
   * + CA-signed client cert (EKU=clientAuth) + CA truststore (mirroring gen-server-cert.sh).
   */
  static CaPki generateCaPki(Path dir, String serverCn, String san, String clientCn) throws Exception {
    java.nio.file.Files.createDirectories(dir);
    String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    String pw = "changeit";
    Path caKs = dir.resolve("aegis-ca.p12");
    Path caCert = dir.resolve("aegis-ca.crt");
    Path ts = dir.resolve("aegis-truststore.p12");
    run(keytool, "-genkeypair", "-alias", "aegis-ca", "-keyalg", "RSA", "-keysize", "2048",
        "-validity", "10", "-keystore", caKs.toString(), "-storetype", "PKCS12",
        "-storepass", pw, "-keypass", pw,
        "-dname", "CN=AEGIS Test Root CA, OU=AEGIS-EBS, O=CMP180",
        "-ext", "bc:c=ca:true", "-ext", "ku:c=keyCertSign,cRLSign");
    run(keytool, "-exportcert", "-rfc", "-alias", "aegis-ca", "-keystore", caKs.toString(),
        "-storepass", pw, "-file", caCert.toString());
    run(keytool, "-importcert", "-noprompt", "-alias", "aegis-ca", "-file", caCert.toString(),
        "-keystore", ts.toString(), "-storetype", "PKCS12", "-storepass", pw);

    Path serverKs = signLeafKeystore(dir, "server", caKs, caCert, pw,
        serverCn, "serverAuth", san);
    Path clientKs = signLeafKeystore(dir, "client", caKs, caCert, pw,
        clientCn, "clientAuth", null);
    return new CaPki(caKs, caCert, ts, serverKs, clientKs, pw);
  }

  /** Signs an additional server or client keystore under an existing test CA. */
  static Path signLeafKeystore(Path dir, String filePrefix, Path caKs, Path caCert, String pw,
                               String cn, String eku, String san) throws Exception {
    java.nio.file.Files.createDirectories(dir);
    String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    Path ks = dir.resolve(filePrefix + ".p12");
    Path csr = dir.resolve(filePrefix + ".csr");
    Path signed = dir.resolve(filePrefix + "-signed.crt");
    String alias = filePrefix;
    run(keytool, "-genkeypair", "-alias", alias, "-keyalg", "RSA", "-keysize", "2048",
        "-validity", "5", "-keystore", ks.toString(), "-storetype", "PKCS12",
        "-storepass", pw, "-keypass", pw,
        "-dname", "CN=" + cn + ", OU=AEGIS-EBS, O=CMP180");
    run(keytool, "-certreq", "-alias", alias, "-keystore", ks.toString(),
        "-storepass", pw, "-file", csr.toString());
    java.util.List<String> gencert = new java.util.ArrayList<>(java.util.List.of(
        keytool, "-gencert", "-rfc", "-alias", "aegis-ca",
        "-keystore", caKs.toString(), "-storepass", pw,
        "-infile", csr.toString(), "-outfile", signed.toString(),
        "-validity", "5", "-ext", "bc=ca:false", "-ext", "eku=" + eku));
    if (san != null && !san.isBlank()) {
      gencert.add("-ext");
      gencert.add("SAN=" + san);
    }
    run(gencert.toArray(String[]::new));
    run(keytool, "-importcert", "-noprompt", "-alias", "aegis-ca", "-file", caCert.toString(),
        "-keystore", ks.toString(), "-storepass", pw);
    run(keytool, "-importcert", "-noprompt", "-alias", alias, "-file", signed.toString(),
        "-keystore", ks.toString(), "-storepass", pw);
    return ks;
  }

  private static void run(String... cmd) throws Exception {
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes());
    if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IllegalStateException("keytool timed out"); }
    if (p.exitValue() != 0) throw new IllegalStateException("keytool failed (" + p.exitValue() + "): " + out);
  }
}
