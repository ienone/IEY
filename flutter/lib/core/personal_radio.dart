import 'package:flutter/foundation.dart';

import 'account.dart' show Session, tracks;
import 'catalog.dart';
import 'location.dart';
import 'player.dart';

/// Keep the selected station and the pending songs when Home leaves the tree.
/// Rust owns filtering of repeats and discarded tracks for both entry and refill.
class PersonalRadio extends ChangeNotifier {
  PersonalRadio(this.player) {
    player.addListener(_follow);
    _follow();
  }
  final Player player;
  final discarded = <int>{};
  bool loading = false;
  String? error;
  String mode = 'default';
  int _generation = 0;
  List<Track> _batch = const [];
  int _index = 0;
  Track? get song => _batch.elementAtOrNull(_index);
  bool get active => player.source?.kind == 'fm' && player.track != null;
  PlaySource get source => PlaySource('fm', '私人 FM', RadioMode(mode));

  void _follow() {
    if (!active) return;
    mode = player.source!.radioMode;
    _batch = player.queue;
    _index = player.index;
    error = null;
  }

  void reset() {
    _generation++;
    discarded.clear();
    _batch = const [];
    _index = 0;
    mode = 'default';
    loading = false;
    error = null;
  }

  Future<List<Track>> next({
    required String mode,
    int? current,
    List<Track> played = const [],
    bool fallback = false,
  }) async => tracks(
    await player.request('radio_more', {
      'mode': mode,
      'current_id': current,
      'discarded': discarded.toList(),
      'played': played.map((t) => t.id).whereType<int>().toList(),
      'fallback': fallback,
    }),
  );

  Future<void> prepare({String? station}) async {
    if (loading || (station == null && song != null) || station == mode) return;
    final generation = _generation, selection = player.selection;
    loading = true;
    error = null;
    if (hasListeners) notifyListeners();
    try {
      final fresh = await next(mode: station ?? mode);
      if (generation != _generation ||
          (station != null || active) && selection != player.selection) {
        return;
      }
      if (fresh.isEmpty) {
        error = station == null ? '暂无 FM 曲目' : '这个模式暂时没有推荐';
        return;
      }
      if (station != null) mode = station;
      _batch = fresh;
      _index = 0;
      if (active && station != null) {
        await player.fromSource(source, fresh, at: 0);
      }
    } catch (_) {
      if (generation == _generation) {
        error = station == null ? '私人 FM 加载失败' : '暂时无法切换 FM 模式';
      }
    } finally {
      if (generation == _generation) {
        loading = false;
        notifyListeners();
      }
    }
  }

  Future<void> toggle() async {
    if (active) return player.toggle();
    final before = player.selection;
    await prepare();
    if (player.selection == before && song != null) {
      await player.fromSource(source, _batch, at: _index);
    }
  }

  Future<void> advance(Session session, {bool discard = false}) async {
    final current = song?.id;
    if (loading || current == null || player.roomSelect != null) return;
    final generation = _generation, selection = player.selection;
    bool valid() => generation == _generation && selection == player.selection;
    loading = true;
    error = null;
    notifyListeners();
    try {
      if (discard) {
        await session.change('trash', {
          'id': current,
          'seconds': active ? player.clock.value.position ~/ 1000 : 0,
        });
        if (generation != _generation) return;
        discarded.add(current);
      }
      if (!valid()) return;
      if (active) {
        if (discard) {
          await player.discard(current);
          if (valid() && player.track?.id == current) {
            player.clear();
            _batch = const [];
            error = '暂时没有新的 FM 推荐';
          }
        } else {
          await player.step(1);
        }
        return;
      }
      final played = _batch
          .take(_index + 1)
          .where((s) => !discarded.contains(s.id))
          .toList();
      var pending = _batch
          .skip(_index + 1)
          .where((s) => !discarded.contains(s.id))
          .toList();
      if (discard) {
        _batch = pending;
        _index = 0;
      }
      if (pending.isEmpty) {
        pending = await next(
          mode: mode,
          current: current,
          played: played,
          fallback: true,
        );
        if (!valid()) return;
        if (pending.isEmpty) {
          error = '暂时没有新的 FM 推荐';
          return;
        }
      }
      final ids = pending.map((s) => s.id).toSet();
      played.removeWhere((s) => ids.contains(s.id));
      final past = played.length <= 30
          ? played
          : played.sublist(played.length - 30);
      _batch = [...past, ...pending];
      _index = past.length;
      await player.fromSource(source, _batch, at: _index);
    } finally {
      if (generation == _generation) {
        loading = false;
        notifyListeners();
      }
    }
  }

  @override
  void dispose() {
    _generation++;
    player.removeListener(_follow);
    super.dispose();
  }
}
