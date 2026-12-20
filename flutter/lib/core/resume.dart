import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

import 'catalog.dart';
import 'desktop_platform.dart';
import 'native.dart';
import 'player.dart';
import 'preferences.dart';

/// Keep the queue separate from the frequently changing playhead.
class Resume {
  Resume(this.player, {DesktopPlatform? platform, this.settingsReady})
    : _platform = platform ?? desktopPlatform {
    player.addListener(save);
    player.clock.addListener(tick);
  }
  final Player player;
  final DesktopPlatform _platform;
  final Future<bool>? settingsReady;
  int? _owner;
  int _generation = 0;
  List<Track>? _saved;
  int? _position;
  Timer? _pending;

  Future<bool> switchAccount(int? id, {Preferences? prefs}) async {
    final ticket = ++_generation;
    _pending?.cancel();
    _owner = null;
    _saved = null;
    _position = null;
    if (id == null) return false;
    final before = player.selection;
    final loaded = settingsReady == null || await settingsReady!;
    if (ticket != _generation || !loaded) return false;
    try {
      if (!player.remember) return false;
      final imported = await prefs?.importPlayback(id);
      if (ticket != _generation) return false;
      final data = await _platform.resume(id);
      if (ticket != _generation ||
          !player.remember ||
          before != player.selection ||
          player.track != null) {
        return false;
      }
      if (data != null) {
        final saved = (jsonDecode(data['queue']) as List).cast<Json>();
        player.restoreQueue(
          saved.map(Track.online).toList(),
          data['index'],
          data['position'],
          data['mode'],
          saved: saved,
          fetched: data['fetched'],
          origin: data['source'] == null
              ? null
              : PlaySource.fromJson(jsonDecode(data['source'])),
        );
        if (player.track != null) _saved = player.queue;
      } else if (imported != null && (imported['queue'] as List).isNotEmpty) {
        player.restoreQueue(
          [for (final t in imported['queue']) Track.online(t)],
          imported['index'],
          imported['position'],
          0,
        );
      }
      return player.track != null;
    } on PlatformException {
      // A missing or unreadable local checkpoint must not block login.
    } on FormatException {
      // Discard incomplete local data on the next selection.
    } on TypeError {
      // Skip incompatible versions of the checkpoint.
    } finally {
      if (ticket == _generation) {
        _owner = id;
        save();
      }
    }
    return false;
  }

  void tick() {
    if (_owner != null &&
        player.playing &&
        player.remember &&
        player.track != null &&
        _position != player.clock.value.position ~/ 15000) {
      save();
    }
  }

  void save() {
    if (_owner == null || player.busy) return;
    _pending?.cancel();
    _pending = Timer(const Duration(milliseconds: 180), flush);
  }

  Future<void> flush() async {
    _pending?.cancel();
    final owner = _owner;
    if (owner == null || player.busy) return;
    final queue = player.queue;
    final position = player.clock.value.position;
    final retain = player.remember && player.track != null;
    final updated = queue != _saved;
    final ticket = _generation;
    try {
      if (!retain) {
        if (_saved != null || !player.remember) {
          await _platform.forget(owner);
        }
        if (ticket == _generation) _saved = null;
        return;
      }
      final index = player.index;
      await _platform.checkpoint({
        'owner': owner,
        'index': index,
        'position': position,
        'mode': player.mode,
        'fetched': player.order.fetched,
        if (player.source != null)
          'source': jsonEncode(player.source!.toJson()),
        if (updated) 'queue': jsonEncode(player.order.snapshot()),
      });
      if (ticket == _generation) {
        _saved = queue;
        _position = position ~/ 15000;
      }
    } on PlatformException {
      if (ticket == _generation) _saved = null;
    }
  }

  void dispose() {
    _pending?.cancel();
    ++_generation;
    _owner = null;
    player.removeListener(save);
    player.clock.removeListener(tick);
  }
}
