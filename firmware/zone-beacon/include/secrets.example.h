// Copy this file to secrets.h and fill in your Wi-Fi network (2.4GHz only).
// secrets.h is ignored by git, so the password never reaches GitHub.
#pragma once
#define WIFI_SSID "ten-wifi-24ghz"
#define WIFI_PASS "mat-khau-wifi"

// AEGIS device identity: a device code from the server seed (DEV-A-F{nn}-{A..D}-{01..12}).
#define AEGIS_DEVICE_CODE "DEV-A-F05-A-02"
#define AEGIS_DEVICE_SECRET "device-demo-secret"

// Optional static server fallback when the Wi-Fi / LAN blocks UDP broadcast (:9999).
// After 3 consecutive discovery failures, the beacon connects directly here via pinned TLS.
// Uncomment and set the AEGIS server's LAN IPv4 address if needed:
// #define AEGIS_FALLBACK_HOST "192.168.1.10"
// #define AEGIS_FALLBACK_PORT 9443
