#pragma once
#include <Arduino.h>

// Network state shown on the onboard RGB LED. Red/yellow are reserved for alert priority later.
enum class NetState { Booting, WifiConnecting, Discovering, TlsConnecting, Online, WifiFailed, AuthFailed };

void ledBegin();
void ledSetRaw(uint8_t r, uint8_t g, uint8_t b);  // direct RGB control for hardware self-test
void ledSet(NetState s);
// Alert overlay (wins over the network colour): rank 4 CRITICAL .. 1 INFO, 0 = none.
// Unacknowledged = blinking alarm; acknowledged but still active = steady dim colour.
// allClear = true: calm solid green (never red/yellow).
void ledAlert(int rank, bool acked, bool allClear = false);
// Short white flash confirming a button gesture was accepted.
void ledFlashConfirm();
// SOS feedback: 1 = waiting for the server (blue/white), 2 = confirmed (solid blue), 0 = off.
void ledSos(int mode);
// Sensor stage feedback when no official alert: 0=none, 1=Verifying (yellow), 2=WaitingAdmin (orange), 3=Dismissed (green), 4=Portal AP (cyan)
void ledSensorStage(int stage);
void ledTick();  // call often from loop(); drives the blink pattern
const char* netStateName(NetState s);
