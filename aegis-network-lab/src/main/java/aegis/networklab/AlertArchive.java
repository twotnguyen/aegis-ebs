package aegis.networklab;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Bài 6 (object serialization over TCP): a tiny alert-archive service. The server writes an
 * {@code ArrayList<AlertContent>} with {@link ObjectOutputStream}; the client reads it back with
 * {@link ObjectInputStream} guarded by an {@link ObjectInputFilter} allow-list, so a hostile
 * peer cannot make the client instantiate any other class (deserialization gadget defence).
 *
 * <p>Kept OUT of the production EBSP wire on purpose: the main protocol is length-prefixed JSON,
 * which never executes code paths chosen by the sender.
 */
public final class AlertArchive {

  /** Only the archive's own types (plus String/boxed primitives the JDK needs), bounded size. */
  public static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
      "maxdepth=5;maxrefs=10000;maxbytes=1048576;maxarray=10000;"
          + "java.util.ArrayList;aegis.networklab.AlertContent;java.lang.*;!*");

  private AlertArchive() { }

  /** Serve one snapshot per connection until the socket is closed. Returns the bound port. */
  public static ServerSocket serve(int port, Supplier<List<AlertContent>> snapshot) throws IOException {
    ServerSocket server = new ServerSocket();
    server.setReuseAddress(true);
    server.bind(new InetSocketAddress(port));
    Thread t = new Thread(() -> {
      while (!server.isClosed()) {
        try (Socket s = server.accept();
             ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(s.getOutputStream()))) {
          out.writeObject(new ArrayList<>(snapshot.get()));
          out.flush();
        } catch (IOException e) {
          if (server.isClosed()) return; // close() is how the accept loop stops
        }
      }
    }, "alert-archive");
    t.setDaemon(true);
    t.start();
    return server;
  }

  /** Fetch a snapshot; any class outside the allow-list fails with InvalidClassException. */
  @SuppressWarnings("unchecked")
  public static List<AlertContent> fetch(String host, int port, int timeoutMs) throws IOException {
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress(host, port), timeoutMs);
      s.setSoTimeout(timeoutMs);
      try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(s.getInputStream()))) {
        in.setObjectInputFilter(FILTER);
        Object o = in.readObject();
        if (!(o instanceof ArrayList<?> list)) throw new InvalidClassException("not an archive list");
        for (Object e : list) {
          if (!(e instanceof AlertContent)) throw new InvalidClassException("unexpected element");
        }
        return (List<AlertContent>) list;
      } catch (ClassNotFoundException e) {
        throw new InvalidClassException(e.getMessage());
      }
    }
  }
}
