# Zone Beacon: a hardware alert device (ESP32-S3)

> **SIMULATION/TRAINING ONLY.** This is a lab prototype, not a certified emergency alarm device.

The Zone Beacon is a real device placed in a building zone. It is an EBSP/2.0 client running on an ESP32-S3 microcontroller and speaks the same protocol as `aegis-client` (JavaFX): it finds the server over UDP, does a TLS handshake with a pinned certificate, logs in with `AUTH_DEVICE`, receives `ALERT_PUSH`, commits the alert to flash **before** sending `ACK_RECEIVED`, and sends `ACK_USER` when a person presses a button. Unlike the JavaFX client it presents alerts with lights, a buzzer and a screen, and has a physical SOS button.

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

After a person acknowledges (hard button or touching the screen): the buzzer stops, the green LED lights for 1 s, then the LED for that level stays on (red for CRITICAL/EMERGENCY, yellow for WARNING/INFO) and the screen shows "DA XAC NHAN". If an alert is cancelled the board switches to the next active alert; with none left it returns to the idle screen.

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

**Multicast hint (Lesson 8).** The board joins `239.10.10.10:9998` and listens for `ALERT_HINT`. A hint carries no content: if its Ed25519 signature verifies (public key received in `AUTH_RESULT` over TLS), its clock skew is at most 30 s and the board does not hold that revision yet, the board sends `SYNC_REQUEST` over TLS. Unsigned, badly signed, stale, malformed or replayed datagrams are dropped (`[mcast]` in the log). If the network blocks multicast, alerts still arrive through `ALERT_PUSH`. WiFi modem sleep is disabled so group frames are not missed.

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
./run   # server + bridge + dashboard (the device finds the server over UDP :9999)
```

Publish a test alert to floor 5, zone A (matches device `DEV-A-F05-A-02`). Send real UTF-8 JSON from a script so Vietnamese text is not corrupted by the shell:

```python
import json, urllib.request
body = {"username": "admin", "password": "admin-demo-secret", "floor": 5, "zone": "A",
        "category": "FIRE_DRILL", "priority": "CRITICAL", "title": "Diễn tập cháy tầng 5",
        "instruction": "Đây là bản mô phỏng.", "simulation": True}
req = urllib.request.Request("http://127.0.0.1:9445/api/publish",
                             json.dumps(body, ensure_ascii=False).encode("utf-8"),
                             {"Content-Type": "application/json; charset=utf-8"})
print(urllib.request.urlopen(req).read().decode())
```

Cancel an alert: `POST /api/cancel` with `username`, `password`, `alertId`. Server side: `http://localhost:9447/metrics` (`aegis_ack_received_total`, `aegis_ack_user_total`) or the `device_acks` table in `aegis.db`.

## 6. Results on real hardware (2026-12-21 and 2026-12-22)

Details and server-side data: [`docs/evidence/hardware/2026-12-22-zone-beacon.md`](../evidence/hardware/2026-12-22-zone-beacon.md); test list H01–H10 in [`TEST-PLAN.md`](TEST-PLAN.md).

| Item | Result |
|---|---|
| Assembly tests: LED, 2 buttons, buzzer, screen + touch, combined test | pass |
| UDP discovery, pinned TLS, device login | pass |
| CRITICAL: buzzer 5 beeps, red LED blinking, content on screen | pass |
| ACKNOWLEDGE button: buzzer stops, green LED 1 s, screen "DA XAC NHAN"; server records `ACK_RECEIVED` and `ACK_USER` | pass |
| Acknowledge by touching the on-screen button | pass |
| Hold SOS 3 s: "DANG GUI SOS..." then "DA GUI SOS"; server logs `SOS ... floor 5 zone F05-A` | pass |
| WARNING: shown correctly, acknowledged by touch, yellow LED steady afterwards | pass |
| INFO: blue banner, slow yellow blink, one beep not repeated, yellow LED steady after acknowledging | pass |
| Cancel: board moves to the remaining active alert, then to the idle screen | pass |
| Stop the server with an unacknowledged alert; acknowledge while offline; restart: the ack is resent once | pass |
| `ALERT_HINT` checks on the board, genuine server hints relayed by the PC over unicast: a valid one triggers `SYNC_REQUEST`; replayed, tampered, forged, unsigned, unknown field, non-JSON, oversize and older than 30 s are all dropped | pass |
| Receiving multicast `239.10.10.10` directly (wired PC, WiFi board), router Multicast Mode = Disable: 50/50 test datagrams reached the board; genuine server hints and hostile datagrams handled correctly | pass |

## 7. Known limits

- A router may block multicast. On the test router, Multicast Mode = Snooping kept `239.10.10.10` datagrams from the wired PC away from the WiFi board (0/100); switching it to Disable (Internet → Multicast) let them through (50/50). Re-test on any other demo network. Alerts still arrive over TLS even when multicast is blocked.
- The board's 5V pin is not powered when supplied through the COM port, so the buzzer uses 3V3 (quieter).
- Reading the screen ID over MISO returns `00 00 00 00` instead of `93 41` in the `buoc7-man-hinh` test; display and touch still work normally.
- The touch layer is resistive: press firmly, and calibrate once.
- Each device needs its own device code and is flashed by hand; there is no bulk provisioning.
- The font has no Vietnamese diacritics; titles show at most 3 lines and long instructions are cut with "...".
- The server certificate is embedded at build time, so replacing it means reflashing.
