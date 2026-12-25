package aegis.networklab;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** Writes the fanout comparison report as JSON (machine-readable) + Markdown (human-readable). */
public final class BenchmarkReport {

  public record ReportPaths(Path json, Path markdown) {}

  private BenchmarkReport() {}

  public static ReportPaths write(FanoutBenchmark.Result result, Path dir) throws IOException {
    Files.createDirectories(dir);
    Path json = dir.resolve("fanout-report.json");
    Path md = dir.resolve("fanout-report.md");
    Files.writeString(json, toJson(result), StandardCharsets.UTF_8);
    Files.writeString(md, toMarkdown(result), StandardCharsets.UTF_8);
    return new ReportPaths(json, md);
  }

  public static String toJson(FanoutBenchmark.Result result) throws IOException {
    return new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(result);
  }

  public static String toMarkdown(FanoutBenchmark.Result r) {
    StringBuilder sb = new StringBuilder();
    sb.append("# AEGIS network lab — TCP fanout vs multicast vs unicast fallback\n\n");
    sb.append("- Generated: ").append(r.generatedAt()).append('\n');
    sb.append("- Environment: ").append(r.environment()).append('\n');
    sb.append("- Config: subscribers=").append(r.config().subscribers())
        .append(", messages=").append(r.config().messages())
        .append(", TCP payload≈").append(r.config().payloadBytes()).append(" bytes")
        .append(String.format(Locale.ROOT, ", targetRatio=%.2f", r.config().targetRatio()))
        .append(", group=").append(r.config().mcast().group())
        .append(":").append(r.config().mcast().port())
        .append(", ttl=").append(r.config().mcast().ttl())
        .append(", iface=").append(r.config().mcast().interfaceName() == null ? "default" : r.config().mcast().interfaceName())
        .append('\n');
    sb.append("- Multicast probe: ").append(r.probe().available() ? "AVAILABLE" : "UNAVAILABLE")
        .append(" — ").append(r.probe().detail()).append("\n\n");
    sb.append("| Mode | Pub packets (source-link copies) | Pub bytes | Recv copies (all subs) | Recv bytes | Latency avg µs | p50 µs | p95 µs | max µs | Fanout wall ms |\n");
    sb.append("|---|---|---|---|---|---|---|---|---|---|\n");
    for (FanoutBenchmark.ModeResult m : r.modes()) {
      sb.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %d | %.1f | %.1f | %.1f | %.1f | %d |%n",
          m.mode(), m.publisherPackets(), m.publisherBytes(), m.receivedCopies(), m.receivedBytes(),
          m.latencyAvgNanos() / 1000.0, m.latencyP50Nanos() / 1000.0,
          m.latencyP95Nanos() / 1000.0, m.latencyMaxNanos() / 1000.0, m.fanoutWallMillis()));
    }
    sb.append('\n');
    FanoutBenchmark.ModeResult tcp = find(r.modes(), FanoutBenchmark.MODE_TCP);
    FanoutBenchmark.ModeResult tcpScoped = find(r.modes(), FanoutBenchmark.MODE_TCP_SCOPED);
    FanoutBenchmark.ModeResult mc = find(r.modes(), FanoutBenchmark.MODE_MCAST);
    FanoutBenchmark.ModeResult uc = find(r.modes(), FanoutBenchmark.MODE_UNICAST);
    if (tcp != null && mc != null && tcp.publisherPackets() > 0) {
      double pktSaved = 100.0 * (tcp.publisherPackets() - mc.publisherPackets()) / tcp.publisherPackets();
      double byteSaved = tcp.publisherBytes() == 0 ? 0
          : 100.0 * (tcp.publisherBytes() - mc.publisherBytes()) / tcp.publisherBytes();
      sb.append(String.format(Locale.ROOT,
          "**Multicast vs TCP fanout:** source-link application writes −%.1f%% (%d → %d), source-link application bytes −%.1f%%. ",
          pktSaved, tcp.publisherPackets(), mc.publisherPackets(), byteSaved));
      sb.append("These are publisher-level writes/datagrams on loopback, not packet captures; "
          + "hints carry only advisory metadata and exclude the TLS content fetch.\n");
      if (mc.latencyAvgNanos() > 0)
        sb.append(String.format(Locale.ROOT, "Avg hint latency %.1f µs vs TCP full-content %.1f µs (%.2f×).%n",
            mc.latencyAvgNanos() / 1000.0, tcp.latencyAvgNanos() / 1000.0,
            (double) tcp.latencyAvgNanos() / mc.latencyAvgNanos()));
      else sb.append('\n');
    }
    if (tcp != null && uc != null)
      sb.append(String.format(Locale.ROOT,
          "**Unicast UDP fallback vs TCP fanout:** same %d source-link copies, avg latency %.1f µs vs %.1f µs.%n",
          uc.publisherPackets(), uc.latencyAvgNanos() / 1000.0, tcp.latencyAvgNanos() / 1000.0));
    FanoutBenchmark.ModeResult mp = find(r.modes(), FanoutBenchmark.MODE_MCAST_PULL);
    if (mp != null) {
      int n = r.config().subscribers();
      int m = r.config().messages();
      int inScope = FanoutBenchmark.inScopeCount(r.config());
      int outOfScope = n - inScope;
      if (r.config().targetRatio() < 1.0 && tcpScoped != null && tcpScoped.publisherPackets() > 0) {
        double scopedPktDelta = 100.0 * (mp.publisherPackets() - tcpScoped.publisherPackets())
            / tcpScoped.publisherPackets();
        double scopedByteDelta = tcpScoped.publisherBytes() == 0 ? 0
            : 100.0 * (mp.publisherBytes() - tcpScoped.publisherBytes()) / tcpScoped.publisherBytes();
        sb.append(String.format(Locale.ROOT,
            "**End-to-end Scoped Multicast Hint + Pinned TLS Pull vs same-scope `TCP_SCOPED_FANOUT` "
                + "(targetRatio=%.2f, inScope=%d/%d, %d vs %d deliveries — apples-to-apples):** "
                + "total server-link frames %+.1f%% (%d → %d), total server-link bytes %+.1f%% (%d → %d), "
                + "avg end-to-end latency %.1f µs vs same-scope TCP %.1f µs. "
                + "(Honest TLS SYNC pull overhead for equivalent deliveries: Ed25519-signed UDP hints + "
                + "2-way pinned TLS `SYNC_REQUEST`/`SYNC_RESULT` per in-scope subscriber.)%n",
            r.config().targetRatio(), inScope, n, mp.receivedCopies(), tcpScoped.receivedCopies(),
            scopedPktDelta, tcpScoped.publisherPackets(), mp.publisherPackets(),
            scopedByteDelta, tcpScoped.publisherBytes(), mp.publisherBytes(),
            mp.latencyAvgNanos() / 1000.0, tcpScoped.latencyAvgNanos() / 1000.0));

        long hintPkts = r.probe().available() ? m : (long) n * m;
        long unscopedPullPkts = hintPkts + 2L * n * m;
        long avoidedSyncFrames = 2L * outOfScope * m;
        double vsUnscopedPullPktDelta = unscopedPullPkts == 0 ? 0
            : 100.0 * (mp.publisherPackets() - unscopedPullPkts) / unscopedPullPkts;
        sb.append(String.format(Locale.ROOT,
            "**Scoping benefit vs unscoped `full100` pull & unscoped full-building `TCP_FANOUT`:** "
                + "scoped hints avoid out-of-scope SYNC storms — **0 TLS fetches** from the %d/%d out-of-scope "
                + "devices (%d fewer TLS SYNC frames: %+.1f%% vs unscoped `targetRatio=1.00` pull's %d → %d frames). ",
            outOfScope, n, avoidedSyncFrames, vsUnscopedPullPktDelta, unscopedPullPkts, mp.publisherPackets()));
        if (tcp != null) {
          sb.append(String.format(Locale.ROOT,
              "By contrast, unscoped full-building `TCP_FANOUT` delivers to all %d/%d subscribers "
                  + "(%d deliveries, %d frames, %d B) vs %d scoped deliveries (%d frames, %d B) — "
                  + "different recipient counts, so comparing those raw totals is NOT an apples-to-apples "
                  + "transport savings claim.%n",
              n, n, tcp.receivedCopies(), tcp.publisherPackets(), tcp.publisherBytes(),
              mp.receivedCopies(), mp.publisherPackets(), mp.publisherBytes()));
        } else {
          sb.append('\n');
        }
      } else if (tcp != null && tcp.publisherPackets() > 0) {
        double pktDelta = 100.0 * (mp.publisherPackets() - tcp.publisherPackets()) / tcp.publisherPackets();
        double byteDelta = tcp.publisherBytes() == 0 ? 0
            : 100.0 * (mp.publisherBytes() - tcp.publisherBytes()) / tcp.publisherBytes();
        sb.append(String.format(Locale.ROOT,
            "**End-to-end Multicast Hint + Pinned TLS Pull vs full-building `TCP_FANOUT` "
                + "(targetRatio=%.2f, inScope=%d/%d, %d vs %d deliveries — apples-to-apples):** "
                + "total server-link frames %+.1f%% (%d → %d), total server-link bytes %+.1f%% (%d → %d), "
                + "avg end-to-end latency %.1f µs vs TCP %.1f µs.%n",
            r.config().targetRatio(), inScope, n, mp.receivedCopies(), tcp.receivedCopies(),
            pktDelta, tcp.publisherPackets(), mp.publisherPackets(),
            byteDelta, tcp.publisherBytes(), mp.publisherBytes(),
            mp.latencyAvgNanos() / 1000.0, tcp.latencyAvgNanos() / 1000.0));
      }
    }
    sb.append("\n## Notes per mode\n\n");
    for (FanoutBenchmark.ModeResult m : r.modes())
      sb.append("- **").append(m.mode()).append("**: ").append(m.note()).append('\n');
    sb.append("""

        ## Caveats (đọc trước khi trích dẫn số liệu)

        - Đo trên MỘT host (loopback): phần "nhân bản" của multicast do kernel thực hiện cho các
          socket đã joinGroup; trên mạng thật, việc nhân bản xảy ra tại switch/router theo cây
          multicast (Bài 8, Hình 8.1) — số gói trên link nguồn vẫn là 1.
        - `MULTICAST` / `UNICAST_UDP_FALLBACK` cô lập chi phí transport cho ALERT_HINT advisory
          (chưa gồm TLS fetch). Ngược lại, `MULTICAST_HINT_PLUS_TLS_SYNC` đo ĐẦY ĐỦ đầu-cuối:
          Ed25519-signed scoped ALERT_HINT + TLS `SYNC_REQUEST`/`SYNC_RESULT` thật cho các subscriber
          nằm trong phạm vi `targetRatio` (subscriber ngoài phạm vi bỏ qua hint với 0 lưu lượng TLS).
        - So sánh apples-to-apples khi `targetRatio < 1.0`: `TCP_SCOPED_FANOUT` chỉ gửi nội dung đầy đủ
          đến đúng `inScope` subscriber (cùng số bản giao với `MULTICAST_HINT_PLUS_TLS_SYNC`), nên phản ánh
          trung thực chi phí phụ trội của hint + TLS SYNC pull; không lấy tổng gói/byte của mode scoped so
          với `TCP_FANOUT` toàn tòa nhà (`N/N` bản giao) làm mức tiết kiệm transport. Lợi ích thực sự của
          scoped hint là triệt tiêu bão TLS SYNC từ thiết bị ngoài phạm vi (`outOfScopeTlsFetches=0`) so với
          multicast không phạm vi (`targetRatio=1.0`).
        - Latency = nanoTime điểm gửi → điểm nhận trong cùng JVM (đồng hồ so sánh được); ở mode
          `MULTICAST_HINT_PLUS_TLS_SYNC` là độ trễ đầu-cuối từ lúc gửi hint đến khi nhận xong nội dung
          đầy đủ qua TLS.
        - TCP bench không bật TLS để cô lập chi phí fanout transport; kênh production là TLS
          (thêm handshake + record overhead mỗi connection).
        - UDP không đảm bảo giao hàng (Bài 7.1.3): receivedCopies < expected phản ánh mất gói thực tế.
        """);
    return sb.toString();
  }

  private static FanoutBenchmark.ModeResult find(List<FanoutBenchmark.ModeResult> modes, String name) {
    for (FanoutBenchmark.ModeResult m : modes) if (m.mode().equals(name)) return m;
    return null;
  }
}
