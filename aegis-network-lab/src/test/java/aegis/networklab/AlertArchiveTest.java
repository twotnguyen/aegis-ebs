package aegis.networklab;

import org.junit.jupiter.api.Test;

import java.io.BufferedOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AlertArchiveTest {

  @Test
  void snapshotRoundTripsOverTcp() throws Exception {
    List<AlertContent> data = List.of(
        new AlertContent("A1", 1, "SIMULATION fire", "Leave by stair B", "CRITICAL", "2026-12-01T00:00:00Z"),
        new AlertContent("A2", 3, "SIMULATION gas", "Floor 5 only", "WARNING", "2026-12-01T00:01:00Z"));
    try (ServerSocket server = AlertArchive.serve(0, () -> data)) {
      assertEquals(data, AlertArchive.fetch("127.0.0.1", server.getLocalPort(), 3000));
    }
  }

  @Test
  void classOutsideAllowListIsRejected() throws Exception {
    try (ServerSocket hostile = new ServerSocket(0)) {
      Thread t = new Thread(() -> {
        try (Socket s = hostile.accept();
             ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(s.getOutputStream()))) {
          ArrayList<Object> evil = new ArrayList<>();
          evil.add(new HashMap<String, String>()); // stand-in for a gadget class
          out.writeObject(evil);
          out.flush();
        } catch (Exception ignored) { }
      });
      t.start();
      assertThrows(InvalidClassException.class,
          () -> AlertArchive.fetch("127.0.0.1", hostile.getLocalPort(), 3000));
      t.join(3000);
    }
  }
}
