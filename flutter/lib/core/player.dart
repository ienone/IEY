import 'dart:async';
import 'dart:math' show Random;

import 'package:flutter/foundation.dart';

import 'catalog.dart';
import 'account.dart' show library, tracks;
import 'native.dart';
import 'lyrics.dart';
import 'timeline.dart';
export 'timeline.dart' show PlaySource;

typedef Clock = ({int position, int duration});

class Player extends ChangeNotifier {
  final clock = ValueNotifier<Clock>((position: 0, duration: 0));
  final order = PlaybackQueue();
  List<Track> get queue => order.songs;
  PlaySource? get source => order.source;
  int get index => order.slot;
  int get mode => order.mode;
  Track? get track => index < 0 ? null : queue[index];
  bool _playing = false, _busy = false, _ready = false;
  bool get playing => _playing;
  bool get busy => _busy;
  bool get canSeek => _ready && !_busy;
  bool get canScrub =>
      !_busy && track != null && clock.value.duration > 0 && roomSelect == null;
  String? error;
  Json format = {};
  bool get trial => format['end'] != null;
  int get _origin => format['origin'] ?? 0;
  int _seekTarget(int absolute) =>
      absolute
          .clamp(format['start'] ?? 0, format['end'] ?? 0x7fffffffffffffff)
          .toInt() -
      _origin;

  double volume = .65;
  String quality = 'standard';
  final bands = List<int>.filled(5, 0);
  int balance = 0;

  Timer? _sleep;
  DateTime? stopAt;

  bool remember = true;
  final lyrics = LyricSource();
  String subtitle = 'translation';
  bool get translations => subtitle == 'translation' || subtitle == 'both';
  bool get romanization => subtitle == 'romanization' || subtitle == 'both';
  void setDetails({bool? translation, bool? reading}) {
    final showTranslation = translation ?? translations;
    final showReading = reading ?? romanization;
    subtitle = showTranslation
        ? (showReading ? 'both' : 'translation')
        : (showReading ? 'romanization' : 'original');
    notifyListeners();
  }

  void setRemember(bool value) {
    remember = value;
    notifyListeners();
  }

  void restoreQueue(
    List<Track> rows,
    int slot,
    int position,
    int savedMode, {
    PlaySource? origin,
    List<Json>? saved,
    int? fetched,
  }) {
    if (track != null || slot < 0 || slot >= rows.length) return;
    final duration = rows[slot].duration;
    order.mode = savedMode.clamp(0, 3);
    order.replace(rows, slot, origin, saved: saved, loaded: fetched);
    clock.value = (
      position: position >= 0 && (duration == 0 || position < duration)
          ? position
          : 0,
      duration: duration,
    );
    notifyListeners();
  }

  void restoreSettings(Json data) {
    remember = data['remember'] != false;
    if (const [
      'translation',
      'romanization',
      'original',
      'both',
    ].contains(data['subtitle'])) {
      subtitle = data['subtitle'];
    }
    if (data['volume'] case num v) volume = v.clamp(0.0, 1.0).toDouble();
    if (data['bands'] case List values
        when values.length == bands.length && values.every((v) => v is int)) {
      for (var i = 0; i < bands.length; i++) {
        bands[i] = (values[i] as int).clamp(-12, 12);
      }
    }
    if (data['balance'] case int v) balance = v.clamp(-100, 100);
    if (const [
      'standard',
      'higher',
      'exhigh',
      'lossless',
      'hires',
      'jyeffect',
      'sky',
      'vivid',
      'jymaster',
    ].contains(data['quality'])) {
      quality = data['quality'];
    }
    notifyListeners();
  }

  Future<String?> setQuality(String value) async {
    quality = value;
    notifyListeners();
    if (busy || !_ready || track?.id == null || format['quality'] == value) {
      return null;
    }
    final running = playing;
    String? note;
    await _run((revision) async {
      final response = await send({
        'op': 'load',
        'id': track!.id,
        'quality': value,
        'previous': format['quality'],
        'trial': trial,
      });
      if (revision != _revision) return;
      final next = response as Json;
      if (next['kept'] case String reason) {
        note = reason;
        return;
      }
      final target = clock.value.position;
      format = next;
      await send({'op': 'volume', 'level': volume});
      if (revision != _revision) return;
      await applyEq();
      if (revision != _revision) return;
      final ms = _seekTarget(target);
      if (ms > 0) await send({'op': 'seek', 'ms': ms});
      if (running && revision == _revision) await send({'op': 'play'});
    });
    return note ?? error;
  }

