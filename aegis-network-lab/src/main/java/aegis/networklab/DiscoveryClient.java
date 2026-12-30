package aegis.networklab;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * Discovery client. TWO-STAGE trust model (docs/design/PROTOCOL.md line 11):
 * <ol>
 *   <li>{@link #discoverUntrusted()} — UDP exchange; the nonce echo proves the reply belongs to
 *       this exchange (blocks blind replay/spoof of a <em>different</em> exchange), but UDP is
 *       unauthenticated: the result is only a pointer, never trusted content.</li>
 *   <li>{@link #discoverTrusted(SSLContext)} — additionally opens TLS to the advertised endpoint
 *       against a PINNED trust store, requires the certificate CN to equal the advertised
 *       serverId, and performs an EBSP HELLO/SERVER_HELLO over TLS carrying the SAME nonce
 *       (binds the UDP discovery to this authenticated session). Only then is a
 *       {@link TrustedServer} returned. Any failure → {@link DiscoveryRejectedException}.</li>
 * </ol>
 */
public final class DiscoveryClient {

  public record Config(String host, int port, int timeoutMillis, String expectedServerId) {
    public Config {
      if (host == null || host.isBlank()) throw new IllegalArgumentException("blank host");
      if (port < 1 || port > 65535) throw new IllegalArgumentException("port out of range");
      if (timeoutMillis < 1) throw new IllegalArgumentException("timeout must be >= 1ms");
    }
    public static Config defaults() {
      return new Config(LabDefaults.SERVER_HOST, LabDefaults.DISCOVERY_PORT, 2000, null);
    }
  }

  /** Stage-1 result: UNTRUSTED pointer from UDP. Do not fetch/display based on this alone. */
  public record UntrustedEndpoint(String serverHost, int tlsPort, String nonce, String serverId) {}

  /** Stage-2 result: TLS-authenticated endpoint (pinned cert, CN==serverId, nonce echoed). */
  public record TrustedServer(String serverHost, int tlsPort, String serverId, String nonce) {}

  static final int RESEND_MILLIS = 500;

  private final Config cfg;
  private final LabDatagramCodec codec = new LabDatagramCodec();
  private final SecureRandom random = new SecureRandom();

  public DiscoveryClient(Config cfg) { this.cfg = cfg; }

  public String newNonce() {
    byte[] b = new byte[16];
    random.nextBytes(b);
    return HexFormat.of().formatHex(b);
  }

  public UntrustedEndpoint discoverUntrusted() throws IOException, DiscoveryRejectedException {
    return discoverUntrusted(newNonce());
  }

  /** Nonce-injecting variant (tests/replay demos). */
  public UntrustedEndpoint discoverUntrusted(String nonce) throws IOException, DiscoveryRejectedException {
    byte[] req;
    try {
      req = codec.encode(new DiscoverRequest(nonce, aegis.protocol.Protocol.VERSION));
    } catch (LabCodecException ex) {
      throw new DiscoveryRejectedException("cannot build DISCOVER_EBS", ex);
    }
    try (DatagramSocket socket = new DatagramSocket()) {
      InetAddress addr = InetAddress.getByName(cfg.host());
      sendRequest(socket, req, addr);
      long deadline = System.nanoTime() + cfg.timeoutMillis() * 1_000_000L;
      // UDP broadcast has no retransmission (and Wi-Fi drops broadcasts): resend the SAME request
      // every RESEND_MILLIS until the deadline, like DHCP, so one lost datagram is not a failure.
      long nextResend = System.nanoTime() + RESEND_MILLIS * 1_000_000L;
      byte[] buf = new byte[LabDatagramCodec.MAX_DATAGRAM_BYTES];
      String lastRejection = null;
      while (true) {
        long now = System.nanoTime();
        long remainMs = (deadline - now) / 1_000_000L;
        if (remainMs <= 0) {
          if (lastRejection != null) throw new DiscoveryRejectedException(lastRejection);
          throw new DiscoveryRejectedException("no DISCOVER_EBS reply within " + cfg.timeoutMillis() + "ms");
        }
        if (now >= nextResend) {
          sendRequest(socket, req, addr);
          nextResend = now + RESEND_MILLIS * 1_000_000L;
        }
        long waitMs = Math.min(remainMs, Math.max(1, (nextResend - now) / 1_000_000L));
        socket.setSoTimeout((int) Math.max(1, waitMs));
        DatagramPacket packet = new DatagramPacket(buf, buf.length);
        try {
          socket.receive(packet);
        } catch (SocketTimeoutException ex) {
          continue; // resend or give up at the top of the loop
        }
        byte[] data = new byte[packet.getLength()];
        System.arraycopy(packet.getData(), packet.getOffset(), data, 0, packet.getLength());
        DiscoverResponse resp;
        try {
          resp = codec.decodeResponse(data);
        } catch (LabCodecException ex) {
          continue; // ignore garbage / unrelated datagrams until deadline
        }
        if (!nonce.equals(resp.nonce())) {
          lastRejection = "nonce echo mismatch: sent " + nonce + ", got " + resp.nonce()
              + " — possible spoof/replay, reply rejected";
          continue; // discard spoofed packet and keep listening for the legitimate server
        }
        if (cfg.expectedServerId() != null && !cfg.expectedServerId().equals(resp.serverId())) {
          lastRejection = "serverId " + resp.serverId() + " != expected " + cfg.expectedServerId();
          continue;
        }
        if (!isAllowedTargetHost(resp.serverHost())) {
          lastRejection = "disallowed target serverHost: " + resp.serverHost();
          continue;
        }
        return new UntrustedEndpoint(resp.serverHost(), resp.tlsPort(), resp.nonce(), resp.serverId());
      }
    }
  }

  /** Reject unspecified (0.0.0.0 / ::) and multicast target addresses before dialing. */
  static boolean isAllowedTargetHost(String host) {
    if (host == null || host.isBlank()) return false;
    try {
      InetAddress resolved = InetAddress.getByName(host);
      return !resolved.isAnyLocalAddress() && !resolved.isMulticastAddress();
    } catch (IOException ex) {
      return false;
    }
  }

  private void sendRequest(DatagramSocket socket, byte[] req, InetAddress addr) throws IOException {
    socket.send(new DatagramPacket(req, req.length, addr, cfg.port()));
    // Windows sends 255.255.255.255 out of ONE interface (lowest metric, often a VPN adapter):
    // also hit every LAN's directed broadcast so the server's subnet always gets the request.
    if (addr.getHostAddress().equals("255.255.255.255")) {
      for (InetAddress b : directedBroadcasts()) {
        try {
          socket.send(new DatagramPacket(req, req.length, b, cfg.port()));
        } catch (IOException ignore) {
          // one unreachable adapter must not stop discovery on the others
        }
      }
    }
  }

  /** Directed broadcast (e.g. 192.168.1.255) of every up, non-loopback IPv4 interface. */
  static List<InetAddress> directedBroadcasts() {
    List<InetAddress> out = new ArrayList<>();
    try {
      for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        if (!ni.isUp() || ni.isLoopback()) continue;
        for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
          InetAddress b = ia.getBroadcast();
          if (b != null && !out.contains(b)) out.add(b);
        }
      }
    } catch (IOException e) {
      // no interface list: the limited broadcast already went out
    }
    return out;
  }

  /**
   * Full trust gate: UDP discovery + pinned-TLS handshake + CN==serverId + HELLO nonce echo.
   * The returned endpoint is the ONLY sanctioned basis for fetching alert content.
   * Resilient to LAN UDP spoofing: rejected replies and TLS-failed candidates are deduplicated
   * and skipped until the discovery deadline so a legitimate responder can still win.
   */
  public TrustedServer discoverTrusted(SSLContext pinnedTls) throws IOException, DiscoveryRejectedException {
    String nonce = newNonce();
    byte[] req;
    try {
      req = codec.encode(new DiscoverRequest(nonce, aegis.protocol.Protocol.VERSION));
    } catch (LabCodecException ex) {
      throw new DiscoveryRejectedException("cannot build DISCOVER_EBS", ex);
    }
    try (DatagramSocket socket = new DatagramSocket()) {
      InetAddress addr = InetAddress.getByName(cfg.host());
      sendRequest(socket, req, addr);
      long deadline = System.nanoTime() + cfg.timeoutMillis() * 1_000_000L;
      long nextResend = System.nanoTime() + RESEND_MILLIS * 1_000_000L;
      byte[] buf = new byte[LabDatagramCodec.MAX_DATAGRAM_BYTES];
      Set<String> failedEndpoints = new HashSet<>();
      DiscoveryRejectedException lastRejection = null;
      while (true) {
        long now = System.nanoTime();
        long remainMs = (deadline - now) / 1_000_000L;
        if (remainMs <= 0) {
          if (lastRejection != null) throw lastRejection;
          throw new DiscoveryRejectedException("no DISCOVER_EBS reply within " + cfg.timeoutMillis() + "ms");
        }
        if (now >= nextResend) {
          sendRequest(socket, req, addr);
          nextResend = now + RESEND_MILLIS * 1_000_000L;
        }
        long waitMs = Math.min(remainMs, Math.max(1, (nextResend - now) / 1_000_000L));
        socket.setSoTimeout((int) Math.max(1, waitMs));
        DatagramPacket packet = new DatagramPacket(buf, buf.length);
        try {
          socket.receive(packet);
        } catch (SocketTimeoutException ex) {
          continue;
        }
        byte[] data = new byte[packet.getLength()];
        System.arraycopy(packet.getData(), packet.getOffset(), data, 0, packet.getLength());
        DiscoverResponse resp;
        try {
          resp = codec.decodeResponse(data);
        } catch (LabCodecException ex) {
          continue;
        }
        if (!nonce.equals(resp.nonce())) {
          lastRejection = new DiscoveryRejectedException(
              "nonce echo mismatch: sent " + nonce + ", got " + resp.nonce()
                  + " — possible spoof/replay, reply rejected");
          continue;
        }
        if (cfg.expectedServerId() != null && !cfg.expectedServerId().equals(resp.serverId())) {
          lastRejection = new DiscoveryRejectedException(
              "serverId " + resp.serverId() + " != expected " + cfg.expectedServerId());
          continue;
        }
        if (!isAllowedTargetHost(resp.serverHost())) {
          lastRejection = new DiscoveryRejectedException(
              "disallowed target serverHost: " + resp.serverHost());
          continue;
        }
        String endpointKey = resp.serverHost() + ":" + resp.tlsPort() + ":" + resp.serverId();
        if (!failedEndpoints.add(endpointKey)) {
          continue; // already rejected this (host, port, serverId) candidate
        }
        int tlsTimeoutMs = (int) Math.min(5000L, Math.max(500L, (deadline - System.nanoTime()) / 1_000_000L));
        try (LabTlsClient client = LabTlsClient.connectVerified(
            resp.serverHost(), resp.tlsPort(), pinnedTls, resp.serverId(), nonce, tlsTimeoutMs)) {
          return new TrustedServer(resp.serverHost(), resp.tlsPort(), client.serverId(), nonce);
        } catch (DiscoveryRejectedException dre) {
          lastRejection = dre;
        } catch (LabCodecException | aegis.protocol.FrameException ex) {
          lastRejection = new DiscoveryRejectedException(
              "TLS verification handshake failed: " + ex.getMessage(), ex);
        } catch (IOException ex) {
          lastRejection = new DiscoveryRejectedException(
              "cannot establish pinned TLS to " + resp.serverHost() + ":" + resp.tlsPort()
                  + ": " + ex.getMessage(), ex);
        }
      }
    }
  }
}
