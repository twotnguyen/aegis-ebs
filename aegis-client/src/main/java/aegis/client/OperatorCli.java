package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.networklab.DiscoveryRejectedException;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.PrintStream;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Command-line operator (SIMULATION/TRAINING ONLY): logs in over TLS and publishes or cancels
 * one alert. Exit 0 = the server accepted it, 1 = refused or unreachable, 2 = bad usage.
 */
public final class OperatorCli {

  private static final String USAGE = """
      usage: publish --user U --floor N --zone A --title T --text X [--priority CRITICAL] [--category FIRE_DRILL]
             cancel ALERT_ID --user U [--reason R]
             status ALERT_ID --user U          (who has not confirmed yet)
      common: [--host 127.0.0.1] [--port 9443] [--truststore certs/aegis-truststore.p12]
              [--truststore-password aegis-demo] [--client-keystore PATH] [--client-keypass PASS]
              [--request-id ID] [-h|--help]
      Omit --zone for a whole floor, --floor too for the whole building.
      Password: env AEGIS_PASSWORD, otherwise prompted.
      Optional mTLS env: AEGIS_CLIENT_KEYSTORE, AEGIS_CLIENT_KEYPASS.""";

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final Socket socket;
  private final FrameCodec codec = new FrameCodecImpl();

  private OperatorCli(Socket socket) {
    this.socket = socket;
  }

  public static void main(String[] args) {
    System.exit(run(args, System.getenv(), System.out));
  }

