import 'dart:async';

import 'package:flutter/services.dart';

import 'catalog.dart';
import 'checkpoint.dart';
import 'desktop_platform.dart';
import 'player.dart';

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
  String? _owner;
  int _generation = 0;
  ({List<Track> queue, String revision})? _saved;
  int? _position;
  Timer? _pending;
  bool _hasQueue = false;

  // DesktopPlatform serializes disk operations, so waiting for the latest
  // write also covers an earlier queue replacement or logout.
  Future<void> _writing = Future.value();
  Future<void> forget(int id) {
    final removal = _platform.forget(id.toString());
    _writing = removal.catchError((Object _) {});
    return removal;
  }

  Future<bool> switchAccount(int? id) async {
    final ticket = ++_generation;
    _pending?.cancel();
    _owner = null;
    _saved = null;
    _hasQueue = false;
    _position = null;
    final owner = id?.toString() ?? 'guest';
    final before = player.selection;
    final loaded = settingsReady == null || await settingsReady!;
    if (ticket != _generation || !loaded) return false;
    try {
      if (!player.remember) return false;
      final data = await _platform.resume(owner);
      if (ticket != _generation ||
          !player.remember ||
          before != player.selection ||
          player.track != null) {
        return false;
      }
      if (data != null) {
        final saved = data.queue;
        final cursor = data.cursor;
        final tracks = saved.map(Track.online).toList();
        if (tracks.any((t) => (t.id == null) == (t.path == null))) {
          throw const FormatException('Invalid track identity');
        }
        player.restoreQueue(
          tracks,
          cursor.index,
          cursor.position,
          cursor.mode,
          saved: saved,
          fetched: cursor.fetched,
          origin: switch (cursor.source) {
            null => null,
            {'kind': 'new'} when id == null => const PlaySource(
              'daily',
              '推荐新歌',
            ),
            final source => PlaySource.fromJson(source),
          },
        );
        if (player.track != null) {
          _saved = (queue: player.queue, revision: data.revision);
          _hasQueue = true;
        }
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
        _owner = owner;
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

  Future<void> flush() {
    _pending?.cancel();
    final owner = _owner;
    if (owner == null ||
        (player.remember && player.track == null && !_hasQueue)) {
      return _writing;
    }
    // An explicit flush captures the requested selection even before its
    // decoder is ready. A login can clear the live queue immediately after.
    return _writing = _write(owner);
  }

  Future<void> _write(String owner) async {
    final queue = player.queue;
    final position = player.clock.value.position;
    final saved = _saved;
    final ticket = _generation;
    try {
      if (!player.remember || player.track == null) {
        await _platform.forget(owner);
        if (ticket == _generation) {
          _saved = null;
          _hasQueue = false;
        }
        return;
      }
      final cursor = QueueCursor(
        index: player.index,
        position: position,
        mode: player.mode,
        fetched: player.order.fetched,
        source: player.source?.toJson(),
      );
      if (saved == null || !identical(queue, saved.queue)) {
        // A clear may be queued before this first write completes.
        _hasQueue = true;
        final revision = await _platform.replaceQueue(
          owner,
          player.order.snapshot(),
          cursor,
        );
        if (ticket == _generation) _saved = (queue: queue, revision: revision);
      } else {
        await _platform.moveCursor(owner, saved.revision, cursor);
      }
      if (ticket == _generation) _position = position ~/ 15000;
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
