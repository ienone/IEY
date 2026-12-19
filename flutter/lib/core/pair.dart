import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'catalog.dart';
import 'native.dart';
import 'player.dart';

/// Queue publication and remote playback use the same input ticket as CMP.
/// A slow poll cannot overwrite a later local choice or a newly joined room.
class PairSession extends ChangeNotifier {
  PairSession(this.player, this.session) {
    player.onLocal = publish;
    session.addListener(checkOwner);
  }
  final Player player;
  final Session session;
  Timer? _timer;
  int? _owner;
  String? _room;
  String? get room => _room;
  RoomSync? _sync;
  String? link, error;
  bool busy = false, visible = false;
  int _former = 0, _beats = 0, _epoch = 0;
  Future<void> _pending = Future.value();

  void checkOwner() {
    if (_owner != null && session.id != _owner) reset();
  }

  void reset({String? reason}) {
    ++_epoch;
    _timer?.cancel();
    _sync?.dispose();
    _sync = null;
    _room = link = null;
    error = reason;
    _owner = null;
    _former = _beats = 0;
    busy = false;
    notifyListeners();
  }

  Future<Object?> call(String method, [Json data = const {}]) => send({
    'op': 'pair',
    'owner': _owner,
    'action': {'method': method, 'room': _room, ...data},
  });
  Future<void> connect(String? invitation, {bool restore = false}) async {
    if (busy || session.id == null || link != null) return;
    final epoch = ++_epoch;
    _owner = session.id;
    busy = true;
    error = null;
    notifyListeners();
    try {
      final result = await call(restore ? 'status' : 'connect', {
        'link': invitation,
      }) as Json?;
      if (epoch != _epoch || result == null) return;
      _room = result['room'];
      link = result['link'];
      _sync = RoomSync(_owner!, _room!);
      busy = false;
      if (result['created'] == true && player.track?.id != null) {
        publish('GOTO');
      }
      unawaited(_follow(epoch));
    } catch (e) {
      if (epoch == _epoch) error = e.toString();
    } finally {
      if (epoch == _epoch) {
        busy = false;
        notifyListeners();
      }
    }
  }

  Future<void> leave() async {
    if (busy || link == null) return;
    final epoch = _epoch;
    busy = true;
    notifyListeners();
    try {
      await _pending;
      if (epoch != _epoch) return;
      await call('leave');
      if (epoch == _epoch) reset();
    } catch (e) {
      if (epoch == _epoch) {
        busy = false;
        error = e.toString();
        notifyListeners();
      }
    }
  }

  int get now => DateTime.now().millisecondsSinceEpoch;
  Json get state => {
    'song': player.track?.id ?? 0,
    'playing': player.playing,
    'progress': player.clock.value.position,
  };
  void publish(String action) {
    final sync = _sync, song = player.track?.id;
    if (sync == null || song == null || busy) return;
    final epoch = _epoch;
    final data = {...state, 'action': action, 'former': _former};
    _former = song;
    sync.call('begin');
    _pending = _pending.then((_) async {
      if (epoch != _epoch) return;
      try {
        if (sync.pending > 1 && player.track?.id != song) return;
        final plan = sync.call('outgoing', {
          'song': song,
          'order': player.queue
              .map((s) => s.id)
              .whereType<int>()
              .take(1000)
              .toList(),
          'now': now,
        }) as Json;
        final ids = (plan['queue'] as List?)?.cast<int>();
        final progress =
            player.track?.id == song &&
                player.playing &&
                sync.pending == 1 &&
                (action == 'GOTO' || action == 'PLAY')
            ? player.clock.value.position
            : data['progress'];
        await call('send', {
          ...data,
          'progress': progress,
          'sequence': plan['sequence'],
          'ids': ?ids,
        });
        if (epoch != _epoch) return;
        if (ids != null) sync.publish(ids);
        if (error != null) {
          error = null;
          notifyListeners();
        }
      } catch (e) {
        if (epoch == _epoch) {
          error = e.toString();
          notifyListeners();
        }
      } finally {
        if (epoch == _epoch) sync.call('finish');
      }
    });
  }

