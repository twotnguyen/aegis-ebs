package aegis.networklab;

import org.junit.jupiter.api.Test;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** Interface choice for discovery/multicast on multi-homed hosts (PC with VPN adapters). */
class InterfaceSelectionTest {

  @Test
  void loopbackOrUnresolvableTargetKeepsTheOsDefault() {
    assertNull(MulticastSupport.interfaceToward("127.0.0.1"));
    assertNull(MulticastSupport.interfaceToward("localhost"));
    assertNull(MulticastSupport.interfaceToward("no-such-host.invalid"));
  }

  @Test
  void ownLanAddressMapsToTheInterfaceThatOwnsIt() throws Exception {
    for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
      if (!ni.isUp() || ni.isLoopback()) continue;
      for (InetAddress a : Collections.list(ni.getInetAddresses())) {
        if (a instanceof Inet4Address) {
          assertEquals(ni.getName(), MulticastSupport.interfaceToward(a.getHostAddress()));
          return;
        }
      }
    }
    // no non-loopback IPv4 interface on this machine: nothing to check
  }

  @Test
  void publisherAcceptsAnExplicitLanInterface() throws Exception {
    // regression: a dual-stack MulticastSocket threw EINVAL here on Windows (adapter without IPv6)
    for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
      if (!ni.isUp() || ni.isLoopback() || !ni.supportsMulticast()) continue;
      if (Collections.list(ni.getInetAddresses()).stream().noneMatch(a -> a instanceof Inet4Address)) continue;
      MulticastConfig cfg = MulticastConfig.defaults().withInterface(ni.getName());
      try (MulticastHintPublisher p = new MulticastHintPublisher(cfg)) {
        assertEquals(1, p.ttl(), ni.getName());
      }
      return;
    }
  }

  @Test
  void directedBroadcastsCoverEveryIpv4LanAndNeverLoopback() throws Exception {
    var targets = DiscoveryClient.directedBroadcasts();
    assertTrue(targets.stream().noneMatch(InetAddress::isLoopbackAddress), targets.toString());
    assertEquals(targets.size(), targets.stream().distinct().count(), "no duplicate sends");
    for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
      if (!ni.isUp() || ni.isLoopback()) continue;
      for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
        if (ia.getBroadcast() != null) assertTrue(targets.contains(ia.getBroadcast()), ni.getName());
      }
    }
  }
}
