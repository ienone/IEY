import 'dart:async';

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'native.dart';
import 'player.dart';

/// One connection belongs to the current account, independent of which page
/// is visible. A newer local change supersedes any poll still in flight.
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
  String? link;
  bool busy = false;
  String? error;
  int _last = 0, _sent = 0, _former = 0, _beats = 0, _epoch = 0;
  bool _polling = false;
  Future<void> _pending = Future.value();
  int _writes = 0;
  List<int> _sentIds = [];

  List<int> get ids {
    final result = player.queue
        .map((t) => t.id)
        .whereType<int>()
        .take(1000)
        .toList();
    final id = player.track?.id;
    if (id != null && !result.contains(id)) {
      if (result.length == 1000) result.removeLast();
      result.add(id);
    }
    return result;
  }

  void checkOwner() {
    if (_owner != null && session.id != _owner) reset();
  }

  void reset() {
    ++_epoch;
    _timer?.cancel();
    _room = link = error = null;
    _owner = null;
    _last = _former = _beats = _sent = 0;
    _sentIds = [];
    busy = false;
    notifyListeners();
  }

  Future<Object?> call(String method, [Json data = const {}]) => send({
    'op': 'pair',
    'owner': _owner,
    'action': {'method': method, 'room': _room, ...data},
  });
  Future<void> connect(String? invitation) async {
    if (busy || session.id == null || link != null) return;
    final epoch = ++_epoch;
    _owner = session.id;
    busy = true;
    error = null;
    notifyListeners();
    try {
      final result = await call('connect', {'link': invitation}) as Json;
      if (epoch != _epoch) return;
      _room = result['room'];
      link = result['link'];
      _timer = Timer.periodic(const Duration(seconds: 2), (_) => poll());
      busy = false;
      notifyListeners();
      if (result['created'] == true && player.track?.id != null) {
        publish('GOTO');
      } else {
        unawaited(poll());
      }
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
    final epoch = ++_epoch;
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

  Json get state => {
    'song': player.track?.id ?? 0,
    'playing': player.playing,
    'progress': player.clock.value.position,
  };

  void publish(String action) {
    if (link == null || player.track?.id == null || busy) return;
    final epoch = ++_epoch;
    _sent = DateTime.now().millisecondsSinceEpoch.clamp(
      _sent + 2,
      0x7fffffffffffffff,
    );
    final order = ids;
    final data = {
      ...state,
      'action': action,
      'former': _former,
      'sequence': _sent,
    };
    _former = player.track!.id!;
    _writes++;
    _pending = _pending
        .then((_) async {
          if (epoch != _epoch) return;
          try {
            await call('send', {
              ...data,
              if (!listEquals(order, _sentIds)) 'ids': order,
            });
            if (epoch == _epoch) {
              _sentIds = order;
              error = null;
              notifyListeners();
            }
          } catch (e) {
            if (epoch == _epoch) {
              error = e.toString();
              notifyListeners();
            }
          }
        })
        .whenComplete(() {
          _writes--;
        });
  }

  Future<void> poll() async {
    if (busy || _polling || _writes > 0 || player.busy || link == null) return;
    _polling = true;
    final epoch = _epoch;
    final selection = player.selection;
    bool current() =>
        epoch == _epoch && selection == player.selection && !player.busy;
    try {
      final result = await call('poll', {
        ...state,
        'ids': ids,
        'beat': _beats++ % 5 == 0,
        'last': _last,
        'local': _sent > 0,
      }) as Json;
      if (!current()) return;
      final known = {
        for (final t in [...player.queue, ...tracks(result['tracks'])]) t.id: t,
      };
      final order = (result['order'] as List).cast<int>();
      final command = result['play'] as Json?;
      final song = command?['song'] as int?;
      final rows = [
        for (final id in order.isEmpty ? ids : order)
          if (known[id] != null) known[id]!,
      ];
      if (song != null) {
        if (known[song] == null) throw const MusicError('暂时无法同步这首歌');
        if (!rows.any((t) => t.id == song)) rows.add(known[song]!);
        final at = rows.indexWhere((t) => t.id == song);
        final pos = command!['progress'] as int;
        final play = command['playing'] as bool;
        _former = song;
        if (player.track?.id == song && player.canSeek) {
          player.adoptQueue(rows);
          await player.align(pos, play);
        } else {
          await player.select(rows, at, remote: true, start: pos, play: play);
        }
        if (epoch != _epoch) return;
        if (player.error != null) throw MusicError(player.error!);
        _last = command['sequence'];
      } else if (order.isNotEmpty) {
        player.adoptQueue(rows);
      }
      _sentIds = order.isEmpty ? ids : order;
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
      _polling = false;
    }
  }

  @override
  void dispose() {
    ++_epoch;
    player.onLocal = null;
    session.removeListener(checkOwner);
    _timer?.cancel();
    super.dispose();
  }
}
