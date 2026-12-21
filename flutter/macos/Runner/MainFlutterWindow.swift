import Cocoa
import FlutterMacOS
import MediaPlayer

// Check the stream too, since chunked responses may not advertise a length.
func downloadArtwork(from url: URL, session: URLSession = .shared,
                     limit: Int = 8 * 1024 * 1024) async throws -> Data {
  let (bytes, response) = try await session.bytes(from: url)
  defer { bytes.task.cancel() }
  guard (response as? HTTPURLResponse)?.statusCode == 200 else {
    throw URLError(.badServerResponse)
  }
  guard response.expectedContentLength <= limit else {
    throw URLError(.dataLengthExceedsMaximum)
  }
  var data = Data()
  for try await byte in bytes {
    guard data.count < limit else { throw URLError(.dataLengthExceedsMaximum) }
    data.append(byte)
  }
  return data
}

class MainFlutterWindow: NSWindow {
  private var channel: FlutterMethodChannel!
  private var fileAccess = [String: URL]()

  // Match Flutter's hit test to the original AppKit event. A delayed channel
  // callback must never start a drag for a newer press on another control.
  private var lastMouseDown: NSEvent?

  override func sendEvent(_ event: NSEvent) {
    if event.type == .leftMouseDown { lastMouseDown = event }
    super.sendEvent(event)
  }

  func takeTitleBarPress(_ microseconds: Int64) -> NSEvent? {
    guard let event = lastMouseDown,
          Int64(event.timestamp * 1_000_000) == microseconds else { return nil }
    lastMouseDown = nil
    return event
  }

  // Keep read-only access to files and folders explicitly chosen in the picker.
  private func libraryAccess(_ paths: [String]?) -> [String] {
    let defaults = UserDefaults.standard
    var saved = defaults.dictionary(forKey: "musicBookmarks") as? [String: Data] ?? [:]
    if let paths = paths {
      let keep = Set(paths)
      for path in saved.keys where !keep.contains(path) {
        saved.removeValue(forKey: path)
        fileAccess.removeValue(forKey: path)?.stopAccessingSecurityScopedResource()
      }
      for path in paths where saved[path] == nil {
        saved[path] = try? URL(fileURLWithPath: path).bookmarkData(
          options: [.withSecurityScope, .securityScopeAllowOnlyReadAccess],
          includingResourceValuesForKeys: nil, relativeTo: nil)
      }
    }
    for (path, data) in saved where fileAccess[path] == nil {
      var stale = false
      guard let url = try? URL(resolvingBookmarkData: data,
        options: [.withSecurityScope, .withoutUI], relativeTo: nil,
        bookmarkDataIsStale: &stale), url.startAccessingSecurityScopedResource() else { continue }
      fileAccess[path] = url
      if stale, let updated = try? url.bookmarkData(
        options: [.withSecurityScope, .securityScopeAllowOnlyReadAccess],
        includingResourceValuesForKeys: nil, relativeTo: nil) { saved[path] = updated }
    }
    defaults.set(saved, forKey: "musicBookmarks")
    return Array(fileAccess.keys)
  }

  static func projectURL(_ raw: String) -> URL? {
    guard let url = URL(string: raw), url.scheme == "https", url.host == "github.com",
          url.user == nil, url.password == nil, url.port == nil,
          url.query == nil, url.fragment == nil,
          url.standardized.pathComponents.prefix(3) == ["/", "ienone", "IEY"]
    else { return nil }
    return url
  }

  override func awakeFromNib() {
    let flutterViewController = FlutterViewController()
    isReleasedWhenClosed = false
    self.contentViewController = flutterViewController
    minSize = NSSize(width: 660, height: 480)
    styleMask.insert(.fullSizeContentView)
    titleVisibility = .hidden
    titlebarAppearsTransparent = true
    isMovableByWindowBackground = false
    setContentSize(NSSize(width: 1280, height: 850))
    center()

    RegisterGeneratedPlugins(registry: flutterViewController)

    channel = FlutterMethodChannel(
      name: "studio.iey.music/player",
      binaryMessenger: flutterViewController.engine.binaryMessenger)
    channel.setMethodCallHandler { [weak self] call, result in
      guard let self = self else { result(nil); return }
      switch call.method {
      case "titleBarPressed":
        if let stamp = call.arguments as? NSNumber,
           let event = self.takeTitleBarPress(stamp.int64Value) {
          if event.clickCount == 2 {
            if !self.styleMask.contains(.fullScreen) { self.performZoom(nil) }
          } else if NSEvent.pressedMouseButtons & 1 != 0 {
            self.performDrag(with: event)
          }
        }
        result(nil)
      case "project":
        guard let raw = call.arguments as? String,
              let url = Self.projectURL(raw)
        else { result(false); return }
        result(NSWorkspace.shared.open(url))
      case "version":
        result(Bundle.main.object(forInfoDictionaryKey: "IEYProductVersion") as? String)
      case "musicAccess":
        result(self.libraryAccess(call.arguments as? [String]))
      case "state":
        guard self.updateMedia(call.arguments) else {
          result(FlutterError(code: "invalid_media_state", message: nil, details: nil))
          return
        }
        result(nil)
      default:
        result(FlutterMethodNotImplemented)
      }
    }
    super.awakeFromNib()
  }
  override func performClose(_ sender: Any?) {
    orderOut(sender)
  }

