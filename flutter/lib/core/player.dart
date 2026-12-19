import 'dart:async';

import 'package:flutter/foundation.dart';

import 'catalog.dart';
import 'account.dart' show library, tracks;
import 'native.dart';

typedef Clock = ({int position, int duration});

class Player extends ChangeNotifier {
  final clock = ValueNotifier<Clock>((position: 0, duration: 0));
  List<Track> _queue = const [];
  List<Track> get queue => _queue;
  ({String kind, String title, Json args})? source;
  int _index = -1;
  int get index => _index;
  Track? get track => _index < 0 ? null : _queue[_index];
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
  int mode = 0;
  Timer? _sleep;
  DateTime? stopAt;
  List<int>? _originalSlots;

  bool remember = true;
  String subtitle = 'translation';
  void selectSubtitle(String value) {
    subtitle = value;
    notifyListeners();
  }

  void setRemember(bool value) {
    remember = value;
    notifyListeners();
  }

  void restoreQueue(List<Track> rows, int slot, int position, int savedMode) {
    if (track != null || slot < 0 || slot >= rows.length) return;
    final duration = rows[slot].duration;
    _queue = rows;
    _index = slot;
    mode = savedMode.clamp(0, 3);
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
    final next = (mode + 1) % 4;
    final before = _queue;
    final slot = index;
    if (slot < 0) return;
    if (next == 2) {
      final order = await send({
        'op': 'shuffle',
        'size': queue.length,
        'current': index,
      }) as List;
      if (before != _queue || slot != index) return;
      _originalSlots = order.cast<int>();
      _queue = [for (final i in order) before[i as int]];
      _index = 0;
    } else if (_originalSlots case final slots?) {
      final restored = List<Track>.of(before);
      for (var i = 0; i < slots.length; i++) {
        restored[slots[i]] = before[i];
      }
      _queue = restored;
      _index = slots[slot];
      _originalSlots = null;
    }
    mode = next;
    notifyListeners();
    onLocal?.call('PROGRESS');
  }

  // A slow playlist response must never replace a subsequent edit or selection.
  void appendPage(List<Track> expected, List<Track> page) {
    if (!identical(expected, _queue) || page.isEmpty) return;
    _queue = [...expected, ...page];
    _edited();
  }

  void enqueue(Track song, {bool next = false}) {
    if (roomSelect != null) {
      roomSelect!(song);
      return;
    }
    if (track == null) {
      select([song], 0);
      return;
    }
    final at = next ? index + 1 : queue.length;
    _queue = [...queue.take(at), song, ...queue.skip(at)];
    _edited();
  }

  void _edited() {
    _originalSlots = null;
    if (mode == 2) mode = 0;
    notifyListeners();
    onLocal?.call('PROGRESS');
  }

  VoidCallback keepCurrent() {
    final previous = queue;
    final slot = index;
    final original = _originalSlots;
    final lastMode = mode;
    _index = 0;
    _queue = [previous[slot]];
    final shortened = queue;
    _edited();
    return () {
      if (queue != shortened) return;
      _index = slot;
      _queue = previous;
      mode = lastMode;
      _originalSlots = original;
      notifyListeners();
      onLocal?.call('PROGRESS');
    };
  }

  void reorder(int from, int to) {
    if (from == to) return;
    final rows = [...queue];
    rows.insert(to, rows.removeAt(from));
    if (index == from) {
      _index = to;
    } else if (from < index && to >= index) {
      _index--;
    } else if (from > index && to <= index) {
      _index++;
    }
    _queue = rows;
    _edited();
  }

  void remove(int at) {
    if (queue.length == 1) {
      clear();
      return;
    }
    final rows = [...queue]..removeAt(at);
    if (index == at) {
      select(rows, at % rows.length);
      return;
    }
    if (at < index) _index--;
    _queue = rows;
    _edited();
  }

  void clear() {
    if (track == null) return;
    ++_revision;
    _ticker?.cancel();
    _sleep?.cancel();
    stopAt = null;
    _queue = const [];
    source = null;
    _discarded.clear();
    _refill = null;
    format = {};
    sleepAfterSong = false;
    _originalSlots = null;
    _index = -1;
    _playing = _ready = _busy = false;
    mode = 0;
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
      unawaited(step(mode == 1 ? 0 : 1));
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
    _queue = rows;
    _index = i;
    mode = 0;
    _originalSlots = null;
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
    if (!identical(rows, _queue)) {
      _originalSlots = null;
      if (mode == 2) mode = 0;
    }
    _queue = rows;
    _index = slot;
    final song = rows[slot];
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
    if (at < queue.length && queue[at].id == id) remove(at);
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
      await select(queue, skipSlot(queue.length, index, delta));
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
    clock.dispose();
    super.dispose();
  }
}
