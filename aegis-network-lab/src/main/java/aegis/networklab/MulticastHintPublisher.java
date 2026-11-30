package aegis.networklab;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.StandardProtocolFamily;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Real multicast publisher (Bài 8.3.1): datagram socket → TTL/interface options → send ALERT_HINT
 * datagrams to group:port. A sender needs no group membership (only receivers join). ONE datagram
 * per hint regardless of subscriber count — replication happens in the network (Hình 8.1), not at
 * the source.
 *
 * <p>Uses a {@link DatagramChannel} of the group's own address family instead of a dual-stack
 * {@code MulticastSocket}: Windows rejects {@code IP_MULTICAST_IF} (EINVAL) on a dual-stack socket
 * when the chosen adapter has IPv6 disabled, which would force hints onto the default adapter.
 */
public final class MulticastHintPublisher implements HintPublisher {

  private final LabDatagramCodec codec = new LabDatagramCodec();
  private final DatagramChannel channel;
  private final InetSocketAddress target;
  private final AtomicLong packets = new AtomicLong();
  private final AtomicLong bytes = new AtomicLong();

  public MulticastHintPublisher(MulticastConfig cfg) throws IOException {
    InetAddress group = cfg.groupAddress();
    NetworkInterface ni = cfg.resolveInterface();
    this.target = new InetSocketAddress(group, cfg.port());
    this.channel = DatagramChannel.open(
        group instanceof Inet6Address ? StandardProtocolFamily.INET6 : StandardProtocolFamily.INET);
    boolean ok = false;
    try {
      channel.bind(new InetSocketAddress(0));
      channel.setOption(StandardSocketOptions.IP_MULTICAST_LOOP, cfg.loop());
      channel.setOption(StandardSocketOptions.IP_MULTICAST_TTL, cfg.ttl());
      if (ni != null) channel.setOption(StandardSocketOptions.IP_MULTICAST_IF, ni);
      ok = true;
    } finally {
      if (!ok) channel.close();
    }
  }

  public int ttl() throws IOException { return channel.getOption(StandardSocketOptions.IP_MULTICAST_TTL); }

  @Override
  public void publish(AlertHint hint) throws IOException, LabCodecException {
    byte[] data = codec.encode(hint);
    channel.send(ByteBuffer.wrap(data), target);
    packets.incrementAndGet();
    bytes.addAndGet(data.length);
  }

  @Override public long packetsSent() { return packets.get(); }
  @Override public long bytesSent() { return bytes.get(); }

  @Override
  public void close() {
    try { channel.close(); } catch (IOException ignore) { }
  }
}
