#pragma once
#include <Arduino.h>

enum class PortalTick { Running, SavedReboot, Cancelled, RetryOldWifi };

// Persistent NVS device & Wi-Fi configuration + Captive Portal ("AEGIS-SETUP-xxxx" @ 192.168.4.1).
// Eliminates needing to edit secrets.h and reflash firmware whenever Wi-Fi or Server IP/Domain changes.
class NetConfigManager {
 public:
  static constexpr uint32_t PORTAL_RETRY_OLD_WIFI_MS = 180000;  // 3 minutes idle -> retry saved Wi-Fi

  void begin();

  const String& wifiSsid() const { return wifiSsid_; }
  const String& wifiPass() const { return wifiPass_; }
  const String& deviceCode() const { return deviceCode_; }
  const String& deviceSecret() const { return deviceSecret_; }
  const String& serverHost() const { return serverHost_; }
  uint16_t serverPort() const { return serverPort_; }
  bool hasWifiCreds() const { return !wifiSsid_.isEmpty(); }
  bool portalActive() const { return portalActive_; }
  const String& apSsid() const { return apSsid_; }
  const String& apPass() const { return apPass_; }
  String apIp() const { return "192.168.4.1"; }

  void save(const String& ssid, const String& pass, const String& host, uint16_t port,
            const String& code, const String& secret);
  void factoryResetNvs();

  void startPortal();
  void stopPortal();
  PortalTick pollPortal();

 private:
  void loadFromNvsOrSecrets();
  String buildPortalHtml();
  void handleRoot();
  void handleSave();
  void handleCancel();

  String wifiSsid_;
  String wifiPass_;
  String deviceCode_;
  String deviceSecret_;
  String serverHost_;
  uint16_t serverPort_ = 9443;

  bool portalActive_ = false;
  bool savedPendingReboot_ = false;
  bool cancelRequested_ = false;
  uint32_t portalStartedAt_ = 0;
  uint32_t lastClientActivityAt_ = 0;
  String apSsid_;
  String apPass_;
  String scannedSsidsHtml_;
};

extern NetConfigManager netConfig;
