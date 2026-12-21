import 'dart:async';
import 'dart:math' show Random;

import 'package:flutter/foundation.dart';

import 'account.dart' show tracks;
import 'audio_output.dart';
import 'catalog.dart';
import 'lyrics.dart';
import 'native.dart';
import 'personal_radio.dart';
import 'timeline.dart';

export 'audio_output.dart' show AudioFormat;
export 'personal_radio.dart' show PersonalRadio;
export 'timeline.dart' show PlaySource;

typedef Clock = ({int position, int duration});

class Player extends ChangeNotifier {
  final clock = ValueNotifier<Clock>((position: 0, duration: 0));
  final order = PlaybackQueue();
  final AudioOutput _output;
  List<int> spectrum() => _output.spectrum();
  final SessionRequest request;
  Player({AudioOutput? output, this.request = library})
    : _output = output ?? AudioOutput() {
    radio = PersonalRadio(this);
  }
  late final PersonalRadio radio;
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
  AudioFormat format = const AudioFormat();
  bool get trial => format.trial;
  int _seekTarget(int absolute, {bool loading = false}) => format
      .decoderPosition(absolute, _output.sample?.duration, loading: loading);

  double _audibleVolume = .65;
  bool _muted = false;
  double get volume => _muted ? 0 : _audibleVolume;
  double get audibleVolume => _audibleVolume;
  void toggleMute() => setVolume(_muted ? _audibleVolume : 0);
  String quality = 'standard';
  final bands = List<int>.filled(5, 0);
  int balance = 0;

  Timer? _sleep;
  DateTime? stopAt;

