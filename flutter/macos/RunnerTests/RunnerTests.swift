import Cocoa
import MediaPlayer
import XCTest
@testable import IEY

final class RunnerTests: XCTestCase {
  func testAppIdentity() throws {
    XCTAssertEqual(Bundle.main.bundleIdentifier, "studio.iey.music")
    let version = try XCTUnwrap(Bundle.main.object(forInfoDictionaryKey: "IEYProductVersion") as? String)
    XCTAssertFalse(version.isEmpty)
  }

  @MainActor
  func testProjectLinksStayInsideRepository() {
    let base = "https://github.com/ienone/IEY"
    for path in ["", "/issues", "/releases", "/releases/download/v1.0.0/IEY-v1.0.0-macOS-arm64.dmg"] {
      XCTAssertEqual(MainFlutterWindow.projectURL(base + path)?.absoluteString, base + path)
    }
    for invalid in [base + "-fork", base + "/../../other", base + "?redirect=1",
                    "https://user@github.com/ienone/IEY", "https://github.com.invalid/ienone/IEY",
                    "file:///tmp/IEY", "http://github.com/ienone/IEY"] {
      XCTAssertNil(MainFlutterWindow.projectURL(invalid))
    }
  }

  @MainActor
  func testTitleBarOnlyConsumesTheMatchingMouseDownOnce() throws {
    let window = try XCTUnwrap(NSApp.windows.compactMap { $0 as? MainFlutterWindow }.first)
    let event = try XCTUnwrap(NSEvent.mouseEvent(
      with: .leftMouseDown, location: NSPoint(x: 80, y: 180), modifierFlags: [],
      timestamp: 123.125, windowNumber: window.windowNumber, context: nil,
      eventNumber: 1, clickCount: 2, pressure: 1))
    window.sendEvent(event)
    XCTAssertNil(window.takeTitleBarPress(123_124_999))
    XCTAssertEqual(window.takeTitleBarPress(123_125_000)?.clickCount, 2)
    XCTAssertNil(window.takeTitleBarPress(123_125_000))
  }

  @MainActor
  func testSearchAndSettingsCanReopenHiddenWindow() throws {
    let window = try XCTUnwrap(NSApp.windows.compactMap { $0 as? MainFlutterWindow }.first)
    let items = try XCTUnwrap(NSApp.mainMenu).items.flatMap { $0.submenu?.items ?? [] }
    for (selector, shortcut) in [(#selector(MainFlutterWindow.searchMusic(_:)), "k"),
                                 (#selector(MainFlutterWindow.showSettings(_:)), ",")] {
      window.performClose(nil)
      XCTAssertFalse(window.isVisible)
      let item = try XCTUnwrap(items.first { $0.action == selector })
      XCTAssertTrue(item.target === window)
      XCTAssertEqual(item.keyEquivalent, shortcut)
      XCTAssertTrue(NSApp.sendAction(selector, to: item.target, from: item))
      XCTAssertTrue(window.isVisible)
    }
  }

  @MainActor
  func testNowPlayingSeekAndClear() throws {
    let window = try XCTUnwrap(NSApp.windows.compactMap { $0 as? MainFlutterWindow }.first)
    let seek = MPRemoteCommandCenter.shared().changePlaybackPositionCommand
    let center = MPNowPlayingInfoCenter.default()
    var data: [String: Any] = [
      "key": 1 << 34, "title": "测试音乐", "artist": "测试歌手", "playing": false,
      "duration": 4000, "position": 1500, "canSeek": false,
    ]
    defer { window.updateMedia(nil) }
    XCTAssertTrue(window.updateMedia(data))
    XCTAssertFalse(seek.isEnabled)
    XCTAssertEqual(center.nowPlayingInfo?[MPMediaItemPropertyTitle] as? String, "测试音乐")
    XCTAssertEqual(center.nowPlayingInfo?[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? Double, 1.5)
    data["canSeek"] = true
    XCTAssertTrue(window.updateMedia(data))
    XCTAssertTrue(seek.isEnabled)
    data["duration"] = -1
    XCTAssertFalse(window.updateMedia(data))
    XCTAssertTrue(seek.isEnabled)
    XCTAssertTrue(window.updateMedia(nil))
    XCTAssertFalse(seek.isEnabled)
    XCTAssertNil(center.nowPlayingInfo)
  }
}
