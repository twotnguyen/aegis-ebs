# Zone Beacon: a hardware alert device (ESP32-S3)

> **SIMULATION/TRAINING ONLY.** This is a lab prototype, not a certified emergency alarm device.

The Zone Beacon is a real device placed in a building zone (`DEV-A-F05-A-02`). It is a full EBSP/2.0 client running C++/PlatformIO firmware on an ESP32-S3 microcontroller (RAM **`17.9%` = `58,572 B`**, Flash **`20.7%` = `1,358,911 B`**, `pio run` 0 errors) and speaks the same protocol as `aegis-client` (JavaFX): it finds the server over UDP `:9999`, completes a TLS handshake pinning the **Internal Root CA (`certs/aegis-ca.crt`, `CN=AEGIS-BLD-A`, never `setInsecure()`)**, strictly validates non-null string `SERVER_HELLO` `nonce` and `serverId` (rejecting invalid hellos with `LinkResult::BadCert`) before syncing offline UTC from `SERVER_HELLO.serverTime`, logs in with `AUTH_DEVICE`, commits alerts atomically to LittleFS (`/inbox.tmp` → `rename`) **before** sending `ACK_RECEIVED`, sends `ACK_USER` on button/touch confirmation, and automatically rediscovers a promoted Standby HA server after `TLS_FAILS_BEFORE_REDISCOVER = 2` failures (**`12/12` `H01–H12` + `3.63 s` physical HA failover PASS**). Unlike the JavaFX client it presents alerts with lights, a buzzer and a TFT screen, and has a physical 3-second SOS button.

**Preview without the board:** open [`zone-beacon-simulator.html`](../hardware/zone-beacon-simulator.html) in a browser (an illustration, not a photo of the real device). It uses the same display, LED and buzzer logic as the firmware: try every priority, acknowledge by button or touch, hold SOS for 3 s, drop the network and watch the resend.

![Zone Beacon simulator](../hardware/zone-beacon-simulator.png)

Source: `firmware/zone-beacon/` (main firmware), `firmware/hw-test/` (step-by-step assembly tests).

This is the English edition of [`docs/hardware/ZONE-BEACON.md`](../hardware/ZONE-BEACON.md) (Vietnamese is authoritative). The assembly guide and parts notes under `docs/hardware/parts/` are Vietnamese only.

## 1. Parts

| Part | Qty | Role |
|---|---|---|
| ESP32-S3 N16R8 (16 MB flash, 8 MB octal PSRAM) | 1 | Microcontroller, WiFi |
| 2.4" TFT ILI9341 240×320 with XPT2046 resistive touch | 1 | Shows the alert, on-screen acknowledge button |
| 5 mm LEDs: red, yellow, green | 3 | Priority and network status |
| 220 Ω resistor | 3 | Current limit per LED |
| 12×12 push button | 2 | ACKNOWLEDGE, SOS |
| Active buzzer 2316 (3–24 V) | 1 | Sound by priority |
| S8050 transistor + 1 kΩ resistor | 1 + 1 | Switches the buzzer from a GPIO pin |
| MB-102 breadboard | 2 | No soldering needed |

## 2. Pin map

All pins used are on header row 1. GPIO 35–37 belong to the octal PSRAM; GPIO 0, 3, 45, 46 are strapping pins and avoided.

| Device | ESP32-S3 pin | Note |
|---|---|---|
| Red LED | GPIO 4 | via 220 Ω to GND; HIGH = on |
| Yellow LED | GPIO 5 | same |
| Green LED | GPIO 6 | same |
| ACKNOWLEDGE button | GPIO 7 | to GND, internal pull-up; pressed = LOW |
| SOS button | GPIO 18 | same; hold 3 s |
| Buzzer | GPIO 15 | via 1 kΩ to S8050 base; emitter to GND; collector to buzzer (−); buzzer (+) to **3V3** |
| Screen CS / DC / RESET | GPIO 10 / 9 / 8 | |
| SPI SCK / MOSI / MISO (screen + touch) | GPIO 12 / 11 / 13 | shared SPI2 bus |
| Touch T_CS / T_IRQ | GPIO 16 / 17 | |
| Screen VCC and backlight | 3V3 | |
| BOOT (on board) | GPIO 0 | backup: short press = acknowledge, hold 3 s = SOS |

