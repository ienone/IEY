import Cocoa
import FlutterMacOS
import MediaPlayer
import XCTest
@testable import IEY

private final class ArtworkProtocol: URLProtocol {
  override class func canInit(with request: URLRequest) -> Bool { true }
  override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
  override func startLoading() {
    let url = request.url!
    let headers = url.path == "/declared" ? ["Content-Length": "5"] : [:]
    let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: headers)!
    client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
    client?.urlProtocol(self, didLoad: Data([1, 2]))
    client?.urlProtocol(self, didLoad: Data([3, 4]))
    if url.path == "/streamed" { client?.urlProtocol(self, didLoad: Data([5])) }
    client?.urlProtocolDidFinishLoading(self)
  }
  override func stopLoading() {}
}

final class RunnerTests: XCTestCase {
  func testArtworkSizeLimitIncludesResponsesWithoutContentLength() async throws {
    let config = URLSessionConfiguration.ephemeral
    config.protocolClasses = [ArtworkProtocol.self]
    let session = URLSession(configuration: config)
    defer { session.invalidateAndCancel() }
    let base = try XCTUnwrap(URL(string: "https://artwork.invalid/"))
    let data = try await downloadArtwork(from: base, session: session, limit: 4)
    XCTAssertEqual(data, Data([1, 2, 3, 4]))
    for path in ["declared", "streamed"] {
      do {
        _ = try await downloadArtwork(from: base.appendingPathComponent(path), session: session, limit: 4)
        XCTFail("Accepted oversized artwork: \(path)")
      } catch let error as URLError {
        XCTAssertEqual(error.code, .dataLengthExceedsMaximum)
      }
    }
  }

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
  func testBlankHeaderDoubleClickReachesNativeZoom() async throws {
    let window = try XCTUnwrap(NSApp.windows.compactMap { $0 as? MainFlutterWindow }.first)
    let view = try XCTUnwrap(window.contentViewController as? FlutterViewController)
    let original = window.frame
    defer { window.setFrame(original, display: false) }
    window.setContentSize(NSSize(width: 760, height: 540))
    let initial = window.frame
    let host = FlutterMethodChannel(name: "studio.iey.music/window_test",
                                    binaryMessenger: view.engine.binaryMessenger)
    let ready = expectation(description: "Flutter rendered the title bar")
    host.invokeMethod("ready", arguments: nil) { result in
      XCTAssertEqual(result as? Bool, true)
      ready.fulfill()
    }
    await fulfillment(of: [ready], timeout: 20)
    let zoom = expectation(forNotification: NSWindow.didResizeNotification, object: window) { _ in
      window.frame.size != initial.size
    }
    let point = NSPoint(x: 180, y: view.view.bounds.height - 42)
    for type in [NSEvent.EventType.leftMouseDown, .leftMouseUp] {
      let event = try XCTUnwrap(NSEvent.mouseEvent(
        with: type, location: point, modifierFlags: [],
        timestamp: ProcessInfo.processInfo.systemUptime, windowNumber: window.windowNumber,
        context: nil, eventNumber: 2, clickCount: 2, pressure: 1))
      window.sendEvent(event)
    }
    await fulfillment(of: [zoom], timeout: 5)
    XCTAssertNotEqual(window.frame.size, initial.size)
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
  func testNowPlayingRetriesFailedArtworkOnTheNextUpdate() async throws {
    let window = try XCTUnwrap(NSApp.windows.compactMap { $0 as? MainFlutterWindow }.first)
    let original = window.fetchArtwork
    defer {
      window.updateMedia(nil)
      window.fetchArtwork = original
    }
    let data: [String: Any] = [
      "key": 1, "title": "测试", "playing": false, "canSeek": false, "duration": 1000,
      "position": 0, "cover": "https://p1.music.126.net/test.jpg",
    ]
    let image = try XCTUnwrap(NSApp.applicationIconImage.tiffRepresentation)
    var attempts = 0
    window.fetchArtwork = { _ in
      attempts += 1
      if attempts == 1 { throw URLError(.notConnectedToInternet) }
      if attempts == 2 { return Data() }
      return image
    }
    let center = MPNowPlayingInfoCenter.default()
    for _ in 0..<2 {
      XCTAssertTrue(window.updateMedia(data))
      await window.artworkTask?.value
      XCTAssertNil(center.nowPlayingInfo?[MPMediaItemPropertyArtwork])
    }
    XCTAssertTrue(window.updateMedia(data))
    await window.artworkTask?.value
    XCTAssertNotNil(center.nowPlayingInfo?[MPMediaItemPropertyArtwork])
    XCTAssertTrue(window.updateMedia(data))
    XCTAssertNil(window.artworkTask)
    XCTAssertEqual(attempts, 3)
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
