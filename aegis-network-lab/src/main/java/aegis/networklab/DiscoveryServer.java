package aegis.networklab;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * UDP discovery responder (Bài 7): listens on {@link LabDefaults#DISCOVERY_PORT} (configurable),
 * answers DISCOVER_EBS {nonce,version} with {serverHost,tlsPort,nonce,serverId}, echoing the
 * request nonce verbatim. Malformed datagrams are dropped, never answered. Per-source-IP and
 * global token-bucket rate limiters bound reflection/amplification DoS. The reply itself is
 * advisory — trust is established later over TLS by the client.
 */
public final class DiscoveryServer implements AutoCloseable {

  public static final int DEFAULT_PER_IP_BURST = 10;
  public static final double DEFAULT_PER_IP_REFILL_PER_SEC = 5.0;
  public static final int DEFAULT_GLOBAL_BURST = 100;
  public static final double DEFAULT_GLOBAL_REFILL_PER_SEC = 100.0;
  private static final int MAX_TRACKED_IPS = 1024;

  public record Config(int port, String serverHost, int tlsPort, String serverId) {
    public Config {
      if (port < 0 || port > 65535) throw new IllegalArgumentException("port out of range: " + port);
      if (serverHost == null || serverHost.isBlank()) throw new IllegalArgumentException("blank serverHost");
      if (tlsPort < 1 || tlsPort > 65535) throw new IllegalArgumentException("tlsPort out of range");
      if (serverId == null || serverId.isBlank()) throw new IllegalArgumentException("blank serverId");
    }
  }

  private static final class TokenBucket {
    private final double capacity;
    private final double refillPerNano;
    private double tokens;
    private long lastNanos;

    TokenBucket(int capacity, double refillPerSec, long nowNanos) {
      this.capacity = capacity;
      this.refillPerNano = refillPerSec / 1_000_000_000.0;
      this.tokens = capacity;
      this.lastNanos = nowNanos;
    }

    boolean tryConsume(long nowNanos) {
      long elapsed = Math.max(0L, nowNanos - lastNanos);
      lastNanos = nowNanos;
      tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
      if (tokens >= 1.0) {
        tokens -= 1.0;
        return true;
      }
      return false;
    }
  }

  private final Config cfg;
  private final LabDatagramCodec codec = new LabDatagramCodec();
  private final DatagramSocket socket;
  private final Thread worker;
  private final int perIpBurst;
  private final double perIpRefillPerSec;
  private final TokenBucket globalBucket;
  private final Map<String, TokenBucket> perIpBuckets = new LinkedHashMap<>(64, 0.75f, true) {
    @Override protected boolean removeEldestEntry(Map.Entry<String, TokenBucket> eldest) {
      return size() > MAX_TRACKED_IPS;
    }
  };
  private volatile boolean running = true;
  private final AtomicLong requests = new AtomicLong();
  private final AtomicLong replies = new AtomicLong();
  private final AtomicLong invalidDropped = new AtomicLong();
  private final AtomicLong rateLimited = new AtomicLong();

  public DiscoveryServer(Config cfg) throws SocketException {
    this(cfg, DEFAULT_PER_IP_BURST, DEFAULT_PER_IP_REFILL_PER_SEC,
        DEFAULT_GLOBAL_BURST, DEFAULT_GLOBAL_REFILL_PER_SEC);
  }

  public DiscoveryServer(Config cfg, int perIpBurst, double perIpRefillPerSec,
                         int globalBurst, double globalRefillPerSec) throws SocketException {
    if (perIpBurst < 1 || globalBurst < 1) {
      throw new IllegalArgumentException("rate-limit bursts must be >= 1");
    }
    if (perIpRefillPerSec <= 0 || globalRefillPerSec <= 0) {
      throw new IllegalArgumentException("rate-limit refill rates must be > 0");
    }
    this.cfg = cfg;
    this.perIpBurst = perIpBurst;
    this.perIpRefillPerSec = perIpRefillPerSec;
    this.globalBucket = new TokenBucket(globalBurst, globalRefillPerSec, System.nanoTime());
    this.socket = cfg.port() == 0 ? new DatagramSocket(null) : new DatagramSocket(cfg.port());
    if (cfg.port() == 0) {
      socket.setReuseAddress(true);
      socket.bind(new InetSocketAddress(LabDefaults.SERVER_HOST, 0));
    }
    this.worker = new Thread(this::loop, "lab-discovery-" + socket.getLocalPort());
    this.worker.setDaemon(true);
  }

  public void start() { worker.start(); }

  public int port() { return socket.getLocalPort(); }
  public long requestsReceived() { return requests.get(); }
  public long repliesSent() { return replies.get(); }
  public long invalidDropped() { return invalidDropped.get(); }
  public long rateLimited() { return rateLimited.get(); }

  private boolean allowRequest(InetAddress source) {
    long now = System.nanoTime();
    String ip = source == null ? "unknown" : source.getHostAddress();
    TokenBucket ipBucket = perIpBuckets.computeIfAbsent(
        ip, k -> new TokenBucket(perIpBurst, perIpRefillPerSec, now));
    if (!ipBucket.tryConsume(now)) return false;
    return globalBucket.tryConsume(now);
  }

  private void loop() {
    byte[] buf = new byte[LabDatagramCodec.MAX_DATAGRAM_BYTES];
    DatagramPacket packet = new DatagramPacket(buf, buf.length);
    while (running) {
      try {
        packet.setLength(buf.length);
        socket.receive(packet);
        requests.incrementAndGet();
        if (!allowRequest(packet.getAddress())) {
          rateLimited.incrementAndGet();
          continue;
        }
        byte[] data = new byte[packet.getLength()];
        System.arraycopy(packet.getData(), packet.getOffset(), data, 0, packet.getLength());
        DiscoverRequest req;
        try {
          req = codec.decodeRequest(data);
        } catch (LabCodecException ex) {
          invalidDropped.incrementAndGet();
          continue;
        }
        byte[] reply = codec.encode(new DiscoverResponse(
            cfg.serverHost(), cfg.tlsPort(), req.nonce(), cfg.serverId()));
        socket.send(new DatagramPacket(reply, reply.length, packet.getAddress(), packet.getPort()));
        replies.incrementAndGet();
      } catch (LabCodecException ex) {
        invalidDropped.incrementAndGet(); // cannot even encode a reply for a weird request
      } catch (IOException ex) {
        if (running) {
          // transient receive/send error; keep serving
          try { Thread.sleep(10); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        }
      }
    }
  }

  @Override
  public void close() {
    running = false;
    socket.close(); // unblocks receive()
    try { worker.join(1500); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
  }
}
