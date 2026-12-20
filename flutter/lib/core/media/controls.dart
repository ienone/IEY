/// A queue occurrence is the handle for system seek requests. Never expose
/// local paths, account identifiers or stream URLs to desktop media clients.
typedef MediaState = ({
  int key,
  String title,
  String artist,
  String album,
  String? cover,
  bool playing,
  int duration,
  int position,
  bool canSeek,
  double volume,
});

String? mediaArtwork(String? cover) {
  final url = Uri.tryParse(cover ?? '');
  if (url == null ||
      !{'https', 'http'}.contains(url.scheme) ||
      !url.host.endsWith('.music.126.net') ||
      url.userInfo.isNotEmpty ||
      url.hasPort) {
    return null;
  }
  return url.replace(scheme: 'https').toString();
}

enum MediaAction {
  play,
  pause,
  stop,
  toggle,
  previous,
  next,
  seek,
  volume,
  settings,
  searchMusic,
}

typedef MediaHandler = Future<void> Function(MediaAction action, [num? value]);

abstract interface class MediaControls {
  void listen(MediaHandler? handler);
  Future<void> update(MediaState? state);
}
