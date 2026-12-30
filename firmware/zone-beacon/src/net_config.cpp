#include "net_config.h"
#include <DNSServer.h>
#include <Preferences.h>
#include <WebServer.h>
#include <WiFi.h>
#include "secrets.h"

#ifndef AEGIS_FALLBACK_HOST
#define AEGIS_FALLBACK_HOST ""
#endif
#ifndef AEGIS_FALLBACK_PORT
#define AEGIS_FALLBACK_PORT 9443
#endif

NetConfigManager netConfig;

static DNSServer* gDns = nullptr;
static WebServer* gWeb = nullptr;

static String htmlEscape(const String& in) {
  String out;
  out.reserve(in.length() + 8);
  for (size_t i = 0; i < in.length(); i++) {
    char c = in[i];
    if (c == '&') out += "&amp;";
    else if (c == '<') out += "&lt;";
    else if (c == '>') out += "&gt;";
    else if (c == '"') out += "&quot;";
    else if (c == '\'') out += "&#39;";
    else out += c;
  }
  return out;
}

static String generateApPassphrase() {
  static const char kAlphabet[] = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  static constexpr size_t kLen = 10;
  char buf[kLen + 1];
  for (size_t i = 0; i < kLen; i++) {
    buf[i] = kAlphabet[esp_random() % (sizeof(kAlphabet) - 1)];
  }
  buf[kLen] = '\0';
  return String(buf);
}

void NetConfigManager::begin() {
  uint8_t mac[6];
  WiFi.macAddress(mac);
  char buf[32];
  snprintf(buf, sizeof(buf), "AEGIS-SETUP-%02X%02X", mac[4], mac[5]);
  apSsid_ = String(buf);
  loadFromNvsOrSecrets();
}

void NetConfigManager::loadFromNvsOrSecrets() {
  Preferences prefs;
  bool opened = prefs.begin("aegis-cfg", true);
  if (opened && prefs.isKey("ssid")) {
    wifiSsid_ = prefs.getString("ssid", "");
    wifiPass_ = prefs.getString("pass", "");
    deviceCode_ = prefs.getString("code", AEGIS_DEVICE_CODE);
    deviceSecret_ = prefs.getString("sec", AEGIS_DEVICE_SECRET);
    serverHost_ = prefs.getString("host", AEGIS_FALLBACK_HOST);
    serverPort_ = (uint16_t)prefs.getUShort("port", AEGIS_FALLBACK_PORT);
    prefs.end();
    Serial.printf("[cfg] loaded NVS config: ssid=\"%s\" device=%s fallback=%s:%u\n",
                  wifiSsid_.c_str(), deviceCode_.c_str(),
                  serverHost_.isEmpty() ? "(auto UDP)" : serverHost_.c_str(), serverPort_);
    return;
  }
  if (opened) prefs.end();

  // Seed initial defaults from compile-time secrets.h
  wifiSsid_ = String(WIFI_SSID);
  wifiPass_ = String(WIFI_PASS);
  deviceCode_ = String(AEGIS_DEVICE_CODE);
  deviceSecret_ = String(AEGIS_DEVICE_SECRET);
  serverHost_ = String(AEGIS_FALLBACK_HOST);
  serverPort_ = (uint16_t)AEGIS_FALLBACK_PORT;
  if (serverPort_ == 0) serverPort_ = 9443;
  Serial.printf("[cfg] using secrets.h defaults: ssid=\"%s\" device=%s fallback=%s:%u\n",
                wifiSsid_.c_str(), deviceCode_.c_str(),
                serverHost_.isEmpty() ? "(auto UDP)" : serverHost_.c_str(), serverPort_);
}

void NetConfigManager::save(const String& ssid, const String& pass, const String& host,
                            uint16_t port, const String& code, const String& secret) {
  wifiSsid_ = ssid;
  wifiPass_ = pass;
  serverHost_ = host;
  serverPort_ = port == 0 ? 9443 : port;
  deviceCode_ = code.isEmpty() ? String(AEGIS_DEVICE_CODE) : code;
  deviceSecret_ = secret.isEmpty() ? String(AEGIS_DEVICE_SECRET) : secret;

  Preferences prefs;
  if (prefs.begin("aegis-cfg", false)) {
    prefs.putString("ssid", wifiSsid_);
    prefs.putString("pass", wifiPass_);
    prefs.putString("host", serverHost_);
    prefs.putUShort("port", serverPort_);
    prefs.putString("code", deviceCode_);
    prefs.putString("sec", deviceSecret_);
    prefs.end();
    Serial.printf("[cfg] saved NVS: ssid=\"%s\" device=%s host=%s:%u\n",
                  wifiSsid_.c_str(), deviceCode_.c_str(),
                  serverHost_.isEmpty() ? "(auto)" : serverHost_.c_str(), serverPort_);
  }
}