  static int run(String[] args, Map<String, String> env, PrintStream out) {
    if (isHelpRequest(args)) {
      out.println(USAGE);
      return 0;
    }
    Map<String, String> opt = new HashMap<>();
    String command;
    ObjectNode payload = MAPPER.createObjectNode();
    String requestId;
    try {
      command = args.length == 0 ? "" : args[0];
      int i = 1;
      if ((command.equals("cancel") || command.equals("status")) && args.length > 1 && !args[1].startsWith("--")) {
        payload.put("alertId", args[i++]);
      }
      for (; i < args.length; i += 2) {
        if (!args[i].startsWith("--") || i + 1 == args.length) throw new IllegalArgumentException("bad argument " + args[i]);
        opt.put(args[i].substring(2), args[i + 1]);
      }
      requestId = opt.getOrDefault("request-id", UUID.randomUUID().toString());
      if (!command.equals("status")) payload.put("requestId", requestId);
      required(opt, "user");
      switch (command) {
        case "publish" -> {
          payload.put("title", required(opt, "title"));
          payload.put("instruction", required(opt, "text"));
          payload.put("priority", opt.getOrDefault("priority", "CRITICAL"));
          payload.put("category", opt.getOrDefault("category", "FIRE_DRILL"));
          payload.put("simulation", true);
          if (opt.containsKey("floor")) payload.put("floorNumber", Integer.parseInt(opt.get("floor")));
          if (opt.containsKey("zone")) {
            required(opt, "floor");
            payload.put("zoneCode", opt.get("zone"));
          }
        }
        case "cancel" -> {
          if (!payload.has("alertId")) throw new IllegalArgumentException("cancel needs ALERT_ID");
          payload.put("reason", opt.getOrDefault("reason", ""));
        }
        case "status" -> {
          if (!payload.has("alertId")) throw new IllegalArgumentException("status needs ALERT_ID");
        }
        default -> throw new IllegalArgumentException("unknown command '" + command + "'");
      }
    } catch (IllegalArgumentException e) {
      out.println("error: " + e.getMessage());
      out.println(USAGE);
      return 2;
    }

    String password = env.get("AEGIS_PASSWORD");
    if (password == null && System.console() != null) {
      char[] typed = System.console().readPassword("password for %s: ", opt.get("user"));
      password = typed == null ? null : new String(typed);
    }
    if (password == null) {
      out.println("error: set AEGIS_PASSWORD or run in a terminal");
      return 2;
    }

    Path truststore = Path.of(opt.getOrDefault("truststore", "certs/aegis-truststore.p12"));
    String envTrustPass = env != null ? env.get(ClientConfig.ENV_TRUSTSTORE_PASSWORD) : null;
    String defaultTrustPass = (envTrustPass != null && !envTrustPass.isBlank()) ? envTrustPass : "aegis-demo";
    String trustPass = opt.getOrDefault("truststore-password", defaultTrustPass);
    String rawClientKs = opt.get("client-keystore");
    if ((rawClientKs == null || rawClientKs.isBlank()) && env != null) {
      rawClientKs = env.get(ClientConfig.ENV_CLIENT_KEYSTORE);
    }
    Path clientKeystore = (rawClientKs != null && !rawClientKs.isBlank()) ? Path.of(rawClientKs.trim()) : null;
    String clientKeyPass = opt.containsKey("client-keypass")
        ? opt.get("client-keypass")
        : opt.get("client-keystore-password");
    if (clientKeyPass == null && env != null) {
      String envKp = env.get(ClientConfig.ENV_CLIENT_KEYPASS);
      if (envKp != null && !envKp.isBlank()) clientKeyPass = envKp;
    }
    if (clientKeystore != null && (clientKeyPass == null || clientKeyPass.isBlank())) {
      out.println("error: --client-keypass or AEGIS_CLIENT_KEYPASS is required when --client-keystore is set");
      return 2;
    }

    String targetHost = opt.getOrDefault("host", "127.0.0.1");
    int targetPort = Integer.parseInt(opt.getOrDefault("port", "9443"));
    String discoveryNonce = null;
    String discoveryServerId = null;
    try {
      SSLContext sslCtx = TlsSupport.clientContext(truststore, trustPass, clientKeystore, clientKeyPass);
      if ("auto".equalsIgnoreCase(targetHost)) {
        try {
          DiscoveryClient.TrustedServer ts = TrustedDiscovery
              .broadcast(TrustedDiscovery.DEFAULT_DISCOVERY_PORT, TrustedDiscovery.DEFAULT_TIMEOUT_MS)
              .resolve(sslCtx);
          targetHost = ts.serverHost();
          targetPort = ts.tlsPort();
          discoveryNonce = ts.nonce();
          discoveryServerId = ts.serverId();
        } catch (DiscoveryRejectedException dre) {
          throw new IOException("Trusted discovery rejected: " + dre.getMessage(), dre);
        }
      }
      try (javax.net.ssl.SSLSocket socket = TlsSupport.createVerifiedSocket(sslCtx, targetHost, targetPort, 15_000)) {
        socket.setSoTimeout(15_000);
        OperatorCli cli = new OperatorCli(socket);
        ObjectNode hello = MAPPER.createObjectNode().put("clientType", "OPERATOR");
        if (discoveryNonce != null && !discoveryNonce.isBlank()) hello.put("nonce", discoveryNonce);
        Envelope shEnv = cli.requestEnvelope("HELLO", hello);
        if (!"SERVER_HELLO".equals(shEnv.type())) {
          throw new IOException("expected SERVER_HELLO before AUTH_OPERATOR, got " + shEnv.type());
        }
        JsonNode sh = shEnv.payload();
        if (discoveryNonce != null && !discoveryNonce.isBlank()) {
          JsonNode echoedNode = sh.get("nonce");
          if (echoedNode == null || !echoedNode.isTextual() || !discoveryNonce.equals(echoedNode.asText())) {
            throw new IOException("SERVER_HELLO missing or mismatched nonce after trusted discovery");
          }
        }
        if (discoveryServerId != null && !discoveryServerId.isBlank()) {
          TlsSupport.verifyPeerCommonName(socket, discoveryServerId);
          JsonNode claimedNode = sh.get("serverId");
          if (claimedNode == null || !claimedNode.isTextual() || !discoveryServerId.equals(claimedNode.asText())) {
            throw new IOException("SERVER_HELLO missing or mismatched serverId after trusted discovery");
          }
        }
        Envelope authEnv = cli.requestEnvelope("AUTH_OPERATOR",
            MAPPER.createObjectNode().put("username", opt.get("user")).put("password", password));
        if (!"AUTH_RESULT".equals(authEnv.type()) && !"ERROR".equals(authEnv.type())) {
          throw new IOException("expected AUTH_RESULT, got " + authEnv.type());
        }
        JsonNode auth = authEnv.payload();
        if (!auth.path("ok").asBoolean()) return refused(out, auth);

        String type = switch (command) {
          case "publish" -> "ALERT_PUBLISH";
          case "cancel" -> "ALERT_CANCEL";
          default -> "ALERT_STATUS";
        };
        JsonNode result = cli.request(type, payload);
        // an unknown alert is answered with an ERROR frame, which has a code but no "ok"
        if (!result.path("ok").asBoolean()) return refused(out, result);
        if (command.equals("status")) return printStatus(out, result);
        out.println("OK " + command + " alertId=" + result.path("alertId").asText()
            + " revision=" + result.path("revision").asInt()
            + (result.has("deliveryCount") ? " deliveries=" + result.path("deliveryCount").asInt() : "")
            + " duplicate=" + result.path("duplicate").asBoolean());
        return 0;
      }
    } catch (IOException | FrameException e) {
      out.println("error: " + e.getMessage());
      out.println("Outcome unknown. Repeating with --request-id " + requestId + " cannot send it twice.");
      return 1;
    }
  }

