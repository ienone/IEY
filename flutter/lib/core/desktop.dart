import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'desktop_platform.dart';
import 'media/controls.dart';
import 'native.dart';
import 'player.dart';

class Desktop {
  Desktop(
    this.player, {
    required this.openSearch,
    required this.openSettings,
    MediaControls? controls,
    DesktopPlatform? platform,
  }) : _controls = controls ?? (platform ?? desktopPlatform).mediaControls(),
       _platform = platform ?? desktopPlatform;

  final MediaControls _controls;
  final DesktopPlatform _platform;
  final void Function() openSettings;
  final Player player;
  final void Function() openSearch;
  bool _published = false;
  bool _closed = false;
  bool _enabled = true;
  set enabled(bool value) {
    if (_enabled == value) return;
    _enabled = value;
    if (!value) {
      _publish(null);
    } else {
      sync();
    }
  }

  Timer? _save;
  String? _prefs;
  Future<void> _command(MediaAction action, [num? value]) async {
    if (_closed) return;
    if (action == MediaAction.settings) return openSettings();
    if (action == MediaAction.searchMusic) return openSearch();
    if (!_enabled || player.track == null) return;
    switch (action) {
      case MediaAction.previous:
        await player.step(-1);
      case MediaAction.next:
        await player.step(1);
      case MediaAction.play:
        if (!player.playing) await player.toggle();
      case MediaAction.pause:
        if (player.playing) await player.toggle();
      case MediaAction.stop:
        if (player.playing) await player.toggle();
        if (player.canScrub) await player.seek(0);
      case MediaAction.toggle:
        await player.toggle();
      case MediaAction.seek:
        if (value is int && player.canScrub) {
          await player.seek(value.clamp(0, player.clock.value.duration));
        }
      case MediaAction.volume:
        if (value != null && value.isFinite) {
          await player.setVolume(value.clamp(0.0, 1.0).toDouble());
        }
      case MediaAction.settings || MediaAction.searchMusic:
        break;
    }
  }

  // Keep playback usable if preferences cannot be read. The resume service
  // must not infer permission to restore or overwrite the last queue.
  Future<bool> attach() async {
    _controls.listen(_command);
    var loaded = false;
    try {
      final saved = await _platform.audio();
      if (_closed) return false;
      if (saved != null) {
        final value = jsonDecode(saved);
        if (value is! Json) {
          throw const FormatException('Invalid audio settings');
        }
        player.restoreSettings(value);
      }
      loaded = true;
    } on FormatException {
      debugPrint('播放设置格式错误，跳过自动恢复');
    } on PlatformException catch (e) {
      debugPrint('无法读取播放设置 (${e.code})');
    }
    if (_closed) return false;
    _prefs = settings;
    player.addListener(sync);
    sync();
    return loaded;
  }

  String get settings => jsonEncode({
    'quality': player.quality,
    'remember': player.remember,
    'subtitle': player.subtitle,
    'volume': player.volume,
    if (player.volume == 0) 'unmuteVolume': player.audibleVolume,
    'bands': player.bands,
    'balance': player.balance,
  });
  void sync() {
    final value = settings;
    if (value != _prefs) {
      _prefs = value;
      _save?.cancel();
      _save = Timer(const Duration(milliseconds: 250), flush);
    }
    if (!_enabled || player.busy) return;
    final song = player.track;
    if (song == null && !_published) return;
    final clock = player.clock.value;
    _publish(
      song == null
          ? null
          : (
              key: player.order.key(player.index),
              title: song.title,
              artist: song.artist,
              album: song.album,
              cover: mediaArtwork(song.cover),
              playing: player.playing,
              duration: clock.duration,
              position: clock.position,
              canSeek: player.canScrub,
              volume: player.volume,
            ),
    );
  }

  void _publish(MediaState? state) {
    _published = state != null;
    unawaited(
      _controls.update(state).catchError((Object error) {
        // The player stays usable on desktops without a media service.
        debugPrint('系统媒体控制暂不可用 (${error.runtimeType})');
      }),
    );
  }

  Future<void>? _writing;
  Future<void> flush() async {
    if (_save != null) {
      _save?.cancel();
      _save = null;
      _writing = _writeSettings(_prefs!);
    }
    await _writing;
  }

  Future<void> _writeSettings(String value) async {
    try {
      await _platform.audio(value);
    } on PlatformException catch (e) {
      debugPrint('未能保存播放设置 (${e.code})');
      if (_prefs == value) _prefs = null;
    }
  }

  void dispose() {
    _closed = true;
    _save?.cancel();
    _controls.listen(null);
    if (_published) _publish(null);
    player.removeListener(sync);
  }
}