void NetConfigManager::factoryResetNvs() {
  Preferences prefs;
  if (prefs.begin("aegis-cfg", false)) {
    prefs.clear();
    prefs.end();
  }
  loadFromNvsOrSecrets();
}

void NetConfigManager::startPortal() {
  if (portalActive_) return;
  savedPendingReboot_ = false;
  cancelRequested_ = false;

  // Quick scan of nearby 2.4 GHz networks before enabling SoftAP
  WiFi.disconnect(true);
  WiFi.mode(WIFI_STA);
  delay(100);
  int found = WiFi.scanNetworks(false, false, false, 180);
  scannedSsidsHtml_ = "";
  for (int i = 0; i < found && i < 12; i++) {
    String s = WiFi.SSID(i);
    if (s.isEmpty()) continue;
    String esc = htmlEscape(s);
    scannedSsidsHtml_ += "<button type=\"button\" class=\"chip\" data-ssid=\"" + esc + "\">" +
                         esc + " (" + String(WiFi.RSSI(i)) + " dBm)</button>";
  }
  WiFi.scanDelete();

  apPass_ = generateApPassphrase();
  IPAddress apIpAddr(192, 168, 4, 1);
  IPAddress netMask(255, 255, 255, 0);
  WiFi.mode(WIFI_AP);
  WiFi.softAPConfig(apIpAddr, apIpAddr, netMask);
  WiFi.softAP(apSsid_.c_str(), apPass_.c_str());
  delay(150);

  if (!gDns) gDns = new DNSServer();
  gDns->start(53, "*", apIpAddr);

  if (!gWeb) gWeb = new WebServer(80);
  gWeb->on("/", HTTP_GET, [this]() { handleRoot(); });
  gWeb->on("/save", HTTP_POST, [this]() { handleSave(); });
  gWeb->on("/cancel", HTTP_POST, [this]() { handleCancel(); });
  gWeb->onNotFound([this]() { handleRoot(); });
  gWeb->begin();

  portalActive_ = true;
  portalStartedAt_ = millis();
  lastClientActivityAt_ = portalStartedAt_;
  Serial.printf("[portal] Captive Portal UP (WPA2): Wi-Fi \"%s\" -> http://192.168.4.1 (see TFT for passphrase)\n",
                apSsid_.c_str());
}

void NetConfigManager::stopPortal() {
  if (!portalActive_) return;
  if (gWeb) gWeb->stop();
  if (gDns) gDns->stop();
  WiFi.softAPdisconnect(true);
  portalActive_ = false;
  Serial.println("[portal] Captive Portal stopped");
}

PortalTick NetConfigManager::pollPortal() {
  if (!portalActive_) return PortalTick::Cancelled;
  if (gDns) gDns->processNextRequest();
  if (gWeb) gWeb->handleClient();

  if (savedPendingReboot_) {
    delay(450);
    return PortalTick::SavedReboot;
  }
  if (cancelRequested_) {
    return PortalTick::Cancelled;
  }
  uint32_t now = millis();
  if (WiFi.softAPgetStationNum() > 0) {
    lastClientActivityAt_ = now;
  }
  if (hasWifiCreds() && (now - lastClientActivityAt_ >= PORTAL_RETRY_OLD_WIFI_MS)) {
    Serial.println("[portal] idle 3 min with saved Wi-Fi -> retrying saved Wi-Fi");
    return PortalTick::RetryOldWifi;
  }
  return PortalTick::Running;
}

