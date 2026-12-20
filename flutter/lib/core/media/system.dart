import 'dart:io';

import 'package:flutter/services.dart';

import 'controls.dart';
import 'mpris.dart';

MediaControls systemMediaControls() =>
    Platform.isLinux ? MprisControls() : ChannelMediaControls();

/// macOS MPRemoteCommandCenter and Windows SMTC share this channel.
class ChannelMediaControls implements MediaControls {
  static const _channel = MethodChannel('studio.iey.music.flutter/player');

  @override
  void listen(MediaHandler? handler) {
    if (handler == null) {
      _channel.setMethodCallHandler(null);
      return;
    }
    _channel.setMethodCallHandler((call) {
      final action = MediaAction.values.asNameMap()[call.method];
      if (action == null) throw MissingPluginException(call.method);
      return handler(action, call.arguments as num?);
    });
  }

  @override
  Future<void> update(MediaState? state) => _channel.invokeMethod<void>(
    'state',
    state == null
        ? null
        : {
            'key': state.key,
            'title': state.title,
            'artist': state.artist,
            'album': state.album,
            'cover': state.cover,
            'playing': state.playing,
            'duration': state.duration,
            'position': state.position,
            'canSeek': state.canSeek,
          },
  );
}