> **The buzzer uses 3V3, not 5V.** On the board used for this project the `5V` pin is not powered when the board is supplied through the USB port labelled COM (measured with a test LED: 3V3 live, 5V dead). The 2316 buzzer runs from 3 V, so it sounds correctly on 3V3, only slightly quieter.

The pin table lives in one place: `firmware/zone-beacon/include/pins.h`.

## 3. How alerts are presented

The device always shows **one** alert: unacknowledged first, and within a group the higher priority first (`Inbox::current()`). "Active" means not expired and not cancelled.

| Priority | LEDs while unacknowledged | Buzzer while unacknowledged | Screen banner |
|---|---|---|---|
| CRITICAL | red, very fast blink (120 ms) | 5 fast beeps, repeated every 3 s | dark red |
| EMERGENCY | red, fast blink (200 ms) | 3 medium beeps, repeated every 3 s | orange-red |
| WARNING | yellow, slow blink (400 ms) | 2 slow beeps, repeated every 8 s | yellow |
| INFO | yellow, very slow blink (800 ms) | 1 beep, not repeated | blue |
| ALL_CLEAR (`INFO`) | green, steady | 2 short beeps (70 ms), not repeated | green (`ALL CLEAR / DA AN TOAN`) |

After a person acknowledges (hard button or touching the screen): the buzzer stops, the green LED lights for 1 s, then the LED for that level stays on (red for CRITICAL/EMERGENCY, yellow for WARNING/INFO) and the screen shows "DA XAC NHAN". If an alert is cancelled the board switches to the next active alert (or switches to the green `ALL_CLEAR` screen on the compound All-Clear command); with none left it returns to the idle screen.

With no alert, the LEDs show the network state:

| State | LEDs | Screen status bar |
|---|---|---|
| Connecting to WiFi | yellow, fast blink | blue "Dang noi WiFi" |
| Looking for the server (UDP) | yellow, slow blink | teal "Tim may chu" |
| TLS handshake | yellow, fast blink | teal "Ket noi an toan" |
| Online | green, steady | green "TRUC TUYEN" |
| WiFi lost | red, slow blink | purple "MAT WIFI" |
| Wrong credentials or certificate | red, fast blink | purple "SAI THONG TIN" |

**SOS.** Hold the SOS button for 3 s: the red LED stays on while held and a red progress bar fills on screen; at 3 s the buzzer sounds 5 beeps, the red LED blinks fast, and the firmware sends `DEVICE_SOS`. The screen shows "DANG GUI SOS..." until the server confirms, then "DA GUI SOS" with one long beep. The server merges repeated sends into one report.

**Scoped Multicast hint (Lesson 8).** The board joins `239.10.10.10:9998` and listens for `ALERT_HINT`. A hint carries no alert content: if its scoped Ed25519 signature verifies (covering `ALERT_HINT|alertId|revision|serverId|issuedAt[|floorNumber|zoneCode]` with the public key received in `AUTH_RESULT` over TLS), its clock skew is ≤ 30 s (using UTC synced from `SERVER_HELLO.serverTime` — 100% LAN offline, no Internet NTP needed), its scope matches this device's floor/zone, and the board does not hold that revision yet, the board sends `SYNC_REQUEST` over TLS. Unsigned, foreign-key, tampered, stale, out-of-scope, malformed, or replayed datagrams are dropped locally (`[mcast]` in the log). If the network blocks multicast, alerts still arrive over authoritative TLS `ALERT_PUSH`. WiFi modem sleep is disabled (`WiFi.setSleep(false)`) so multicast frames are not missed.

**Active-Standby HA Failover.** Because the firmware embeds the **Internal Root CA (`certs/aegis-ca.crt`)** rather than a single server leaf certificate, when Primary dies (`kill -9`) and Standby promotes with its own leaf cert (`aegis-standby.p12`), the board automatically rediscovers Standby over UDP `:9999` after **`TLS_FAILS_BEFORE_REDISCOVER = 2`** consecutive TLS failures and reconnects with **zero lost alerts** (measured **`3.63 s`** to `ONLINE`, `282 ms` Standby TLS handshake).