String NetConfigManager::buildPortalHtml() {
  String html;
  html.reserve(2800);
  html += F("<!doctype html><html lang='vi'><head><meta charset='utf-8'>"
            "<meta name='viewport' content='width=device-width,initial-scale=1'>"
            "<title>AEGIS-EBS Setup</title><style>"
            "body{font-family:system-ui,sans-serif;background:#F6F8FB;color:#0F172A;margin:0;padding:16px}"
            ".card{max-width:440px;margin:0 auto;background:#fff;border:1px solid #E2E8F0;border-radius:14px;padding:18px}"
            "h1{font-size:18px;margin:0 0 6px}p{font-size:13px;color:#475569;margin:0 0 12px}"
            "label{display:block;font-size:12px;font-weight:700;margin:10px 0 4px;color:#334155}"
            "input{width:100%;box-sizing:border-box;padding:10px;border:1px solid #CBD5E1;border-radius:8px;font-size:14px}"
            ".chips{display:flex;flex-wrap:wrap;gap:6px;margin:6px 0 8px}"
            ".chip{border:1px solid #CBD5E1;background:#EEF2F7;border-radius:99px;padding:5px 10px;font-size:12px;cursor:pointer}"
            ".row{display:flex;gap:8px;margin-top:16px}"
            ".btn{flex:1;padding:12px;border:0;border-radius:9px;font-weight:700;font-size:14px;cursor:pointer}"
            ".pri{background:#0284C7;color:#fff}.sec{background:#E2E8F0;color:#0F172A}"
            "</style></head><body><div class='card'><h1>AEGIS-EBS Beacon Setup</h1>"
            "<p>Cấu hình Wi-Fi 2.4 GHz &amp; Máy chủ cho mạch ESP32-S3 (lưu vào NVS, không cần nạp lại code).</p>");
  if (!scannedSsidsHtml_.isEmpty()) {
    html += F("<label>Chọn nhanh mạng Wi-Fi gần đây:</label><div class='chips'>");
    html += scannedSsidsHtml_;
    html += F("</div>");
  }
  html += F("<form method=\"POST\" action=\"/save\">");
  html += "<label>Tên Wi-Fi (2.4 GHz)</label><input id=\"ssid\" name=\"ssid\" required value=\"" + htmlEscape(wifiSsid_) + "\">";
  html += F("<label>Mật khẩu Wi-Fi</label><input name=\"pass\" type=\"password\" value=\"\" autocomplete=\"new-password\" placeholder=\"Để trống để giữ nguyên mật khẩu hiện tại\">");
  html += F("<label style=\"font-weight:400;display:flex;align-items:center;gap:6px\"><input style=\"width:auto\" type=\"checkbox\" name=\"open_wifi\" value=\"1\"> Mạng Wi-Fi mở (không mật khẩu)</label>");
  html += "<label>IP hoặc Tên miền Server (tùy chọn — bỏ trống để tự tìm LAN)</label><input name=\"host\" value=\"" + htmlEscape(serverHost_) + "\" placeholder=\"VD: 192.168.1.45 hoặc aegis.domain.com\">";
  html += "<label>Cổng TLS Server</label><input name=\"port\" type=\"number\" value=\"" + String(serverPort_) + "\">";
  html += "<label>Mã thiết bị (Device Code)</label><input name=\"code\" required value=\"" + htmlEscape(deviceCode_) + "\">";
  html += F("<label>Khóa bí mật thiết bị (Device Secret)</label><input name=\"sec\" type=\"password\" value=\"\" autocomplete=\"new-password\" placeholder=\"Để trống để giữ nguyên khóa bí mật hiện tại\">");
  html += F("<div class=\"row\"><button class=\"btn pri\" type=\"submit\">Lưu &amp; Khởi động lại</button></div></form>");
  if (hasWifiCreds()) {
    html += F("<form method=\"POST\" action=\"/cancel\"><div class=\"row\"><button class=\"btn sec\" type=\"submit\">Quay lại kết nối Wi-Fi cũ</button></div></form>");
  }
  html += F("</div><script>document.querySelectorAll('.chip[data-ssid]').forEach(function(b){"
            "b.addEventListener('click',function(){document.getElementById('ssid').value=b.getAttribute('data-ssid')||'';});});"
            "</script></body></html>");
  return html;
}

void NetConfigManager::handleRoot() {
  lastClientActivityAt_ = millis();
  if (gWeb) gWeb->send(200, "text/html; charset=utf-8", buildPortalHtml());
}

void NetConfigManager::handleSave() {
  lastClientActivityAt_ = millis();
  if (!gWeb) return;
  String ssid = gWeb->arg("ssid"); ssid.trim();
  String pass = gWeb->arg("pass");
  bool openWifi = gWeb->hasArg("open_wifi");
  String host = gWeb->arg("host"); host.trim();
  int port = gWeb->arg("port").toInt();
  if (port < 1 || port > 65535) port = 9443;
  String code = gWeb->arg("code"); code.trim();
  String sec = gWeb->arg("sec");
  String effectivePass = openWifi ? String("") : ((pass.isEmpty() && ssid == wifiSsid_) ? wifiPass_ : pass);
  String effectiveSec = sec.isEmpty() ? deviceSecret_ : sec;
  if (ssid.isEmpty() || code.isEmpty() || effectiveSec.isEmpty()) {
    gWeb->send(400, "text/plain; charset=utf-8", "Thieu SSID, Device Code hoac Secret.");
    return;
  }
  save(ssid, effectivePass, host, (uint16_t)port, code, effectiveSec);
  gWeb->send(200, "text/html; charset=utf-8",
             "<!doctype html><meta charset='utf-8'><body style='font-family:sans-serif;padding:24px'>"
             "<h2>Đã lưu cấu hình thành công!</h2><p>Mạch ESP32-S3 đang khởi động lại và kết nối tới <b>" +
             htmlEscape(ssid) + "</b>...</p></body>");
  savedPendingReboot_ = true;
}

void NetConfigManager::handleCancel() {
  lastClientActivityAt_ = millis();
  if (gWeb) {
    gWeb->send(200, "text/plain; charset=utf-8", "Dang quay lai ket noi Wi-Fi cu...");
  }
  cancelRequested_ = true;
}
