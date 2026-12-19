import Cocoa
import FlutterMacOS

@main
class AppDelegate: FlutterAppDelegate {
  @IBAction func showIEYAbout(_ sender: Any?) {
    let version = Bundle.main.object(forInfoDictionaryKey: "IEYProductVersion") as? String
    NSApp.orderFrontStandardAboutPanel(options: [
      .applicationVersion: version ?? "", .version: "",
    ])
  }

  override func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
    return true
  }

  override func applicationSupportsSecureRestorableState(_ app: NSApplication) -> Bool {
    return true
  }
}
