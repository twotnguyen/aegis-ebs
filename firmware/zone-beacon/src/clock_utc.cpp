#include "clock_utc.h"
#include <sys/time.h>
#include <time.h>

void clockBegin() { configTime(0, 0, "pool.ntp.org", "time.google.com"); }

bool clockSynced() { return time(nullptr) > 1700000000; }  // after Nov 2023 => NTP has answered

String isoNow() {
  struct timeval tv;
  gettimeofday(&tv, nullptr);
  struct tm t;
  gmtime_r(&tv.tv_sec, &t);
  char buf[48];
  snprintf(buf, sizeof(buf), "%04d-%02d-%02dT%02d:%02d:%02d.%03ldZ", t.tm_year + 1900, t.tm_mon + 1,
           t.tm_mday, t.tm_hour, t.tm_min, t.tm_sec, (long)(tv.tv_usec / 1000));
  return String(buf);
}
