#pragma once
// Must match aegis-network-lab LabDefaults / aegis-protocol Protocol.
#define AEGIS_DISCOVERY_PORT 9999
#define AEGIS_PROTOCOL_VERSION 2
#define AEGIS_MAX_DATAGRAM 1024

// Onboard WS2812 RGB LED: clone boards wire it to GPIO 48 or 38, so both are driven.
#define PIN_RGB_A 48
#define PIN_RGB_B 38
#define PIN_BOOT_BTN 0
