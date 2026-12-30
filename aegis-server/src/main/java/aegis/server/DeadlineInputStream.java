package aegis.server;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * InputStream wrapper enforcing an absolute monotonic wall-clock deadline across
 * multiple socket reads so a slowloris peer dripping 1 byte per interval cannot
 * keep resetting per-read {@code SO_TIMEOUT} indefinitely.
 */
final class DeadlineInputStream extends FilterInputStream {
  private final Socket socket;
  private final long deadlineNanos;
  private final int maxTimeoutMs;

  DeadlineInputStream(Socket socket, InputStream in, long deadlineMs) {
    super(in);
    this.socket = socket;
    long clamped = Math.max(1L, deadlineMs);
    this.deadlineNanos = System.nanoTime() + clamped * 1_000_000L;
    this.maxTimeoutMs = (int) Math.min(Integer.MAX_VALUE, clamped);
  }

  private void armRemainingTimeout() throws IOException {
    long remNanos = deadlineNanos - System.nanoTime();
    if (remNanos <= 0L) {
      throw new SocketTimeoutException("absolute handshake/pre-auth deadline exceeded");
    }
    int remMs = (int) Math.min(maxTimeoutMs, Math.max(1L, (remNanos + 999_999L) / 1_000_000L));
    socket.setSoTimeout(remMs);
  }

  @Override
  public int read() throws IOException {
    armRemainingTimeout();
    return in.read();
  }

  @Override
  public int read(byte[] b, int off, int len) throws IOException {
    armRemainingTimeout();
    return in.read(b, off, len);
  }
}
