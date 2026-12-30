package aegis.server;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Minimal RFC6455 WebSocket connection (server side, text frames only).
 * Server-&gt;client frames are unmasked; client frames MUST be masked and are
 * unmasked here. Handles ping/pong + close handshake; oversized frames are
 * rejected before allocation.
 *
 * <p>H4 (backend-depth-audit): outbound text frames go through a bounded queue
 * drained by a dedicated virtual writer thread, so {@link #sendText} never blocks
 * the caller. The status-feed broadcast runs on a shared timer pool; a slow or
 * unauthenticated subscriber that stops draining its socket would otherwise block
 * {@code out.write} and stall the whole feed (and pin a timer thread). With the
 * queue, a subscriber that falls behind (queue full) is simply closed and
 * unsubscribed — one slow peer can never head-of-line-block the others.
 */
public final class WsConnection {
  private static final int MAX_FRAME = 1 << 20; // 1 MiB guard
  private static final int OUT_QUEUE_CAP = 256; // bounded outbound backlog per subscriber

  private final Socket socket;
  private final DataInputStream in;
  private final OutputStream out;
  private final Object writeLock = new Object();
  private final LinkedBlockingQueue<String> outQueue = new LinkedBlockingQueue<>(OUT_QUEUE_CAP);
  private final Thread writer;
  private final AtomicBoolean closed = new AtomicBoolean(false);

  public WsConnection(Socket socket) throws IOException {
    this.socket = socket;
    this.in = new DataInputStream(socket.getInputStream());
    this.out = socket.getOutputStream();
    this.writer = Thread.ofVirtual().name("ws-writer").start(this::writeLoop);
  }

  /**
   * Enqueues one text frame for the async writer; non-blocking. Returns false when
   * the peer is gone or the subscriber has fallen behind (queue full) — the caller
   * unsubscribes/closes it. Never blocks the broadcast/timer thread on a slow peer.
   */
  public boolean sendText(String text) {
    if (closed.get()) return false;
    if (!outQueue.offer(text)) {
      // Slow subscriber: backlog full. Drop it instead of blocking the feed (H4).
      close();
      return false;
    }
    return true;
  }

  /** Drains the outbound queue on a dedicated thread; blocking writes live here only. */
  private void writeLoop() {
    try {
      while (!closed.get()) {
        String text = outQueue.take();
        if (!writeFrame(text)) return;
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt(); // close() interrupted us
    }
  }

  /** Writes one unmasked text frame (blocking); false when the peer is gone. */
  private boolean writeFrame(String text) {
    try {
      synchronized (writeLock) {
        if (closed.get()) return false;
        writeRawTextFrame(text);
        out.flush();
      }
      return true;
    } catch (IOException e) {
      close();
      return false;
    }
  }

  private void writeRawTextFrame(String text) throws IOException {
    byte[] payload = text.getBytes(StandardCharsets.UTF_8);
    out.write(0x81); // FIN + text opcode
    if (payload.length < 126) {
      out.write(payload.length);
    } else if (payload.length < 65536) {
      out.write(126);
      out.write((payload.length >>> 8) & 0xFF);
      out.write(payload.length & 0xFF);
    } else {
      out.write(127);
      for (int i = 7; i >= 0; i--) out.write((int) ((long) payload.length >>> (8 * i)) & 0xFF);
    }
    out.write(payload);
  }

  /**
   * Sends one final text frame followed by an RFC6455 Close frame and shuts down the socket.
   * Ensures terminal messages (e.g. {@code DISCONNECTED} / {@code AUTH_FAILED}) are flushed
   * to the peer before closing instead of being dropped in the async writer queue.
   */
  public void closeWithText(String text) {
    if (!closed.compareAndSet(false, true)) return;
    writer.interrupt();
    try {
      synchronized (writeLock) {
        if (text != null) {
          writeRawTextFrame(text);
        }
        out.write(0x88);
        out.write(0);
        out.flush();
        try { socket.shutdownOutput(); } catch (IOException ignored) { }
      }
    } catch (IOException ignored) {
      // peer already gone
    } finally {
      try { socket.close(); } catch (IOException ignored) { }
    }
  }

  private static final int MAX_CONTROL_PAYLOAD = 125; // RFC 6455 §5.5

  private void sendPong(byte[] payload) {
    if (payload == null || payload.length > MAX_CONTROL_PAYLOAD) {
      sendClose(1002);
      close();
      return;
    }
    try {
      synchronized (writeLock) {
        if (closed.get()) return;
        out.write(0x8A); // FIN + pong
        out.write(payload.length); // guaranteed <= 125 per RFC 6455 §5.5
        out.write(payload);
        out.flush();
      }
    } catch (IOException e) {
      close();
    }
  }

  private void sendClose() {
    try {
      synchronized (writeLock) {
        if (closed.get()) return;
        out.write(0x88);
        out.write(0);
        out.flush();
      }
    } catch (IOException ignored) {
      // peer already gone
    }
  }

  private void sendClose(int statusCode) {
    try {
      synchronized (writeLock) {
        if (closed.get()) return;
        out.write(0x88);
        out.write(2);
        out.write((statusCode >>> 8) & 0xFF);
        out.write(statusCode & 0xFF);
        out.flush();
        try { socket.shutdownOutput(); } catch (IOException ignored) { }
      }
    } catch (IOException ignored) {
      // peer already gone
    }
  }

  /** Maximum permitted payload bytes for the first-frame {@code AUTH} message on {@code /device}. */
  static final int MAX_AUTH_FRAME_BYTES = 8 * 1024;

  /**
   * Reads a single text frame within {@code timeoutMs} (used for first-frame {@code AUTH}
   * on {@code /device}). Answers pings automatically; returns null on timeout, close, or error.
   */
  public String readTextFrame(int timeoutMs) {
    return readTextFrame(timeoutMs, MAX_FRAME);
  }

  /**
   * Reads a single text frame enforcing both an absolute monotonic wall-clock deadline
   * ({@link DeadlineInputStream}, blocking byte-drip slowloris) and a strict {@code maxBytes}
   * ceiling checked BEFORE allocating the payload buffer.
   */
  public String readTextFrame(int timeoutMs, int maxBytes) {
    int limit = Math.max(1, Math.min(maxBytes, MAX_FRAME));
    try {
      DataInputStream authIn = new DataInputStream(
          new DeadlineInputStream(socket, socket.getInputStream(), Math.max(50, timeoutMs)));
      while (!closed.get()) {
        int b0 = authIn.read();
        if (b0 < 0) return null;
        int b1 = authIn.read();
        if (b1 < 0) return null;
        boolean fin = (b0 & 0x80) != 0;
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) {
          len = authIn.readUnsignedShort();
        } else if (len == 127) {
          len = authIn.readLong();
        }
        boolean isControl = (opcode & 0x08) != 0;
        if (isControl && (len < 0 || len > MAX_CONTROL_PAYLOAD || !fin)) {
          sendClose(1002);
          return null;
        }
        if (len < 0 || len > limit) {
          sendClose(1009);
          return null;
        }
        byte[] mask = new byte[4];
        if (masked) authIn.readFully(mask);
        byte[] payload = new byte[(int) len];
        authIn.readFully(payload);
        if (masked) {
          for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        }
        switch (opcode) {
          case 0x8 -> { sendClose(); return null; }
          case 0x9 -> sendPong(payload);
          case 0xA -> { /* ignore pong */ }
          case 0x1 -> {
            socket.setSoTimeout(0);
            return new String(payload, StandardCharsets.UTF_8);
          }
          default -> { return null; }
        }
      }
      return null;
    } catch (SocketTimeoutException e) {
      return null;
    } catch (IOException e) {
      return null;
    }
  }

  /**
   * Blocking read loop. Returns when the peer closes or the link breaks.
   * Text frames from the client are ignored except "resync" (contract: the
   * server snapshots again after a resync request).
   */
  public void readLoop(java.util.function.Consumer<String> onText) {
    try {
      while (!closed.get()) {
        int b0 = in.read();
        if (b0 < 0) return;
        int b1 = in.read();
        if (b1 < 0) return;
        boolean fin = (b0 & 0x80) != 0;
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) {
          len = in.readUnsignedShort();
        } else if (len == 127) {
          len = in.readLong();
        }
        // RFC 6455 §5.5: all control frames (0x8..0xF) MUST have payload 0..125 bytes and FIN=1.
        boolean isControl = (opcode & 0x08) != 0;
        if (isControl && (len < 0 || len > MAX_CONTROL_PAYLOAD || !fin)) {
          sendClose(1002);
          close();
          return;
        }
        if (len < 0 || len > MAX_FRAME) {
          close();
          return;
        }
        byte[] mask = new byte[4];
        if (masked) in.readFully(mask);
        byte[] payload = new byte[(int) len];
        in.readFully(payload);
        if (masked) {
          for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        }
        switch (opcode) {
          case 0x8 -> { sendClose(); return; }        // close
          case 0x9 -> sendPong(payload);              // ping
          case 0xA -> { /* pong: ignore */ }
          case 0x1 -> {                               // text
            String text = new String(payload, StandardCharsets.UTF_8);
            if (onText != null) onText.accept(text);
          }
          default -> { /* binary/continuation unsupported: ignore */ }
        }
      }
    } catch (IOException e) {
      // peer vanished; fall through to close
    } finally {
      close();
    }
  }

  public void close() {
    if (!closed.compareAndSet(false, true)) return;
    writer.interrupt(); // wake the writer if parked on outQueue.take()
    try {
      socket.close(); // also unblocks a writer parked on out.write
    } catch (IOException ignored) {
      // already broken
    }
  }

  public boolean isClosed() { return closed.get(); }
}