**Vietnamese on the screen.** The built-in screen font has no Vietnamese diacritics, so every server string is folded to ASCII before drawing ("Diễn tập cháy" becomes "Dien tap chay"). The original text stays intact in the inbox; the dashboard and JavaFX client show it with diacritics.

## 4. Flashing the firmware

Needs Python and PlatformIO (`python -m pip install platformio`). Run inside `firmware/zone-beacon`.

1. **WiFi and device identity.** Copy `include/secrets.example.h` to `include/secrets.h` and fill in the SSID (2.4 GHz only), password, a device code that exists in the server seed (`DEV-A-F{nn}-{A..D}-{01..12}`) and the device secret. `secrets.h` is git-ignored.
2. **Internal Root CA certificate.** The firmware pins the single Internal Root CA (`CN=AEGIS-BLD-A`), embedded at build time so it trusts both Primary and Standby HA leaf certificates:
   `python3 tools/gen_server_cert_h.py ../../certs/aegis-ca.crt`
   Re-run it whenever `scripts/gen-server-cert.sh` regenerates the Internal Root CA, otherwise the board refuses the server ("server certificate NOT trusted"). Full Tier-2 hardware evidence (**12/12 `H01–H12` + `3.63 s` physical HA failover PASS**): [`../evidence/hardware/2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md).
3. **Upload.** Plug the cable into the USB port labelled **COM** (CH343 chip, usually COM4 on Windows):
   `python -m platformio run -t upload --upload-port COM4`
4. **Logs.** `python -m platformio device monitor` (115200 baud).
5. **Touch calibration (once).** Flash `firmware/hw-test` with `python -m platformio run -e buoc7-man-hinh -t upload`, press the 4 corner arrows, then flash `zone-beacon` again. The result is stored in NVS (namespace `hwtest`, key `touchcal`) and reused; without it default values apply and may be off.

The assembly tests in `firmware/hw-test` should be run in order to locate wiring faults part by part: `buoc4-led`, `buoc5-nut`, `buoc6-coi`, `buoc7-man-hinh`, `tong-hop`. Step-by-step breadboard guide (Vietnamese): [`../hardware/parts/huong-dan-lap-rap.md`](../hardware/parts/huong-dan-lap-rap.md), interactive version [`.html`](../hardware/parts/huong-dan-lap-rap.html); pin rationale: [`so-do-noi-day.md`](../hardware/parts/so-do-noi-day.md); parts list with shop links: [`INDEX.md`](../hardware/parts/INDEX.md).

## 5. Trying it with the server

```bash
# macOS / Linux / Git Bash:
./run

# Windows PowerShell:
.\run.cmd
```
*(The server starts EBSP/2.0 TLS `:9443`, UDP Discovery `:9999`, Java `WebBridgeServer :9445`, and 3D Dashboard `:5173`; the board discovers the server automatically.)*

Publish a test alert to floor 5, zone A (matches `DEV-A-F05-A-02`) using the Web **Operator** tab, `./run operator publish`, or a Python snippet authenticated with the RAM-only **Operator Bearer token** (`POST /api/operator/login` → `Authorization: Bearer <token>`):

```python
import json, urllib.request

def post(path, body, token=None):
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(
        f"http://127.0.0.1:9445{path}",
        json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers,
    )
    return json.loads(urllib.request.urlopen(req).read().decode())

login = post("/api/operator/login", {"username": "admin", "password": "admin-demo-secret"})
token = login["token"]
print(post("/api/publish", {
    "floor": 5, "zone": "A", "category": "FIRE_DRILL", "priority": "CRITICAL",
    "title": "Diễn tập cháy tầng 5", "instruction": "Đây là bản mô phỏng.", "simulation": True,
}, token))
```

Cancel an alert: `POST /api/cancel` with `Authorization: Bearer <token>` and `{"alertId": "..."}` (or `POST /api/all-clear`). Server side: `http://localhost:9447/metrics` (`aegis_ack_received_total`, `aegis_ack_user_total`) or `./run verify-audit`.

## 6. Results on real hardware (`12/12` `H01–H12` + `3.63 s` Physical HA Failover PASS)

Full Tier-2 hardware evidence (2026-12-25) and initial bring-up evidence (2026-12-21/22):
- [`docs/evidence/hardware/2026-12-25-tier2-zone-beacon.md`](../evidence/hardware/2026-12-25-tier2-zone-beacon.md) (**`12/12` `H01–H12` + `3.63 s` Physical HA `kill -9` Failover PASS**)
- [`docs/evidence/hardware/2026-12-22-zone-beacon.md`](../evidence/hardware/2026-12-22-zone-beacon.md) (initial bring-up & multicast matrix)
- Full test matrix: [`TEST-PLAN.md`](TEST-PLAN.md)

| Item | Result |
|---|---|
| Firmware build (`pio run`) | **PASS** — 0 errors; RAM **`17.9%` (`58,572 B`)**, Flash **`20.7%` (`1,358,911 B`)** |
| Assembly tests: LED, 2 buttons, buzzer, screen + touch, combined test | **PASS** |
| UDP `:9999` discovery, pinned Internal Root CA (`certs/aegis-ca.crt`), strict `SERVER_HELLO` `nonce`/`serverId`, offline UTC sync, `AUTH_DEVICE` | **PASS** |
| `CRITICAL`: buzzer 5 beeps, fast red LED, screen content | **PASS** |
| **`EMERGENCY` (`GAS_LEAK`)**: orange-red banner, 3 beeps/3 s, `232.4 ms` DB delivery latency | **PASS** |
| `WARNING` & `INFO` / green `ALL_CLEAR` screen (silences buzzer in `419.8 ms`) | **PASS** |
| Physical `ACKNOWLEDGE` button & resistive touch button → server records separate `ACK_RECEIVED` & `ACK_USER` | **PASS** |
| Hold `SOS` 3 s → `"DANG GUI SOS..."` then `"DA GUI SOS"`; server persists `SOS` for Floor 5 `F05-A` | **PASS** |
| `CANCEL_PUSH` & **`Auto-Expiry`** (15 s TTL → `ALERT_EXPIRED` `+867.8 ms` → `CANCEL_PUSH` → `ACK_CANCEL` `200.5 ms`) | **PASS** |
| **`H09` Offline ACK resend:** acknowledge while server is down → resent once upon reconnect | **PASS** |
| **`H10` Offline hard-reset LittleFS durability:** Primary stopped → RTS `POWERON` reset → loaded **15 alerts from flash `3.26 s` before Wi-Fi** with zero server running; post-restart `SYNC` & `CANCEL` verified (`20/20 VALID` audit chain) | **PASS** |
| **`H11–H12` Scoped Ed25519 multicast (`239.10.10.10:9998`):** 50/50 direct Wi-Fi multicast datagrams received; valid hints trigger `SYNC_REQUEST`; forged/replayed/tampered/unsigned/out-of-scope/>30 s hints dropped | **PASS** |
| **Physical Active-Standby HA `kill -9` Failover:** Standby promoted `2,910.4 ms` → ESP32 UDP `:9999` discovered Standby in `3,052.4 ms` → verified Standby's distinct leaf cert via `aegis-ca.crt` in **`282 ms`** → **`ONLINE` in `3,630.7 ms`** → `SYNC_RESULT` in `3,834.2 ms`, **`0` lost alerts**, **`14/14 VALID`** unbroken audit chain across Primary→`RECOVERY`→`HA_PROMOTED`→Standby | **PASS** |

## 7. Known limits

- A router may block multicast. On the test router, Multicast Mode = Snooping kept `239.10.10.10` datagrams from the wired PC away from the WiFi board (0/100); switching it to Disable (Internet → Multicast) let them through (50/50). Re-test on any other demo network. Alerts still arrive over TLS even when multicast is blocked.
- The board's 5V pin is not powered when supplied through the COM port, so the buzzer uses 3V3 (quieter).
- Reading the screen ID over MISO returns `00 00 00 00` instead of `93 41` in the `buoc7-man-hinh` test; display and touch still work normally.
- The touch layer is resistive: press firmly, and calibrate once.
- Each device needs its own device code and is flashed by hand; there is no bulk provisioning or signed OTA yet, and LittleFS caps stored alerts at 16.
- The font has no Vietnamese diacritics; titles show at most 3 lines and long instructions are cut with "...".
- The **Internal Root CA (`certs/aegis-ca.crt`)** is embedded at build time, so rotating the Root CA itself requires reflashing (rotating node leaf certs or failing over to Standby HA works without reflashing).