  void sleep(int minutes) {
    sleepAfterSong = false;
    _sleep?.cancel();
    stopAt = minutes == 0
        ? null
        : DateTime.now().add(Duration(minutes: minutes));
    if (minutes > 0) {
      _sleep = Timer(Duration(minutes: minutes), () async {
        stopAt = null;
        await _pending;
        if (_playing) await toggle();
      });
    }
    notifyListeners();
  }

  Future<void> applyEq() async {
    notifyListeners();
    if (_ready) await send({'op': 'eq', 'bands': bands, 'balance': balance});
  }

  Future<void> cycle() async {
    if (track == null || roomSelect != null) return;
    order.changeMode((mode + 1) % 4);
    _edited();
  }

  bool owns(PlaySource origin) =>
      track != null && source?.matches(origin) == true;

  bool currentRow(PlaySource origin, List<Track> rows, int at) {
    final current = track;
    if (current == null || !_same(current, rows[at])) return false;
    if (!owns(origin)) return true;
    final pos = order.position(index);
    if (pos == at) return true;
    if (pos >= rows.length && origin.kind == 'playlist') return false;
    return (pos < 0 || pos >= rows.length || !_same(current, rows[pos])) &&
        rows.indexWhere((t) => _same(current, t)) == at;
  }

  static bool _same(Track a, Track b) =>
      a.id != null ? a.id == b.id : a.path == b.path;

  // A section button controls its queue. A row selects that occurrence,
  // even after a shuffle or a manual move.
  Future<void> fromSource(
    PlaySource origin,
    List<Track> rows, {
    int? at,
    bool shuffle = false,
    List<int> remaining = const [],
  }) async {
    if (!shuffle && at == null && owns(origin)) return toggle();
    if (rows.isEmpty) return;
    if (roomSelect != null) return roomSelect!(rows[at ?? 0]);
    if (!shuffle && at != null && owns(origin)) {
      if (currentRow(origin, rows, at)) return toggle();
      if (order.fetched >= rows.length) {
        for (int i = 0; i < queue.length; i++) {
          if (order.position(i) == at && _same(rows[at], queue[i])) {
            return select(queue, i);
          }
        }
      }
    }
    if (shuffle) order.mode = 2;
    final slot = shuffle ? Random().nextInt(rows.length) : at ?? 0;
    order.replace(rows, slot, origin);
    final ticket = order.version;
    await select(queue, index);
    // The list page may already be gone. Finish loading for this queue only.
    try {
      for (
        var i = 0;
        i < remaining.length && ticket == order.version;
        i += 500
      ) {
        final ids = remaining.skip(i).take(500).toList();
        final page = tracks(await library('playlist_songs', {'ids': ids}));
        if (ticket != order.version) return;
        order.append(page);
        _edited();
      }
    } catch (_) {
      if (ticket == order.version) {
        error = '部分歌曲未能加载，请重新打开歌单';
        notifyListeners();
      }
    }
  }

  void appendPage(List<Track> expected, List<Track> page) {
    if (!identical(queue, expected) || page.isEmpty) return;
    order.append(page);
    _edited();
  }

  bool enqueue(Track song, {bool next = false}) {
    if (roomSelect != null) {
      roomSelect!(song);
      return false;
    }
    final empty = track == null;
    if (!order.enqueue(song, next)) return false;
    if (empty) {
      selection++;
      clock.value = (position: 0, duration: song.duration);
    }
    _edited();
    return true;
  }

  void _edited() {
    notifyListeners();
    onLocal?.call('PROGRESS');
  }

  void removeCurrent() {
    if (queue.length <= 1) {
      clear();
      return;
    }
    final rows = [...queue]..removeAt(index);
    final next = index % rows.length;
    final snapshot = order.snapshot()..removeAt(index);
    for (final row in snapshot) {
      row.remove('originalIndex');
    }
    order.replace(rows, next, source, saved: snapshot, loaded: order.fetched);
    select(queue, index);
  }

  void clearPending() {
    order.clearPending();
    _edited();
  }

  void reorder(int from, int to) {
    if (order.move(from, to)) _edited();
  }

  VoidCallback? removePending(int at) {
    final undo = order.remove(at);
    if (undo == null) return null;
    _edited();
    return () {
      if (undo()) _edited();
    };
  }

  void clear() {
    if (track == null) return;
    ++_revision;
    _ticker?.cancel();
    _sleep?.cancel();
    stopAt = null;
    lyrics.clear();
    order.clear();
    _discarded.clear();
    _refill = null;
    format = {};
    sleepAfterSong = false;

    _playing = _ready = _busy = false;
    _pending = _pending
        .then((_) async {
          if (readClock()?['playing'] == true) await send({'op': 'pause'});
        })
        .catchError((Object _) {});
    notifyListeners();
  }