  private static boolean isHelpRequest(String[] args) {
    if (args == null || args.length == 0) return false;
    if ("-h".equals(args[0]) || "--help".equals(args[0]) || "help".equalsIgnoreCase(args[0])) {
      return true;
    }
    int i = 1;
    if (("cancel".equals(args[0]) || "status".equals(args[0])) && args.length > 1 && !args[1].startsWith("-")) {
      i = 2;
    }
    for (; i < args.length; i++) {
      if ("-h".equals(args[i]) || "--help".equals(args[i])) return true;
      if (args[i].startsWith("--")) i++;
    }
    return false;
  }

  private static String required(Map<String, String> opt, String name) {
    String value = opt.get(name);
    if (value == null || value.isBlank()) throw new IllegalArgumentException("--" + name + " is required");
    return value;
  }

  private static int printStatus(PrintStream out, JsonNode s) {
    out.printf("alert %s rev %d %s%ntargeted %d | received %d | user-acked %d | failed %d%n",
        s.path("alertId").asText(), s.path("revision").asInt(), s.path("state").asText(),
        s.path("targeted").asInt(), s.path("received").asInt(), s.path("userAcked").asInt(),
        s.path("failed").asInt());
    for (JsonNode d : s.path("unconfirmed")) {
      out.printf("  not confirmed: %-18s floor %d zone %-6s %-15s %s, attempts %d%n",
          d.path("deviceCode").asText(), d.path("floorNumber").asInt(), d.path("zoneCode").asText(),
          d.path("state").asText(), d.path("received").asBoolean() ? "received" : "NOT received",
          d.path("attempts").asInt());
    }
    if (s.path("truncated").asBoolean()) out.println("  ... list truncated");
    return 0;
  }

  private static int refused(PrintStream out, JsonNode reply) {
    out.println("REFUSED " + reply.path("code").asText() + " " + reply.path("message").asText());
    return 1;
  }

  /** Sends one frame and returns the payload of the reply correlated to it. */
  private JsonNode request(String type, JsonNode body) throws IOException, FrameException {
    return requestEnvelope(type, body).payload();
  }

  private Envelope requestEnvelope(String type, JsonNode body) throws IOException, FrameException {
    String messageId = UUID.randomUUID().toString();
    codec.writeFrame(socket.getOutputStream(), new Envelope(Protocol.VERSION, type, messageId, null,
        Instant.now().toString(), body));
    long deadline = System.nanoTime() + 15_000_000_000L;
    while (System.nanoTime() < deadline) {
      Envelope reply = codec.readFrame(socket.getInputStream());
      if (messageId.equals(reply.correlationId())) return reply;
    }
    throw new IOException("timeout waiting for correlated reply to " + type);
  }
}
