import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

import 'catalog.dart';
import 'native.dart';
import 'player.dart';

class Desktop {
  Desktop(this.player, {required this.openSearch});
  final Player player;
  final void Function() openSearch;
  static const channel = MethodChannel('studio.iey.music.flutter/player');
  Track? _track;
  bool _closed = false;
  bool _enabled = true;
  set enabled(bool value) {
    if (_enabled == value) return;
    _enabled = value;
    if (!value) {
      channel.invokeMethod<void>('state');
    } else {
      sync();
    }
  }

  Timer? _save;
  String? _prefs;
  Future<void> attach() async {
    channel.setMethodCallHandler((call) async {
      if (call.method == 'searchMusic') {
        openSearch();
        return;
      }
      if (!_enabled) return;
      switch (call.method) {
        case 'previous':
          await player.step(-1);
        case 'next':
          await player.step(1);
        case 'play':
          if (!player.playing) await player.toggle();
        case 'pause':
          if (player.playing) await player.toggle();
        case 'toggle':
          await player.toggle();
        case 'seek':
          await player.seek(call.arguments as int);
      }
    });
    final saved = await channel.invokeMethod<String>('restore');
    if (_closed) return;
    if (saved != null) {
      try {
        player.restoreSettings(jsonDecode(saved) as Json);
      } on FormatException {
        /* Old settings are replaced on next edit. */
      }
    }
    _prefs = settings;
    player.addListener(sync);
    sync();
  }

  String get settings => jsonEncode({
    'quality': player.quality,
    'remember': player.remember,
    'subtitle': player.subtitle,
    'volume': player.volume,
    'bands': player.bands,
    'balance': player.balance,
  });
  void sync() {
    final value = settings;
    if (value != _prefs) {
      _prefs = value;
      _save?.cancel();
      _save = Timer(
        const Duration(milliseconds: 250),
        () => channel.invokeMethod<void>('save', value),
      );
    }
    if (!_enabled) return;
    final song = player.track;
    if (song == null && _track == null) return;
    _track = song;
    if (player.busy) return;
    final clock = player.clock.value;
    channel.invokeMethod<void>(
      'state',
      song == null
          ? null
          : {
              'title': song.title,
              'artist': song.artist,
              'album': song.album,
              'playing': player.playing,
              'duration': clock.duration,
              'position': clock.position,
            },
    );
  }

  void dispose() {
    _closed = true;
    _save?.cancel();
    channel.setMethodCallHandler(null);
    player.removeListener(sync);
  }
}
