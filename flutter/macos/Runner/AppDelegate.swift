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

  override func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
    (sender.windows.first { $0 is MainFlutterWindow } as? MainFlutterWindow)?.restoreMain()
    return true
  }

  override func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
    return false
  }

  override func applicationSupportsSecureRestorableState(_ app: NSApplication) -> Bool {
    return true
  }
}
