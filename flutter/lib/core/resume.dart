import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

import 'catalog.dart';
import 'player.dart';
import 'native.dart';
import 'preferences.dart';

/// Keep the queue separate from the frequently changing playhead.
class Resume {
  Resume(this.player) {
    player.addListener(save);
    player.clock.addListener(tick);
  }
  static const channel = MethodChannel('studio.iey.music.flutter/player');
  final Player player;
  int? _owner;
  int _generation = 0;
  List<Track>? _saved;
  int? _position;
  Timer? _pending;

  Future<void> switchAccount(int? id, {Preferences? prefs}) async {
    final ticket = ++_generation;
    _pending?.cancel();
    _owner = null;
    _saved = null;
    _position = null;
    if (id == null) return;
    final before = player.selection;
    try {
      final imported = await prefs?.importPlayback(id);
      final data = await channel.invokeMapMethod<String, dynamic>('resume', id);
      if (ticket != _generation) return;
      if (player.remember &&
          data != null &&
          before == player.selection &&
          player.track == null) {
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
        _saved = player.queue;
      } else if (player.remember &&
          data == null &&
          before == player.selection &&
          player.track == null &&
          imported != null &&
          (imported['queue'] as List).isNotEmpty) {
        player.restoreQueue(
          [for (final t in imported['queue']) Track.online(t)],
          imported['index'],
          imported['position'],
          0,
        );
      }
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
          await channel.invokeMethod<void>('forget', owner);
        }
        if (ticket == _generation) _saved = null;
        return;
      }
      final index = player.index;
      await channel.invokeMethod<void>('checkpoint', {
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
