import Flutter
import UIKit

@main
@objc class AppDelegate: FlutterAppDelegate, FlutterImplicitEngineDelegate {
  override func application(
    _ application: UIApplication,
    didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?
  ) -> Bool {
    return super.application(application, didFinishLaunchingWithOptions: launchOptions)
  }

  func didInitializeImplicitFlutterEngine(_ engineBridge: FlutterImplicitEngineBridge) {
    GeneratedPluginRegistrant.register(with: engineBridge.pluginRegistry)
    if let registrar = engineBridge.pluginRegistry.registrar(forPlugin: "AegisUpdater") {
      let channel = FlutterMethodChannel(
        name: "vn.edu.hutech.aegis/updater",
        binaryMessenger: registrar.messenger()
      )
      channel.setMethodCallHandler { call, result in
        if call.method == "openUrl",
           let args = call.arguments as? [String: Any],
           let raw = args["url"] as? String,
           let url = URL(string: raw),
           let scheme = url.scheme?.lowercased(),
           (scheme == "http" || scheme == "https"),
           let host = url.host,
           !host.isEmpty {
          DispatchQueue.main.async {
            UIApplication.shared.open(url, options: [:]) { ok in
              result(ok)
            }
          }
        } else if call.method == "openUrl" {
          result(
            FlutterError(
              code: "INVALID_URL",
              message: "Only http/https URLs with a valid host are permitted",
              details: nil
            )
          )
        } else {
          result(FlutterMethodNotImplemented)
        }
      }
    }
  }
}