  Future<void> addSongs(List<Track> songs) async {
    final sync = _sync, current = player.track, original = player.queue;
    if (sync == null) throw const MusicError('双人房间已结束');
    if (current?.id == null) throw const MusicError('请先播放一首在线歌曲');
    if (original.any((s) => s.id == null)) {
      throw const MusicError('双人房队列仅支持在线歌曲');
    }
    if (sync.pending != 0) throw const MusicError('正在同步播放队列，请稍后再试');
    final existing = original.map((s) => s.id).toSet();
    final next = [
      ...original,
      for (final s in songs)
        if (existing.add(s.id)) s,
    ];
    if (next.length > 1000) throw const MusicError('双人房队列最多支持 1000 首，请减少所选歌曲');
    final ids = [for (final s in next) s.id!];
    if (listEquals(ids, sync.order)) return;
    final ticket = sync.call('begin');
    try {
      await call('queue', {
        'song': current!.id,
        'ids': ids,
        'sequence': sync.call('sequence', {'now': now}),
      });
      if (sync != _sync) return;
      if (sync.ticket != ticket || !identical(original, player.queue)) {
        throw const MusicError('播放队列已变更，请重新确认');
      }
      if (next.length != original.length) player.adoptQueue(next);
      sync.publish(ids);
    } finally {
      if (sync == _sync) sync.call('finish');
    }
  }

  Future<void> _follow(int epoch) async {
    if (epoch != _epoch) return;
    final watch = Stopwatch()..start();
    final interval = visible ? 1200 : 2800;
    final sync = _sync!;
    if (!busy &&
        sync.pending == 0 &&
        !player.busy &&
        player.track?.path == null) {
      await _poll(sync);
    }
    if (epoch == _epoch) {
      _timer = Timer(
        Duration(
          milliseconds: math.max(
            interval ~/ 2,
            interval - watch.elapsedMilliseconds,
          ),
        ),
        () => _follow(epoch),
      );
    }
  }

  Future<void> _poll(RoomSync sync) async {
    final ticket = sync.ticket, selection = player.selection;
    bool current() => sync == _sync && !busy && sync.applicable(ticket);
    try {
      final result = await call('poll', {
        ...state,
        'ids': sync.order,
        'known': player.queue
            .map((s) => s.id)
            .whereType<int>()
            .take(1000)
            .toList(),
        'beat': ++_beats % 5 == 0,
      }) as Json;
      if (!current() || player.busy || selection != player.selection) return;
      if (result['ended'] == true) {
        reset(reason: '一起听房间已结束');
        return;
      }
      final order = (result['order'] as List).cast<int>();
      final command = result['play'] as Json?;
      final plan = sync.call('poll', {
        'ticket': ticket,
        'ids': order,
        'sender': command?['sender'] ?? 0,
        'sequence': command?['sequence'] ?? 0,
      }) as Json?;
      if (plan == null) return;
      final change = plan['changed'] == true;
      final play = command != null && plan['play'] == true;
      if (change || play) {
        final known = {
          for (final t in [...player.queue, ...tracks(result['tracks'])])
            t.id: t,
        };
        final rows = change
            ? [
                for (final id in order)
                  if (known[id] != null) known[id]!,
              ]
            : [...player.queue];
        if (change) {
          sync.publish(order);
          player.adoptQueue(rows);
        }
        if (play) {
          final song = known[command['song']];
          if (song == null) throw const MusicError('暂时无法同步这首歌');
          final pos = sync.call('position', {
            ...command,
            'now': now,
            'duration': song.duration,
          }) as int;
          final playing = command['playing'] as bool;
          if (player.track?.id == song.id && player.canSeek) {
            await player.align(pos, playing);
          } else {
            if (!rows.any((t) => t.id == song.id)) rows.add(song);
            await player.select(
              rows,
              rows.indexWhere((t) => t.id == song.id),
              remote: true,
              start: pos,
              play: playing,
            );
          }
          if (!current()) return;
          if (player.error != null) throw MusicError(player.error!);
        }
      }
      if (command != null && current()) {
        sync.call('acknowledge', {
          'ticket': ticket,
          'sequence': command['sequence'],
        });
      }
      if (error != null) {
        error = null;
        notifyListeners();
      }
    } catch (e) {
      if (current()) {
        error = e.toString();
        notifyListeners();
      }
    }
  }

  @override
  void dispose() {
    ++_epoch;
    player.onLocal = null;
    session.removeListener(checkOwner);
    _timer?.cancel();
    _sync?.dispose();
    _sync = null;
    super.dispose();
  }
}