  bool remember = true;
  late final lyrics = LyricSource(request);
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
    if (data['volume'] case num v) {
      _muted = v < precisionErrorTolerance;
      if (!_muted) {
        _audibleVolume = v.clamp(0.0, 1.0).toDouble();
      } else if (data['unmuteVolume'] case num saved
          when saved >= precisionErrorTolerance && saved <= 1) {
        _audibleVolume = saved.toDouble();
      }
    }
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
    if (_ready) {
      try {
        _applyAudioSettings();
      } on MusicError catch (e) {
        error = e.message;
      }
    }
    notifyListeners();
  }

  void _applyAudioSettings() {
    _output.volume(volume);
    _output.equalizer(bands, balance);
  }

  void preferQuality(String value) {
    quality = value;
    notifyListeners();
  }

  Future<String?> setQuality(String value) async {
    preferQuality(value);
    if (busy || !_ready || track?.id == null || format.quality == value) {
      return null;
    }
    final running = playing;
    String? note;
    await _run((revision) async {
      final next = await _output.changeQuality(track!.id!, value, format);
      if (revision != _revision) return;
      if (next.kept case final reason?) {
        note = switch (reason) {
          'network' => '切换音质失败，继续使用当前音质',
          'full' => '该音质仅支持试听，已保留完整版',
          _ => '本曲暂不支持该音质，继续使用当前音质',
        };
        return;
      }
      final target = clock.value.position;
      await _start(next.format, revision, target, running);
    });
    return note ?? error;
  }

  void sleep(int minutes) {
    _stopAfter = null;
    _sleep?.cancel();
    _sleep = null;
    stopAt = minutes == 0
        ? null
        : DateTime.now().add(Duration(minutes: minutes));
    if (minutes > 0) {
      _sleep = Timer(Duration(minutes: minutes), () async {
        final timer = _sleep;
        stopAt = null;
        notifyListeners();
        // Another selection can replace the load that was active at expiry.
        while (timer == _sleep && _busy) {
          await _pending;
        }
        if (timer != _sleep) return;
        _sleep = null;
        if (_playing) await toggle();
      });
    }
    notifyListeners();
  }

  Future<void> applyEq() async {
    notifyListeners();
    if (_ready) _output.equalizer(bands, balance);
  }

  Future<void> cycle() async => changeMode((mode + 1) % 4);

  void changeMode(int next) {
    if (track == null || roomSelect != null || mode == next) return;
    order.changeMode(next);
    _edited();
  }

  bool owns(PlaySource origin) =>
      track != null && source?.matches(origin) == true;

  // The active queue is a snapshot. An edit to the device library should
  // leave playback alone, but its next Play all must use the new list.
  void localLibraryChanged() {
    if (source?.kind != 'local') return;
    order.source = null;
    notifyListeners();
  }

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
        final page = tracks(await request('playlist_songs', {'ids': ids}));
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
    _output.cancel();
    _ticker?.cancel();
    _sleep?.cancel();
    _sleep = null;
    stopAt = null;
    lyrics.clear();
    order.clear();

    _refill = null;
    format = const AudioFormat();
    _stopAfter = null;
    _stopped = null;

    _playing = _ready = _busy = false;
    notifyListeners();
  }

  Timer? _ticker;
  Future<void> _pending = Future.value();
  int _revision = 0;
  int selection = 0;
  void Function(Track song, {required int selection})? onPlayed;
  ValueChanged<int>? listened;
  int? listenerId;
  bool Function()? syncListening;
  ValueChanged<ListenReport>? onReport;
  bool _jumped = false;
  Track? _stopAfter;
  TransportAction? _stopped;
  bool get sleepAfterSong => _stopAfter != null;
  void afterSong() {
    _sleep?.cancel();
    _sleep = null;
    stopAt = null;
    _stopAfter = track;
    notifyListeners();
  }

  VoidCallback? roomEnded;
  Future<void> Function(Track)? roomSelect;
  Future<void> Function()? roomToggle;
  Future<void> Function(int)? roomStep;
  void roomChanged() => notifyListeners();
  void _advance() {
    _ticker?.cancel();
    final end = order.finish(
      selection: selection,
      owner: listenerId,
      sync: syncListening?.call() ?? false,
      trial: trial,
      afterSong: sleepAfterSong,
      room: roomEnded != null,
    );
    if (end.report case final report?) onReport?.call(report);
    _playing = _ready = false;
    switch (end.action) {
      case TransportAction.stopTimer || TransportAction.stop:
        _stopped = end.action;
        _stopAfter = null;
        notifyListeners();
      case TransportAction.followRoom:
        roomEnded?.call();
        notifyListeners();
      case TransportAction.replay:
        unawaited(step(0));
      case TransportAction.refillRadio || TransportAction.next:
        unawaited(step(1));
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
        // A rejected seek leaves the decoder running. Recover only the
        // stream for this selection, never a previous track after load fails.
        final sample = _ready ? _output.sample : null;
        if (sample == null || sample.failed) {
          _playing = _ready = false;
        } else if (_sample(sample)) {
          _advance();
        }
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

  bool _sample([PlaybackSample? snapshot]) {
    final state = snapshot ?? _output.sample;
    if (state == null) return false;
    if (state.failed) throw const MusicError('音频解码失败，请重新播放');
    final started = state.playing && !_playing;
    _playing = state.playing;
    final current = state.position + format.origin;
    final delta = order.sample(
      selection,
      listenerId,
      current,
      _playing,
      _jumped,
    );
    _jumped = false;
    if (delta > 0) listened?.call(delta);
    if (started) onPlayed?.call(track!, selection: selection);
    clock.value = (
      position: trial ? current.clamp(0, format.end!).toInt() : current,
      duration: trial
          ? (track!.duration > format.end! ? track!.duration : format.end!)
          : (state.duration ?? track!.duration),
    );
    if (trial && current >= format.end!) {
      // Stop the excerpt with its own ticket, before _advance selects a
      // different song. A queued pause would use the new song's ticket.
      _output.cancel();
      return true;
    }
    return state.ended;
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
    _jumped = false;
    _stopped = null;
    selection++;
    if (!identical(rows, queue)) {
      if (remote) order.mode = 0;
      order.replace(rows, slot, null);
    } else {
      order.select(slot);
    }
    final song = track!;
    if (_stopAfter case final previous? when !_same(previous, song)) {
      _stopAfter = null;
    }
    _output.beginSelection();
    format = const AudioFormat();
    _ready = _playing = false;
    // Keep the requested position visible until the decoder takes over.
    // A cold resume passes the saved position. New selections start at zero.
    clock.value = (position: start, duration: song.duration);
    return _run((revision) async {
      final response = await _output.load(song, quality);
      if (revision != _revision) return;
      await _start(response, revision, start, play);
      if (revision == _revision &&
          source?.kind == 'fm' &&
          index >= queue.length - 2 &&
          roomSelect == null) {
        _refill = _more(false);
      }
    }, command: remote ? null : 'GOTO');
  }

  Future<void> _start(
    AudioFormat next,
    int revision,
    int position,
    bool play,
  ) async {
    format = next;
    _applyAudioSettings();
    _ready = true;
    _jumped = true;
    final target = _seekTarget(position, loading: true);
    if (target > 0) await _output.seek(target);
    if (play && revision == _revision) await _output.play();
  }

  Future<void>? _refill;
  Future<void> discard(int id) async {
    radio.discarded.add(id);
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
      final rows = await radio.next(
        mode: station!.args['mode'] ?? 'default',
        current: track!.id,
        played: before,
        fallback: fallback,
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
    if (roomStep != null) return roomStep!(delta);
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
    if (_stopped case final reason?) {
      final next = order.restart(reason == TransportAction.stopTimer);
      return next == TransportAction.replay ? select(queue, index) : step(1);
    }
    if (!_ready) return select(queue, index, start: clock.value.position);
    await _run(
      (_) => playing ? _output.pause() : _output.play(),
      command: playing ? 'PAUSE' : 'PLAY',
    );
  }

  Future<void> align(int ms, bool play) => _run((revision) async {
    if ((clock.value.position - ms).abs() > 600) {
      _jumped = true;
      await _output.seek(_seekTarget(ms));
    }
    if (revision == _revision && playing != play) {
      await (play ? _output.play() : _output.pause());
    }
  });

  Future<void> seek(int ms) async {
    if (roomSelect != null) return;
    if (!_ready && canScrub) {
      _stopped = null;
      final length = clock.value.duration;
      clock.value = (position: ms.clamp(0, length), duration: length);
      notifyListeners();
      return;
    }
    if (canSeek) {
      _jumped = true;
      await _run((_) => _output.seek(_seekTarget(ms)), command: 'PROGRESS');
    }
  }

  Future<void> setVolume(double level, {double? beforeDrag}) async {
    if (!level.isFinite) return;
    level = level < precisionErrorTolerance ? 0 : level.clamp(0.0, 1.0);
    if (level == volume) return;
    _muted = level == 0;
    if (!_muted) {
      _audibleVolume = level;
    } else if (beforeDrag != null) {
      // A drag to silence should restore its starting volume, not its last tick.
      _audibleVolume = beforeDrag;
    }
    notifyListeners();
    if (!_ready) return;
    try {
      _output.volume(level);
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
    _output.cancel();
    _ready = false;
    _ticker?.cancel();
    _sleep?.cancel();
    _sleep = null;
    lyrics.clear();
    order.clear();
    radio.dispose();
    clock.dispose();
    super.dispose();
  }
}