  Timer? _ticker;
  Future<void> _pending = Future.value();
  int _revision = 0;
  int selection = 0;
  ValueChanged<Track>? onPlayed;
  ValueChanged<int>? listened;
  void Function(Track, int)? onFinish;
  int _heard = 0;
  int? _previous;
  bool _recorded = false;
  bool sleepAfterSong = false;
  void afterSong() {
    sleep(0);
    sleepAfterSong = true;
    notifyListeners();
  }

  VoidCallback? roomEnded;
  Future<void> Function(Track)? roomSelect;
  Future<void> Function()? roomToggle;
  void _advance() {
    _ticker?.cancel();
    if (track case final song?) onFinish?.call(song, _heard ~/ 1000);
    _heard = 0;
    if (sleepAfterSong ||
        (mode == 3 && index == queue.length - 1 && roomEnded == null)) {
      sleepAfterSong = false;
      _playing = _ready = false;
      _ticker?.cancel();
      clock.value = (position: 0, duration: clock.value.duration);
      notifyListeners();
      return;
    }
    if (roomEnded != null) {
      _playing = false;
      roomEnded!();
      notifyListeners();
    } else {
      unawaited(step(mode == 1 && source?.kind != 'fm' ? 0 : 1));
    }
  }

  void Function(String action)? onLocal;

  // Serialise decoder commands. A new selection invalidates both queued work
  // and the auto-play that would follow a slow network load.
  Future<void> _run(Future<void> Function(int) task, {String? command}) {
    final revision = ++_revision;
    _ticker?.cancel();
    error = null;
    _busy = true;
    notifyListeners();
    return _pending = _pending.then((_) async {
      if (revision != _revision) return;
      try {
        await task(revision);
        if (revision == _revision && _sample()) {
          _advance();
        } else if (revision == _revision && command != null) {
          onLocal?.call(command);
        }
      } catch (e) {
        if (revision != _revision) return;
        error = e is MusicError ? e.message : '播放失败，请重试';
        _playing = _ready = false;
      } finally {
        if (revision == _revision) {
          _busy = false;
          if (_playing) {
            _ticker = Timer.periodic(
              const Duration(milliseconds: 250),
              (_) => _tick(),
            );
          }
          notifyListeners();
        }
      }
    });
  }

  bool _sample() {
    final state = readClock();
    if (state == null) return false;
    if (state['failed'] == true) throw const MusicError('音频解码失败，请重新播放');
    _playing = state['playing'];
    final current = (state['position'] as int) + _origin;
    if (_previous case final last?) {
      final delta = current - last;
      if (delta > 0 && delta <= 2000) {
        _heard += delta;
        listened?.call(delta);
      }
    }
    _previous = _playing ? current : null;
    if (_playing && !_recorded) {
      _recorded = true;
      onPlayed?.call(track!);
    }
    clock.value = (
      position: trial ? current.clamp(0, format['end']).toInt() : current,
      duration: trial
          ? (track!.duration > format['end'] ? track!.duration : format['end'])
          : (state['duration'] as int? ?? track!.duration),
    );
    if (trial && current >= format['end']) {
      if (_playing) _pendingPause();
      return true;
    }
    return state['ended'] as bool;
  }

  void _pendingPause() {
    _playing = false;
    _ticker?.cancel();
    _pending = _pending.then((_) async {
      try {
        await send({'op': 'pause'});
      } on MusicError catch (e) {
        error = e.message;
      }
    });
  }

  void _tick() {
    try {
      if (_sample()) {
        _advance();
      } else if (!_playing) {
        _ticker?.cancel();
        notifyListeners();
      }
    } on MusicError catch (e) {
      _ticker?.cancel();
      error = e.message;
      _playing = _ready = false;
      notifyListeners();
    }
  }

  void adoptQueue(List<Track> rows) {
    final i = rows.indexWhere((s) => s.id == track?.id);
    if (i < 0) return;
    order.mode = 0;
    order.replace(rows, i, null);
    notifyListeners();
  }

