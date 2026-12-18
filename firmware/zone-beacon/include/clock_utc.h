#pragma once
#include <Arduino.h>
// UTC time from NTP, for EBSP sentAt/ackAt (ISO-8601 instants).
void clockBegin();
bool clockSynced();
String isoNow();  // e.g. 2026-12-18T13:20:01.123Z
