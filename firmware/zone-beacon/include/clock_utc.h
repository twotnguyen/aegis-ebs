#pragma once
#include <Arduino.h>
// UTC time from NTP, build-time fallback (for pinned TLS cert validity window on offline LAN),
// and authoritative SERVER_HELLO.serverTime (ISO-8601 UTC) over pinned TLS.
void clockBegin();
bool clockSynced();         // true when accurate UTC is synced (NTP or SERVER_HELLO)
bool clockReadyForTls();    // true when synced OR build-time fallback has been seeded
uint32_t clockWaitElapsedMs();
bool clockSeedFromBuild();  // seeds system clock from __DATE__/__TIME__ if not yet synced
bool clockSyncFromIsoUtc(const char* isoUtc);  // parses ISO-8601 UTC -> settimeofday()
void clockUtcTick();        // flushes deferred SNTP high-water mark to NVS safely from loopTask
String isoNow();            // e.g. 2026-12-18T13:20:01.123Z