  Future<void> select(
    List<Track> rows,
    int slot, {
    bool remote = false,
    int start = 0,
    bool play = true,
  }) {
    if (!remote && roomSelect != null) return roomSelect!(rows[slot]);
    _recorded = false;
    _heard = 0;
    _previous = null;
    selection++;
    if (!identical(rows, queue)) {
      if (remote) order.mode = 0;
      order.replace(rows, slot, null);
    } else {
      order.select(slot);
    }
    final song = track!;
    format = {};
    _ready = _playing = false;
    clock.value = (position: 0, duration: song.duration);
    return _run((revision) async {
      if (readClock()?['playing'] == true) await send({'op': 'pause'});
      if (revision != _revision) return;
      final response = await send(
        song.path == null
            ? {'op': 'load', 'id': song.id, 'quality': quality}
            : {'op': 'file', 'path': song.path},
      );
      if (revision != _revision) return;
      format = response as Json? ?? {};
      await send({'op': 'volume', 'level': volume});
      if (revision != _revision) return;
      _ready = true;
      if (bands.any((b) => b != 0) || balance != 0) await applyEq();
      if (revision != _revision) return;
      final initial = _seekTarget(start);
      if (initial > 0) await send({'op': 'seek', 'ms': initial});
      if (play && revision == _revision) await send({'op': 'play'});
      if (revision == _revision &&
          source?.kind == 'fm' &&
          index >= queue.length - 2 &&
          roomSelect == null) {
        _refill = _more(false);
      }
    }, command: remote ? null : 'GOTO');
  }

  final _discarded = <int>{};
  Future<void>? _refill;
  Future<void> discard(int id) async {
    _discarded.add(id);
    if (source?.kind != 'fm') return;
    final at = queue.indexWhere((s) => s.id == id);
    if (at < 0) return;
    if (at == index) await step(1);
    if (at < queue.length && queue[at].id == id && index != at) {
      final rows = [...queue]..removeAt(at);
      order.replace(rows, at < index ? index - 1 : index, source);
      _edited();
    }
  }

  Future<void> _more(bool fallback) async {
    final before = queue;
    final station = source;
    if (station?.kind != 'fm' || track?.id == null || roomSelect != null) {
      return;
    }
    try {
      final rows = tracks(
        await library('radio_more', {
          'mode': station!.args['mode'] ?? 'default',
          'current_id': track!.id,
          'discarded': _discarded.toList(),
          'played': before.map((t) => t.id).whereType<int>().toList(),
          'fallback': fallback,
        }),
      );
      if (identical(queue, before) && station == source && rows.isNotEmpty) {
        appendPage(before, rows);
      }
    } catch (_) {
      if (fallback && identical(queue, before)) {
        error = '私人 FM 加载失败，请重试';
        notifyListeners();
      }
    }
  }

  Future<void> step(int delta) async {
    if (roomSelect != null) return;
    if (queue.isNotEmpty) {
      if (delta > 0 && source?.kind == 'fm' && index == queue.length - 1) {
        final revision = _revision;
        await _refill;
        if (revision != _revision) return;
        if (index == queue.length - 1) await _more(true);
        if (revision != _revision || queue.isEmpty) return;
        if (index == queue.length - 1) {
          if (_playing) {
            error ??= '暂无新的 FM 歌曲';
            notifyListeners();
            return;
          }
          _playing = _ready = false;
          _ticker?.cancel();
          notifyListeners();
          return;
        }
      }
      final slot = order.step(delta);
      if (slot >= 0) await select(queue, slot);
    }
  }

  Future<void> toggle({bool localRoomControl = false}) async {
    if (!localRoomControl && roomToggle != null) return roomToggle!();
    if (busy || track == null) return;
    if (!_ready) return select(queue, index, start: clock.value.position);
    await _run((_) async {
      await send({'op': playing ? 'pause' : 'play'});
    }, command: playing ? 'PAUSE' : 'PLAY');
  }

  Future<void> align(int ms, bool play) => _run((revision) async {
    if ((clock.value.position - ms).abs() > 600) {
      await send({'op': 'seek', 'ms': _seekTarget(ms)});
    }
    if (revision == _revision && playing != play) {
      await send({'op': play ? 'play' : 'pause'});
    }
  });

  Future<void> seek(int ms) async {
    if (roomSelect != null) return;
    if (!_ready && canScrub) {
      final length = clock.value.duration;
      clock.value = (position: ms.clamp(0, length), duration: length);
      notifyListeners();
      return;
    }
    if (canSeek) {
      _previous = null;
      await _run((_) async {
        await send({'op': 'seek', 'ms': _seekTarget(ms)});
      }, command: 'PROGRESS');
    }
  }

  Future<void> setVolume(double level) async {
    volume = level;
    notifyListeners();
    if (!_ready) return;
    try {
      await send({'op': 'volume', 'level': level});
    } on MusicError catch (e) {
      if (_ready) {
        error = e.message;
        notifyListeners();
      }
    }
  }

  @override
  void dispose() {
    ++_revision;
    _ready = false;
    _ticker?.cancel();
    _sleep?.cancel();
    lyrics.clear();
    order.clear();
    clock.dispose();
    super.dispose();
  }
}
