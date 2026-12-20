import Cocoa
import FlutterMacOS
import MediaPlayer

class MainFlutterWindow: NSWindow {
  private var channel: FlutterMethodChannel!
  private var registered = false
  private var fileAccess = [String: URL]()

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
      case "project":
        let paths = ["home": "", "releases": "/releases", "issues": "/issues", "latest": "/releases/latest"]
        guard let key = call.arguments as? String, let path = paths[key],
              let url = URL(string: "https://github.com/ienone/IEY" + path)
        else { result(false); return }
        result(NSWorkspace.shared.open(url))
      case "version":
        result(Bundle.main.object(forInfoDictionaryKey: "IEYProductVersion") as? String)
      case "musicAccess":
        result(self.libraryAccess(call.arguments as? [String]))
      case "preferences":
        if let value = call.arguments as? String {
          UserDefaults.standard.set(value, forKey: "preferences")
          result(nil)
        } else {
          result(UserDefaults.standard.string(forKey: "preferences"))
        }
      case "restore":
        result(UserDefaults.standard.string(forKey: "audioSettings"))
      case "save":
        UserDefaults.standard.set(call.arguments as? String, forKey: "audioSettings")
        result(nil)
      case "resume", "forget", "checkpoint":
        self.playbackSession(call, result)
      case "state":
        self.update(call.arguments as? [String: Any])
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
    channel.invokeMethod("searchMusic", arguments: nil)
  }

  @objc func restoreMain() {
    if isMiniaturized { deminiaturize(nil) }
    makeKeyAndOrderFront(nil)
  }

  private let storage = DispatchQueue(label: "studio.iey.music.queue", qos: .utility)

  private func playbackSession(_ call: FlutterMethodCall, _ result: @escaping FlutterResult) {
    let data = call.arguments as? [String: Any]
    guard let owner = (data?["owner"] ?? call.arguments) as? Int else {
      result(FlutterError(code: "owner", message: nil, details: nil))
      return
    }
    storage.async {
      do {
        let files = FileManager.default
        let dir = try files.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                appropriateFor: nil, create: true)
        let key = "queue-\(owner)"
        let url = dir.appendingPathComponent(key)
        let prefs = UserDefaults.standard
        var reply: [String: Any]?
        if call.method == "forget" {
          prefs.removeObject(forKey: key)
          if files.fileExists(atPath: url.path) { try files.removeItem(at: url) }
        } else if call.method == "resume" {
          if var cursor = prefs.dictionary(forKey: key) {
            cursor["queue"] = try String(contentsOf: url, encoding: .utf8)
            reply = cursor
          }
        } else if var cursor = data {
          if let queue = cursor.removeValue(forKey: "queue") as? String {
            try queue.write(to: url, atomically: true, encoding: .utf8)
          }
          prefs.set(cursor, forKey: key)
        }
        let value = reply
        DispatchQueue.main.async { result(value) }
      } catch {
        DispatchQueue.main.async { result(FlutterError(code: "storage", message: nil, details: nil)) }
      }
    }
  }

  private var artworkURL: URL?
  private var artwork: MPMediaItemArtwork?
  private var artworkTask: URLSessionDataTask?

  private func loadArtwork(_ cover: String?) {
    let url = cover.flatMap(URL.init(string:))
    guard url != artworkURL else { return }
    artworkTask?.cancel()
    artworkURL = url
    artwork = nil
    guard let url, url.scheme == "https", url.host?.hasSuffix(".music.126.net") == true else { return }
    artworkTask = URLSession.shared.dataTask(with: url) { [weak self] data, _, _ in
      guard let data else { return }
      DispatchQueue.main.async {
        guard let self, self.artworkURL == url, let image = NSImage(data: data) else { return }
        let art = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
        self.artwork = art
        MPNowPlayingInfoCenter.default().nowPlayingInfo?[MPMediaItemPropertyArtwork] = art
      }
    }
    artworkTask?.resume()
  }

  private var handlers = [(MPRemoteCommand,Any)]()
  private func controls() {
    guard !registered else { return }
    registered = true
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
      handlers.append((command,token))
    }
  }

  private func update(_ state: [String: Any]?) {
    let center = MPNowPlayingInfoCenter.default()
    guard let data = state, let title = data["title"] as? String else {
      for (command, token) in handlers { command.removeTarget(token) }
      handlers.removeAll()
      loadArtwork(nil)
      registered = false
      center.playbackState = .stopped
      center.nowPlayingInfo = nil
      return
    }
    controls()
    MPRemoteCommandCenter.shared().changePlaybackPositionCommand.isEnabled =
      data["canSeek"] as? Bool ?? false
    let artist = data["artist"] as? String ?? ""
    let playing = data["playing"] as? Bool ?? false
    loadArtwork(data["cover"] as? String)
    var info: [String: Any] = [
      MPMediaItemPropertyTitle: title, MPMediaItemPropertyArtist: artist,
      MPMediaItemPropertyAlbumTitle: data["album"] as? String ?? "",
      MPMediaItemPropertyPlaybackDuration: ((data["duration"] as? NSNumber)?.doubleValue ?? 0) / 1000,
      MPNowPlayingInfoPropertyElapsedPlaybackTime: ((data["position"] as? NSNumber)?.doubleValue ?? 0) / 1000,
      MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0
    ]
    info[MPMediaItemPropertyArtwork] = artwork
    center.nowPlayingInfo = info
    center.playbackState = playing ? .playing : .paused
  }
}