  @IBAction func showSettings(_ sender: Any?) {
    restoreMain()
    channel.invokeMethod("settings", arguments: nil)
  }

  @IBAction func searchMusic(_ sender: Any?) {
    restoreMain()
    channel.invokeMethod("searchMusic", arguments: nil)
  }

  @objc func restoreMain() {
    if isMiniaturized { deminiaturize(nil) }
    makeKeyAndOrderFront(nil)
  }

  private var artworkURL: URL?
  private var artwork: MPMediaItemArtwork?
  private(set) var artworkTask: Task<Void, Never>?
  var fetchArtwork: (URL) async throws -> Data = { url in
    try await downloadArtwork(from: url)
  }

  private func loadArtwork(_ cover: String?) {
    let url = cover.flatMap(URL.init(string:))
    guard url != artworkURL else { return }
    artworkTask?.cancel()
    artworkTask = nil
    artworkURL = url
    artwork = nil
    guard let url, url.scheme == "https", url.host?.hasSuffix(".music.126.net") == true else { return }
    artworkTask = Task { @MainActor [weak self, fetchArtwork] in
      let data = try? await fetchArtwork(url)
      // The same URL may have been selected again after an intervening track.
      guard !Task.isCancelled, let self else { return }
      self.artworkTask = nil
      guard let data, let image = NSImage(data: data) else {
        self.artworkURL = nil
        return
      }
      let art = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
      self.artwork = art
      MPNowPlayingInfoCenter.default().nowPlayingInfo?[MPMediaItemPropertyArtwork] = art
    }
  }

  private var handlers = [(MPRemoteCommand, Any)]()
  private func controls() {
    guard handlers.isEmpty else { return }
    let remote = MPRemoteCommandCenter.shared()
    let commands: [(MPRemoteCommand, String)] = [
      (remote.playCommand, "play"), (remote.pauseCommand, "pause"),
      (remote.togglePlayPauseCommand, "toggle"), (remote.nextTrackCommand, "next"),
      (remote.previousTrackCommand, "previous"), (remote.changePlaybackPositionCommand, "seek")
    ]
    for (command, action) in commands {
      let token = command.addTarget { [weak self] event in
        let time = (event as? MPChangePlaybackPositionCommandEvent).map { Int($0.positionTime * 1000) }
        DispatchQueue.main.async { self?.channel.invokeMethod(action, arguments: time) }
        return .success
      }
      handlers.append((command, token))
    }
  }

  @discardableResult
  func updateMedia(_ state: Any?) -> Bool {
    let center = MPNowPlayingInfoCenter.default()
    let seek = MPRemoteCommandCenter.shared().changePlaybackPositionCommand
    guard let state else {
      for (command, token) in handlers { command.removeTarget(token) }
      handlers.removeAll()
      seek.isEnabled = false
      loadArtwork(nil)
      center.playbackState = .stopped
      center.nowPlayingInfo = nil
      return true
    }
    // The binary codec delivers both booleans and integers as NSNumber.
    // Check the wire type before bridging, as Swift casts 0/1 to Bool.
    func flag(_ value: Any?) -> Bool? {
      guard let number = value as? NSNumber,
            CFGetTypeID(number) == CFBooleanGetTypeID() else { return nil }
      return number.boolValue
    }
    func integer(_ value: Any?) -> Int? {
      guard let number = value as? NSNumber,
            CFGetTypeID(number) == CFNumberGetTypeID(),
            !CFNumberIsFloatType(number) else { return nil }
      return number.intValue
    }
    guard let data = state as? [String: Any], integer(data["key"]) != nil,
          let title = data["title"] as? String,
          let duration = integer(data["duration"]), duration >= 0, duration <= Int.max / 10000,
          let position = integer(data["position"]),
          let canSeek = flag(data["canSeek"]), let playing = flag(data["playing"])
    else { return false }
    controls()
    seek.isEnabled = canSeek
    loadArtwork(data["cover"] as? String)
    var info: [String: Any] = [
      MPMediaItemPropertyTitle: title,
      MPMediaItemPropertyArtist: data["artist"] as? String ?? "",
      MPMediaItemPropertyAlbumTitle: data["album"] as? String ?? "",
      MPMediaItemPropertyPlaybackDuration: Double(duration) / 1000,
      MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(max(0, min(position, duration))) / 1000,
      MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0,
    ]
    info[MPMediaItemPropertyArtwork] = artwork
    center.nowPlayingInfo = info
    center.playbackState = playing ? .playing : .paused
    return true
  }
}
