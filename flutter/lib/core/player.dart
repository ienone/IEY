import 'dart:async';

import 'package:flutter/foundation.dart';

import 'catalog.dart';
import 'native.dart';

typedef Clock = ({int position, int duration});

class Player extends ChangeNotifier {
  final clock = ValueNotifier<Clock>((position: 0, duration: 0));
  List<Track> _queue = const [];
  List<Track> get queue => _queue;
  int _index = -1;
  int get index => _index;
  Track? get track => _index < 0 ? null : _queue[_index];
  bool _playing = false, _busy = false, _ready = false;
  bool get playing => _playing;
  bool get busy => _busy;
  bool get canSeek => _ready && !_busy;
  String? error;
  double volume = .65;

  Timer? _ticker;
  Future<void> _pending = Future.value();
  int _revision = 0;
  int selection = 0;

  // Serialise decoder commands. A new selection invalidates both queued work
  // and the auto-play that would follow a slow network load.
  Future<void> _run(Future<void> Function(int) task) {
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
          unawaited(step(1));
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
    clock.value = (
      position: state['position'] as int,
      duration: state['duration'] as int? ?? track!.duration,
    );
    return state['ended'] as bool;
  }

  void _tick() {
    try {
      if (_sample()) {
        step(1);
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

  Future<void> select(List<Track> rows, int slot) {
    selection++;
    _queue = rows;
    _index = slot;
    final song = rows[slot];
    _ready = _playing = false;
    clock.value = (position: 0, duration: song.duration);
    return _run((revision) async {
      if (readClock()?['playing'] == true) await send({'op': 'pause'});
      if (revision != _revision) return;
      await send(
        song.path == null
            ? {'op': 'load', 'id': song.id}
            : {'op': 'file', 'path': song.path},
      );
      if (revision != _revision) return;
      await send({'op': 'volume', 'level': volume});
      if (revision != _revision) return;
      _ready = true;
      await send({'op': 'play'});
    });
  }

  Future<void> step(int delta) async {
    if (queue.isNotEmpty) {
      await select(queue, skipSlot(queue.length, index, delta));
    }
  }

  Future<void> toggle() async {
    if (busy || track == null) return;
    if (!_ready) return select(queue, index);
    await _run((_) async {
      await send({'op': playing ? 'pause' : 'play'});
    });
  }

  Future<void> seek(int ms) async {
    if (canSeek) {
      await _run((_) async {
        await send({'op': 'seek', 'ms': ms});
      });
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
    clock.dispose();
    super.dispose();
  }
}
