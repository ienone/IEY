import 'dart:typed_data';

import 'catalog.dart';
import 'native.dart';

/// Service timestamps are absolute. A preview can be either a segment of
/// the full stream or a separate file whose decoder clock starts at zero.
class AudioFormat {
  const AudioFormat({
    this.quality,
    this.codec,
    this.hz,
    this.bps,
    this.bytes,
    this.origin = 0,
    this.start,
    this.end,
  });

  factory AudioFormat.fromJson(Json data) => AudioFormat(
    quality: data['quality'] as String?,
    codec: data['codec'] as String?,
    hz: data['hz'] as int?,
    bps: data['bps'] as int?,
    bytes: data['bytes'] as int?,
    origin: data['origin'] as int? ?? 0,
    start: data['start'] as int?,
    end: data['end'] as int?,
  );

  final String? quality, codec;
  final int? hz, bps, bytes, start, end;
  final int origin;
  bool get trial => end != null;
  bool contains(int ms) => ms >= (start ?? 0) && (end == null || ms <= end!);

  int decoderPosition(int absolute, int? duration, {bool loading = false}) {
    final target =
        absolute.clamp(start ?? 0, end ?? 0x7fffffffffffffff) - origin;
    if (target <= 0 || duration == null) return target < 0 ? 0 : target;
    // Seeking to the exact end finishes the song. Don't accidentally finish
    // a newly loaded stream when restoring a cursor or switching quality.
    final limit = loading && duration > 0 ? duration - 1 : duration;
    return target > limit ? limit : target;
  }
}

typedef QualityChange = ({AudioFormat format, String? kept});

class AudioOutput {
  late final _samples = Uint8List(64);
  List<int> spectrum() => readSpectrum(_samples);

  int _ticket = 0;

  // Signal the old request synchronously, before entering the serial command
  // queue. Resolving a replacement quality reuses the current selection.
  void beginSelection() => _ticket = selectTrack();

  void cancel() {
    if (_ticket == 0) return;
    cancelTrack(_ticket);
    _ticket = 0;
  }

  Future<Object?> _send(Json action) =>
      send({'op': 'playback', 'selection': _ticket, 'action': action});

  PlaybackSample? get sample => readClock();
  void volume(double level) => setOutputVolume(level);
  void equalizer(List<int> bands, int balance) => setEqualizer(bands, balance);

  Future<AudioFormat> load(Track song, String quality) async {
    if (song.path != null) {
      await _send({'kind': 'file', 'path': song.path});
      return const AudioFormat();
    }
    return AudioFormat.fromJson(
      await _send({'kind': 'load', 'id': song.id, 'quality': quality}) as Json,
    );
  }

  Future<QualityChange> changeQuality(
    int id,
    String quality,
    AudioFormat current,
  ) async {
    final data = await _send({
      'kind': 'load',
      'id': id,
      'quality': quality,
      'previous': current.quality,
      'trial': current.trial,
    }) as Json;
    if (data['kept'] case final String reason) {
      return (format: current, kept: reason);
    }
    return (format: AudioFormat.fromJson(data), kept: null);
  }

  Future<void> seek(int ms) async {
    await _send({'kind': 'seek', 'ms': ms});
  }

  Future<void> play() async {
    await _send({'kind': 'play'});
  }

  Future<void> pause() async {
    await _send({'kind': 'pause'});
  }
}
