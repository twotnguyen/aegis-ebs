package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.DeliveryState;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.rmi.AccessException;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.RemoteServer;
import java.rmi.server.ServerNotActiveException;
import java.rmi.server.UID;
import java.rmi.server.UnicastRemoteObject;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Exports {@link EbsStatsService} with its own TLS RMI registry on ONE loopback port
 * ({@code 127.0.0.1}), protected by:
 * <ul>
 *   <li>TLS server/client socket factories ({@link TlsRmiClientSocketFactory});</li>
 *   <li>Strict JEP 290 {@code sun.rmi.registry.registryFilter} on the Registry itself;</li>
 *   <li>Strict {@link #SERVER_FILTER} on exported {@link EbsStatsService} calls;</li>
 *   <li>Optional constant-time bearer token ({@code --rmi-token}).</li>
 * </ul>
 */
final class EbsStatsServer implements EbsStatsService {

  /**
   * Strict JEP 290 deserialization filter installed on the RMI Registry itself
   * ({@code sun.rmi.registry.registryFilter}) BEFORE {@link LocateRegistry#createRegistry}.
   * The registry is read-only for remote callers (only {@code lookup(String)} and {@code list()}
   * are permitted), so remote stub/proxy classes are rejected at the deserialization layer as well.
   */
  static final String REGISTRY_FILTER =
      "maxdepth=5;maxrefs=100;maxarray=100;maxbytes=32768;"
          + "java.lang.String;java.lang.Number;java.lang.Integer;java.lang.Long;"
          + "java.rmi.server.ObjID;java.rmi.server.UID;"
          + "java.rmi.dgc.VMID;java.rmi.dgc.Lease;"
          + "aegis.server.TlsRmiClientSocketFactory;!*";

  static {
    installRegistryFilter();
  }

  static void installRegistryFilter() {
    if (System.getProperty("sun.rmi.registry.registryFilter") == null) {
      System.setProperty("sun.rmi.registry.registryFilter", REGISTRY_FILTER);
    }
  }

  /**
   * Server-side JEP 290 deserialization filter for incoming RMI calls to {@link EbsStatsService}:
   * methods take only primitive {@code int} or optional {@code String} token, so only basic
   * JDK/RMI transport types are permitted and every foreign class is {@code REJECTED}.
   */
  static final ObjectInputFilter SERVER_FILTER = ObjectInputFilter.Config.createFilter(
      "maxdepth=5;maxrefs=100;maxarray=100;maxbytes=65536;"
          + "java.lang.String;java.lang.Number;java.lang.Integer;java.lang.Long;"
          + "java.rmi.server.ObjID;java.rmi.server.UID;java.rmi.dgc.VMID;java.rmi.dgc.Lease;!*");

  /** RegistryImpl_Skel interface hash (standard JRMP registry wire contract). */
  private static final long REGISTRY_INTERFACE_HASH = 4905912898345647071L;

  private static final class TlsLoopbackServerSocketFactory implements RMIServerSocketFactory {
    private final SSLContext sslContext;
    private final boolean requireMtls;

    TlsLoopbackServerSocketFactory(SSLContext sslContext, boolean requireMtls) {
      this.sslContext = sslContext;
      this.requireMtls = requireMtls;
    }

    @Override
    public ServerSocket createServerSocket(int port) throws IOException {
      SSLServerSocket ss = (SSLServerSocket) sslContext.getServerSocketFactory()
          .createServerSocket(port, 50, InetAddress.getLoopbackAddress());
      ss.setNeedClientAuth(requireMtls);
      return new ReadOnlyRegistryServerSocket(ss);
    }

    @Override public boolean equals(Object o) { return o == this; }
    @Override public int hashCode() { return System.identityHashCode(this); }
  }

  /**
   * Wraps the loopback TLS {@link SSLServerSocket} so every accepted connection blocks remote
   * JRMP {@code Registry.bind}/{@code rebind}/{@code unbind} operations before dispatch, keeping
   * the registry strictly read-only for remote callers while in-process registration works normally.
   */
  private static final class ReadOnlyRegistryServerSocket extends ServerSocket {
    private final SSLServerSocket delegate;

    ReadOnlyRegistryServerSocket(SSLServerSocket delegate) throws IOException {
      super();
      this.delegate = delegate;
    }

    @Override public Socket accept() throws IOException {
      return new ReadOnlyRegistrySocket(delegate.accept());
    }
    @Override public void bind(SocketAddress endpoint) throws IOException { delegate.bind(endpoint); }
    @Override public void bind(SocketAddress endpoint, int backlog) throws IOException { delegate.bind(endpoint, backlog); }
    @Override public InetAddress getInetAddress() { return delegate.getInetAddress(); }
    @Override public int getLocalPort() { return delegate.getLocalPort(); }
    @Override public SocketAddress getLocalSocketAddress() { return delegate.getLocalSocketAddress(); }
    @Override public void close() throws IOException { delegate.close(); }
    @Override public boolean isBound() { return delegate.isBound(); }
    @Override public boolean isClosed() { return delegate.isClosed(); }
    @Override public void setSoTimeout(int timeout) throws SocketException { delegate.setSoTimeout(timeout); }
    @Override public int getSoTimeout() throws IOException { return delegate.getSoTimeout(); }
    @Override public void setReuseAddress(boolean on) throws SocketException { delegate.setReuseAddress(on); }
    @Override public boolean getReuseAddress() throws SocketException { return delegate.getReuseAddress(); }
    @Override public void setReceiveBufferSize(int size) throws SocketException { delegate.setReceiveBufferSize(size); }
    @Override public int getReceiveBufferSize() throws SocketException { return delegate.getReceiveBufferSize(); }
  }

  private static final class ReadOnlyRegistrySocket extends Socket {
    private final Socket delegate;
    private volatile InputStream filteredIn;

    ReadOnlyRegistrySocket(Socket delegate) throws IOException {
      super();
      this.delegate = delegate;
    }

    @Override
    public InputStream getInputStream() throws IOException {
      InputStream in = filteredIn;
      if (in == null) {
        synchronized (this) {
          in = filteredIn;
          if (in == null) {
            in = new ReadOnlyRegistryInputStream(delegate.getInputStream(), delegate);
            filteredIn = in;
          }
        }
      }
      return in;
    }

    @Override public OutputStream getOutputStream() throws IOException { return delegate.getOutputStream(); }
    @Override public InetAddress getInetAddress() { return delegate.getInetAddress(); }
    @Override public InetAddress getLocalAddress() { return delegate.getLocalAddress(); }
    @Override public int getPort() { return delegate.getPort(); }
    @Override public int getLocalPort() { return delegate.getLocalPort(); }
    @Override public SocketAddress getRemoteSocketAddress() { return delegate.getRemoteSocketAddress(); }
    @Override public SocketAddress getLocalSocketAddress() { return delegate.getLocalSocketAddress(); }
    @Override public void setTcpNoDelay(boolean on) throws SocketException { delegate.setTcpNoDelay(on); }
    @Override public boolean getTcpNoDelay() throws SocketException { return delegate.getTcpNoDelay(); }
    @Override public void setSoLinger(boolean on, int linger) throws SocketException { delegate.setSoLinger(on, linger); }
    @Override public int getSoLinger() throws SocketException { return delegate.getSoLinger(); }
    @Override public void setSoTimeout(int timeout) throws SocketException { delegate.setSoTimeout(timeout); }
    @Override public int getSoTimeout() throws SocketException { return delegate.getSoTimeout(); }
    @Override public void setSendBufferSize(int size) throws SocketException { delegate.setSendBufferSize(size); }
    @Override public int getSendBufferSize() throws SocketException { return delegate.getSendBufferSize(); }
    @Override public void setReceiveBufferSize(int size) throws SocketException { delegate.setReceiveBufferSize(size); }
    @Override public int getReceiveBufferSize() throws SocketException { return delegate.getReceiveBufferSize(); }
    @Override public void setKeepAlive(boolean on) throws SocketException { delegate.setKeepAlive(on); }
    @Override public boolean getKeepAlive() throws SocketException { return delegate.getKeepAlive(); }
    @Override public void shutdownInput() throws IOException { delegate.shutdownInput(); }
    @Override public void shutdownOutput() throws IOException { delegate.shutdownOutput(); }
    @Override public void close() throws IOException { delegate.close(); }
    @Override public boolean isConnected() { return delegate.isConnected(); }
    @Override public boolean isBound() { return delegate.isBound(); }
    @Override public boolean isClosed() { return delegate.isClosed(); }
    @Override public boolean isInputShutdown() { return delegate.isInputShutdown(); }
    @Override public boolean isOutputShutdown() { return delegate.isOutputShutdown(); }
  }

  /**
   * Zero-buffering JRMP stream observer that rejects remote {@code Registry} mutation calls
   * ({@code bind}=0, {@code rebind}=3, {@code unbind}=4 on {@code ObjID(0)} with the Registry
   * skeleton hash) before argument deserialization or dispatch can occur.
   */
  private static final class ReadOnlyRegistryInputStream extends FilterInputStream {
    private static final int STATE_IDLE = 0;
    private static final int STATE_BLOCK_TAG = 1;
    private static final int STATE_BLOCK_LEN_1 = 2;
    private static final int STATE_BLOCK_LEN_4 = 3;
    private static final int STATE_BLOCK_DATA = 4;
    private static final int[] OOS_MAGIC = {0xAC, 0xED, 0x00, 0x05};

    private final Socket socket;
    private final byte[] headerBuf = new byte[34]; // ObjID (22) + op (4) + hash (8)
    private int state = STATE_IDLE;
    private int magicPos;
    private int headerPos;
    private int lenBytes;
    private int blockRem;

    ReadOnlyRegistryInputStream(InputStream in, Socket socket) {
      super(in);
      this.socket = socket;
    }

    @Override
    public int read() throws IOException {
      int b = in.read();
      if (b >= 0) inspectByte(b);
      return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      int n = in.read(b, off, len);
      if (n > 0) {
        for (int i = 0; i < n; i++) {
          inspectByte(b[off + i] & 0xFF);
        }
      }
      return n;
    }

    private void inspectByte(int b) throws IOException {
      switch (state) {
        case STATE_IDLE -> {
          if (b == OOS_MAGIC[magicPos]) {
            if (++magicPos == OOS_MAGIC.length) {
              magicPos = 0;
              headerPos = 0;
              state = STATE_BLOCK_TAG;
            }
          } else {
            magicPos = (b == OOS_MAGIC[0]) ? 1 : 0;
          }
        }
        case STATE_BLOCK_TAG -> {
          if (b == 0x79) { // TC_RESET: ObjectInputStream silently skips before block data
            // stay in STATE_BLOCK_TAG so TC_RESET cannot evade header inspection
          } else if (b == 0x77) { // TC_BLOCKDATA
            state = STATE_BLOCK_LEN_1;
          } else if (b == 0x7A) { // TC_BLOCKDATALONG
            lenBytes = 0;
            blockRem = 0;
            state = STATE_BLOCK_LEN_4;
          } else {
            state = STATE_IDLE;
            magicPos = (b == OOS_MAGIC[0]) ? 1 : 0;
          }
        }
        case STATE_BLOCK_LEN_1 -> {
          blockRem = b & 0xFF;
          state = (blockRem == 0) ? STATE_BLOCK_TAG : STATE_BLOCK_DATA;
        }
        case STATE_BLOCK_LEN_4 -> {
          blockRem = (blockRem << 8) | (b & 0xFF);
          if (++lenBytes == 4) {
            if (blockRem < 0) {
              state = STATE_IDLE;
              magicPos = 0;
            } else {
              state = (blockRem == 0) ? STATE_BLOCK_TAG : STATE_BLOCK_DATA;
            }
          }
        }
        case STATE_BLOCK_DATA -> {
          headerBuf[headerPos++] = (byte) b;
          blockRem--;
          if (headerPos == headerBuf.length) {
            if (isDisallowedRegistryCall(headerBuf)) {
              rejectMutatingRegistryCall();
            }
            state = STATE_IDLE;
            magicPos = 0;
            headerPos = 0;
          } else if (blockRem == 0) {
            state = STATE_BLOCK_TAG;
          }
        }
        default -> state = STATE_IDLE;
      }
    }

    private static boolean isDisallowedRegistryCall(byte[] h) {
      // ObjID(REGISTRY_ID = 0): 8-byte objNum (0) + 14-byte UID (all 0) = 22 zero bytes
      for (int i = 0; i < 22; i++) {
        if (h[i] != 0) return false; // non-registry target (EbsStatsService or DGC)
      }
      int op = ((h[22] & 0xFF) << 24) | ((h[23] & 0xFF) << 16)
          | ((h[24] & 0xFF) << 8) | (h[25] & 0xFF);
      long hash = 0L;
      for (int i = 26; i < 34; i++) {
        hash = (hash << 8) | (h[i] & 0xFFL);
      }
      // Strict allowlist for ObjID(0): permit ONLY list() (op=1) and lookup(String) (op=2)
      // with RegistryImpl_Skel interface hash; reject bind/rebind/unbind/reflection/unknown ops.
      boolean allowed = hash == REGISTRY_INTERFACE_HASH && (op == 1 || op == 2);
      return !allowed;
    }

    private void rejectMutatingRegistryCall() throws IOException {
      try {
        OutputStream out = socket.getOutputStream();
        out.write(0x51); // JRMP TransportConstants.Return
        ObjectOutputStream oos = new ObjectOutputStream(out);
        oos.writeByte(0x02); // TransportConstants.ExceptionalReturn
        new UID().write(oos);
        oos.writeObject(new AccessException("RMI registry is read-only"));
        oos.flush();
      } catch (IOException ignored) {
        // best-effort exception reply before closing
      } finally {
        try { socket.close(); } catch (IOException ignored) { }
      }
      throw new IOException("RMI registry is read-only");
    }
  }

  private final ServerConfig config;
  private final SessionRegistry sessions;
  private final ServerStore store;
  private final AuditRepo audit;
  private final LongSupplier hintsSent;
  private final AuthRateLimiter tokenLimiter = AuthRateLimiter.defaults();
  private Registry registry;
  private int port;

  EbsStatsServer(ServerConfig config, SessionRegistry sessions, ServerStore store, AuditRepo audit,
                 LongSupplier hintsSent) {
    this.config = config;
    this.sessions = sessions;
    this.store = store;
    this.audit = audit;
    this.hintsSent = hintsSent;
  }

  /** Port 0 = pick a free one. Returns the bound TLS port. */
  int start(int requestedPort) throws Exception {
    installRegistryFilter();
    // the stub tells clients where to connect: must match the loopback bind
    if (System.getProperty("java.rmi.server.hostname") == null) {
      System.setProperty("java.rmi.server.hostname", "127.0.0.1");
    }
    SSLContext ssl = TlsGateway.sslContext(config);
    RMIServerSocketFactory ssf = new TlsLoopbackServerSocketFactory(ssl, config.requireMtls());
    TlsRmiClientSocketFactory csf = new TlsRmiClientSocketFactory();
    port = requestedPort != 0 ? requestedPort : freeLoopbackPort();
    registry = LocateRegistry.createRegistry(port, csf, ssf);
    EbsStatsService stub = (EbsStatsService) UnicastRemoteObject.exportObject(
        this, port, csf, ssf, SERVER_FILTER);
    registry.rebind(NAME, stub);
    return port;
  }

  /** Helper for clients/tests: looks up {@link EbsStatsService} over pinned TLS. */
  static EbsStatsService connect(String host, int port, SSLContext clientSsl) throws Exception {
    TlsRmiClientSocketFactory.setClientContext(clientSsl);
    EbsStatsService stub = (EbsStatsService) LocateRegistry
        .getRegistry(host, port, new TlsRmiClientSocketFactory())
        .lookup(NAME);
    if (!RmiStatsMain.isVerifiedTlsLoopbackStub(stub)) {
      throw new SecurityException("refusing unverified RMI stub (must be loopback TLS)");
    }
    return stub;
  }

  int port() { return port; }

  void stop() {
    try {
      if (registry != null) {
        registry.unbind(NAME);
        UnicastRemoteObject.unexportObject(registry, true);
      }
      UnicastRemoteObject.unexportObject(this, true);
    } catch (NoSuchObjectException ignored) {
      // never exported / already stopped
    } catch (Exception ignored) {
      // shutting down anyway
    }
  }

  private static int freeLoopbackPort() throws IOException {
    try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return s.getLocalPort();
    }
  }

  private void verifyToken(String provided) throws RemoteException {
    String expected = config.rmiToken();
    if (expected == null || expected.isBlank()) return;
    InetAddress clientIp = resolveRmiClientAddress();
    if (!tokenLimiter.allowed(clientIp)) {
      throw new AccessException("RMI authentication rate-limited");
    }
    if (provided == null || !MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.UTF_8),
        provided.getBytes(StandardCharsets.UTF_8))) {
      tokenLimiter.recordFailure(clientIp);
      throw new AccessException("RMI authentication failed: invalid or missing token");
    }
  }

  private static InetAddress resolveRmiClientAddress() {
    try {
      String host = RemoteServer.getClientHost();
      if (host != null && !host.isBlank()) {
        return InetAddress.getByName(host);
      }
    } catch (ServerNotActiveException | IOException ignored) {
      // fall back to loopback
    }
    return InetAddress.getLoopbackAddress();
  }

  @Override
  public Overview overview() throws RemoteException {
    return overview(null);
  }

  @Override
  public Overview overview(String token) throws RemoteException {
    verifyToken(token);
    try {
      return new Overview(config.buildingId(), sessions.onlineDeviceCount(), sessions.size(),
          store.activeAlerts(config.buildingId()).size(), hintsSent.getAsLong());
    } catch (SQLException e) {
      throw new RemoteException("stats query failed"); // no SQL details over the wire
    }
  }

  @Override
  public List<AlertRow> activeAlerts() throws RemoteException {
    return activeAlerts(null);
  }

  @Override
  public List<AlertRow> activeAlerts(String token) throws RemoteException {
    verifyToken(token);
    try {
      Map<String, Map<DeliveryState, Integer>> stats = store.activeAlertStats(config.buildingId());
      List<AlertRow> out = new ArrayList<>();
      for (Alert a : store.activeAlerts(config.buildingId())) {
        Map<String, Integer> states = new LinkedHashMap<>();
        stats.getOrDefault(a.id(), Map.of()).forEach((k, v) -> states.put(k.name(), v));
        out.add(new AlertRow(a.id(), a.category(), String.valueOf(a.priority()), states));
      }
      return out;
    } catch (SQLException e) {
      throw new RemoteException("stats query failed");
    }
  }

  @Override
  public List<AuditRow> recentAudit(int limit) throws RemoteException {
    return recentAudit(limit, null);
  }

  @Override
  public List<AuditRow> recentAudit(int limit, String token) throws RemoteException {
    verifyToken(token);
    try {
      List<AuditRow> out = new ArrayList<>();
      for (AuditEvent e : audit.recent(Math.max(1, Math.min(200, limit)))) {
        out.add(new AuditRow(String.valueOf(e.occurredAt()), e.actorId(), e.action(), e.outcome()));
      }
      return out;
    } catch (SQLException e) {
      throw new RemoteException("audit query failed");
    }
  }
}
