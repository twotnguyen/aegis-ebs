# AEGIS Network Lab — UDP Discovery, Scoped Ed25519 Multicast, TLS AlertArchive & Fanout Benchmark

CMP180 **Bài 6** (tuần tự hóa đối tượng qua TCP/TLS có JEP 290), **Bài 7** (UDP Discovery có xác thực TLS) và **Bài 8** (Scoped Multicast ký Ed25519 + benchmark đánh đổi ngang phạm vi) áp dụng cho đồ án AEGIS-EBS. **SIMULATION / TRAINING ONLY.**

Các lớp ở đây chạy trực tiếp trên luồng sản xuất của hệ thống (`./run`): `aegis-server` dùng `DiscoveryServer`, `MulticastHintPublisher`, `HintSigner` và `AlertArchive.serveTls` (cổng **`:9449`**); `aegis-client` dùng `DiscoveryClient`, `MulticastHintSubscriber` và `HintSigner.verify`.

## Kiến trúc & mô hình tin cậy

| Kênh | Transport | Nội dung | Tin cậy? |
|---|---|---|---|
| **Discovery** (Bài 7) | UDP unicast/broadcast cổng **`:9999`** (gửi qua các broadcast LAN IPv4 thực, lọc loopback/VPN) | `DISCOVER_EBS {nonce,version}` → `{serverHost,tlsPort,nonce,serverId}` | **KHÔNG** — chỉ là gợi ý địa chỉ; bắt buộc xác thực chéo qua TLS `SERVER_HELLO` |
| **Scoped Hint** (Bài 8) | **Multicast thật** `MulticastSocket` nhóm **`239.10.10.10:9998`**, TTL/interface cấu hình được | `ALERT_HINT {alertId,revision,serverId[,issuedAt,sig][,floorNumber,zoneCode]}` | **KHÔNG** — advisory, không chứa nội dung cảnh báo. Server thật luôn ký **Ed25519** (ký gộp cả `floorNumber`/`zoneCode`, cửa sổ `30 s`); thiết bị ngoài phạm vi bỏ qua không gọi `SYNC_REQUEST` (`AlertHint.matchesScope`, thiếu vị trí thiết bị thì fail-open vì an toàn) |
| **Nội dung uy quyền** | TCP/**TLS 1.3** (EBSP/2.0, `FrameCodecImpl` + `Envelope` từ `aegis-protocol`) | `HELLO/SERVER_HELLO`, `SYNC_REQUEST/SYNC_RESULT` | **CÓ** — truststore ghim **Internal Root CA** + xác minh `HTTPS` SAN + `CN == serverId` + bắt buộc `SERVER_HELLO` echo đúng `nonce`/`serverId` |
| **Fallback** | UDP unicast từng subscriber | `ALERT_HINT` như trên | **KHÔNG** (vẫn chỉ là tín hiệu đánh thức advisory) |
| **AlertArchive** (Bài 6) | **TLS** (`AlertArchive.serveTls` / `fetchTls`, production trên `aegis-server` cổng **`:9449`** loopback + tùy chọn mTLS; CLI lab hỗ trợ `--tls` hoặc TCP thuần `--port 9997`) | `ArrayList<AlertContent>` qua `ObjectOutputStream` | **CÓ khi dùng TLS** (`verifyHostname`, `Semaphore(16)` giới hạn kết nối virtual thread đồng thời, timeout `10 s`) + bắt buộc **JEP 290 `ObjectInputFilter`** allow-list (`maxdepth=5;maxrefs=10000;maxbytes=1048576;maxarray=10000;java.util.ArrayList;aegis.networklab.AlertContent;java.lang.*;!*`) chặn gadget trước khi `readObject()` thực thi |

Client **không bao giờ tin UDP response** khi chưa xác thực TLS: `DiscoveryClient.discoverTrusted()` chỉ trả về `TrustedServer` sau khi đủ 4 điều kiện:
1. `nonce` trong gói UDP phản hồi khớp `nonce` đã gửi.
2. Bắt tay TLS với truststore ghim (Internal Root CA) thành công kèm xác minh hostname/SAN (`HTTPS`).
3. `CN` trên chứng chỉ máy chủ khớp `serverId` quảng cáo.
4. Khung `SERVER_HELLO` trên phiên TLS đó phản hồi đúng `nonce` và `serverId` bắt buộc.

Subscriber nhận hint → kiểm tra chữ ký Ed25519 và phạm vi (`floorNumber`/`zoneCode`) → `VerifiedAlertSubscriber` chỉ kéo nội dung qua TLS cho hint trong phạm vi và mới hơn → sink chỉ thấy nội dung uy quyền từ server.

`DISCOVER_EBS` / `ALERT_HINT` không nằm trong enum `MessageType` (đóng băng theo [`docs/design/PROTOCOL.md`](../../../../docs/design/PROTOCOL.md)), nên datagram dùng codec JSON riêng (`LabDatagramCodec`): 1 object UTF-8 nghiêm ngặt/datagram, `≤ 1024 byte` (dưới MTU `1500` tránh phân mảnh IP, Bài 7.1.1).

## Chạy kiểm thử & CLI lab

Chạy toàn bộ **67 test** của `aegis-network-lab`:
```bash
mvn -q -pl aegis-network-lab test
```

Chạy CLI `LabMain` từ thư mục gốc repo:
```bash
MVN="mvn -q -pl aegis-network-lab compile exec:java -Dexec.mainClass=aegis.networklab.LabMain"

# 1. Probe multicast thật (send+receive self-test; phát hiện macOS lo0 không route multicast)
$MVN -Dexec.args="probe"
$MVN -Dexec.args="probe --iface lo0"     # → UNAVAILABLE, exit 3 (bus sẽ fallback unicast)

# 2. Server lab: UDP discovery :9999 + TLS :9443 (tự sinh cert lab vào target/lab-certs)
$MVN -Dexec.args="serve"

# 3. Client discovery có xác thực TLS (terminal khác)
$MVN -Dexec.args="discover"              # in TRUSTED hoặc REJECTED + lý do

# 4. Subscriber: joinGroup 239.10.10.10:9998, hint → fetch TLS → chỉ in nội dung verified
$MVN -Dexec.args="subscribe"

# 5. Publisher: gửi ALERT_HINT advisory
$MVN -Dexec.args="publish --alert demo-alert --revision 2 --count 3"

# 6. Benchmark ngang phạm vi: TCP_FANOUT / TCP_SCOPED_FANOUT / MULTICAST / UNICAST / MULTICAST_HINT_PLUS_TLS_SYNC
$MVN -Dexec.args="bench --subscribers 16 --messages 100 --payload-bytes 512 --target-ratio 0.1"
$MVN -Dexec.args="bench --subscribers 16 --messages 100 --payload-bytes 512 --target-ratio 1.0 --json target/lab-report/full100.json"

# 7. Bài 6 — AlertArchive qua TLS (có JEP 290; bỏ --tls nếu muốn thử TCP lab thuần)
$MVN -Dexec.args="archive-serve --port 9449 --tls --loopback-only"
$MVN -Dexec.args="archive-fetch --host 127.0.0.1 --port 9449 --tls"
```

> **Trên `aegis-server` chạy thật (`./run`):** dịch vụ TLS `AlertArchive` lắng nghe sẵn tại **`127.0.0.1:9449`** (tự bật mTLS khi server chạy `--require-mtls`); truy vấn nhanh bằng **`./run archive`**.

Tùy chọn multicast dùng chung cho các lệnh: `--group 239.10.10.10 --port 9998 --ttl 1 --iface en0`.
Khi multicast không khả dụng, lệnh `publish` hỗ trợ thêm `--targets host:port,...` để gửi unicast fallback.

## Môi trường macOS & đa giao diện mạng (Windows/VPN)

- **`lo0` trên macOS** có cờ `MULTICAST` nhưng **không có route multicast** → `join`/`send` không báo lỗi nhưng không nhận được gói. `MulticastSupport.probe` kiểm chứng bằng send+receive thật (3 lần × 800 ms) và `FallbackHintBus` tự động chuyển sang **unicast UDP**.
- **Giao diện LAN mặc định (`en0`)** giao multicast loopback bình thường (`IP_MULTICAST_LOOP=1`) → integration test chạy **multicast thật** trên `239.10.10.10:9998`.
- **Máy đa NIC / có VPN (Windows & macOS):** `MulticastSupport.interfaceToward()` chọn đúng NIC LAN IPv4 hướng về server, tránh lỗi `EINVAL` trên adapter không có IPv6; `DiscoveryClient.directedBroadcasts()` chỉ phát broadcast tới các subnet IPv4 LAN đang `UP` (loại loopback).
- Nhiều subscriber cùng cổng `9998` bật `SO_REUSEADDR` trước khi bind (BSD semantics).

## Benchmark đo gì & Kết quả đánh đổi trung thực (`FanoutBenchmark`)

`FanoutBenchmark` đo đồng thời 5 chế độ trên cùng JVM/host (`System.nanoTime()`):
1. **`TCP_FANOUT`:** server ghi `N × M` khung EBSP `ALERT_PUSH` đầy đủ nội dung tới toàn bộ `N` subscriber.
2. **`TCP_SCOPED_FANOUT`** *(khi `targetRatio < 1.0`)*: mốc so sánh **ngang phạm vi** — server chỉ ghi khung `ALERT_PUSH` đầy đủ tới đúng `inScope` subscriber trong tầng/khu vực đích.
3. **`MULTICAST`:** cô lập tầng datagram `ALERT_HINT` advisory (`M` gói trên đường truyền nguồn, `N × M` bản nhận ở kernel/mạng).
4. **`UNICAST_UDP_FALLBACK`:** datagram `ALERT_HINT` gửi từng subscriber khi multicast bị chặn.
5. **`MULTICAST_HINT_PLUS_TLS_SYNC`:** đo **đầu-cuối trung thực kiến trúc AEGIS** — `ALERT_HINT` ký Ed25519 mang phạm vi + kéo `SYNC_REQUEST`/`SYNC_RESULT` qua phiên TLS ghim chứng chỉ **chỉ bởi các subscriber trong phạm vi**, tính đầy đủ mọi khung & byte của cả hint lẫn TLS SYNC.

**Kết quả thực đo Tier-2 (`16` subscriber × `100` message × `512 B` trên `239.10.10.10`, xem [`fanout-tier2-scoped10.json`](../../../../docs/evidence/benchmark/fanout-tier2-scoped10.json) & [`fanout-tier2-full100.json`](../../../../docs/evidence/benchmark/fanout-tier2-full100.json)):**
- **Scoped 10% (`targetRatio = 0.1`, 2/16 trong phạm vi):** `500` frames / `163.901 B` (0 lần TLS pull ngoài phạm vi, `1.400` hint bị lọc bỏ) — **giảm `−84,8%` frames / `−85,5%` bytes** so với Full 100% pull không lọc (`3.300` frames / `1.134.238 B`), nhưng tốn **`+150,0%` frames / `+59,5%` bytes** so với `TCP_SCOPED_FANOUT` cùng phạm vi (`200` frames / `102.762 B`).
- **Kết luận học thuật trung thực:** ở tầng datagram hint-only, multicast tiết kiệm đáng kể băng thông nguồn (`−87,5%` gói / `−97,8%` byte ở 8 sub × 200 msg), còn khi tính đủ vòng khứ hồi TLS xác thực, scoped multicast đóng vai trò **kênh đánh thức nhanh phụ trợ** tránh "thundering herd" toàn tòa nhà chứ không thay thế kênh TLS unicast uy quyền.

## Bộ kiểm thử (`67` tests trên `11` lớp)

- `LabDatagramCodecTest` — mã hóa/giải mã `ALERT_HINT` & `DISCOVER_EBS` (kể cả `floorNumber`/`zoneCode`), từ chối UTF-8 lỗi, JSON dư, sai kiểu, `revision < 1`, quá `1024 B`.
- `HintSignerTest` — chữ ký **Ed25519**: hợp lệ, sai khóa, sửa nội dung, vượt cửa sổ `30 s`, hint không ký, từ chối gói thiếu `sig`/`issuedAt`.
- `AlertHintScopeTest` — phạm vi `floorNumber`/`zoneCode`: tương thích ngược, `matchesScope()` (fail-open khi thiết bị chưa biết vị trí), ký Ed25519 bao phủ cả trường phạm vi, subscriber ngoài phạm vi bỏ qua `SYNC_REQUEST`.
- `AlertArchiveTest` — Bài 6: vòng đi–về `ObjectOutputStream`/`ObjectInputStream` trên cả **TCP lẫn TLS (`serveTls`/`fetchTls`)**, từ chối chứng chỉ rogue/untrusted, giới hạn đồng thời `Semaphore(16)`, chặn gadget độc hại (`EvilGadget`) bằng JEP 290 `ObjectInputFilter` trước khi `readObject()` chạy.
- `DiscoveryNonceEchoTest` — UDP loopback: server echo nonce, từ chối rogue reply sai nonce, timeout, bỏ gói rác.
- `DiscoveryTrustTest` — TLS thật: luồng hợp lệ `TRUSTED`, từ chối chứng chỉ chưa ghim, `CN ≠ serverId`, `SERVER_HELLO` không echo nonce, không bao giờ tin khi chưa qua TLS.
- `InterfaceSelectionTest` — chọn NIC LAN IPv4 thực (`MulticastSupport.interfaceToward`), `DiscoveryClient.directedBroadcasts()` bỏ loopback, không lỗi `EINVAL` trên adapter chỉ IPv4.
- `MulticastLoopbackTest` — multicast thật trên `239.10.10.10:9998` (3 subscriber, hint → fetch TLS); nếu môi trường chặn multicast thì kiểm tra fallback unicast.
- `UnicastFallbackTest` — ép `--iface lo0` → `FallbackHintBus` tự chuyển unicast, hint vẫn tới đủ subscriber và fetch TLS verified.
- `VerifiedAlertSubscriberTest` — hint giả `revision` cao vẫn chỉ hiển thị nội dung uy quyền từ TLS; hint cũ/trùng bị bỏ qua.
- `FanoutBenchmarkTest` — kiểm chứng đủ `TCP_FANOUT`, `TCP_SCOPED_FANOUT`, `MULTICAST`, `UNICAST_UDP_FALLBACK`, `MULTICAST_HINT_PLUS_TLS_SYNC` với `targetRatio` và xuất đọc lại báo cáo JSON + Markdown.
