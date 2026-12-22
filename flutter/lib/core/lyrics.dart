import 'dart:io';

import 'cached_request.dart';
import 'catalog.dart';
import 'native.dart';

// One document per playing track. Both desktop panes consume the same request,
// including the user's choice of a replacement LRC for a local file.
class LyricSource {
  LyricSource([this._load = library]);
  final SessionRequest _load;
  (int?, String?, bool)? _key;
  final _request = CachedRequest<List<LyricCue>>();

  void clear() {
    _key = null;
    _request.clear();
  }

  Future<List<LyricCue>> load(Track song, {String? path, bool retry = false}) {
    final key = (song.id, song.path, song.cloud);
    if (_key != key || path != null || retry) clear();
    _key = key;
    return _request.read(() => _read(song, path));
  }

  List<LyricCue> _decode(Object? data) => (data as List)
      .cast<Json>()
      .map(LyricCue.fromJson)
      .toList(growable: false);

  Future<List<LyricCue>> _read(Track song, String? path) async {
    if (song.id != null) {
      final result = await _load(song.cloud ? 'cloud_lyrics' : 'lyrics', {
        'id': song.id,
      });
      return _decode(result);
    }
    final file = File(
      path ?? song.path!.replaceFirst(RegExp(r'\.[^.]+$'), '.lrc'),
    );
    if (path == null && !await file.exists()) return [];
    final result = await send({'op': 'local_lyrics', 'path': file.path});
    return _decode(result);
  }
}

typedef LyricWord = ({int start, int duration, String text});

class LyricCue {
  LyricCue(
    this.start,
    this.text, {
    this.translation,
    this.reading,
    this.words = const [],
    this.gap,
    this.span,
  });

  factory LyricCue.fromJson(Json line) => LyricCue(
    line['ms'] as int,
    line['text'] as String,
    span: line['duration_ms'] as int?,
    translation: line['translation'] as String?,
    reading: line['romanization'] as String?,
    words: [
      for (final word in (line['words'] as List).cast<List>())
        (
          start: word[0] as int,
          duration: word[1] as int,
          text: word[2] as String,
        ),
    ],
  );

  final int start;
  final int? span;
  final String text;
  final String? translation, reading, gap;
  final List<LyricWord> words;
  String get caption => text.isNotEmpty ? text : translation ?? reading ?? '';
  late final bool timed =
      words.isNotEmpty && words.map((w) => w.text).join() == text;
}

// Rust resolves blank spans before filtering translations. The last span
// remains open until the decoder supplies the duration of the track.
List<LyricCue> lyricCues(
  List<LyricCue> rows,
  int duration, {
  required bool translations,
  required bool romanization,
}) {
  final result = <LyricCue>[];
  for (final row in rows) {
    if (row.text.isNotEmpty ||
        translations && row.translation != null ||
        romanization && row.reading != null) {
      result.add(row);
    } else if (row.translation == null && row.reading == null) {
      final span = row.span ?? duration - row.start;
      if (span < 4000 || row.span == null && result.isEmpty) continue;
      final label = row.span == null
          ? '尾奏'
          : result.isEmpty
          ? '前奏'
          : '间奏';
      result.add(LyricCue(row.start, '', gap: label, span: span));
    }
  }
  return result;
}

int lyricIndex(List<LyricCue> lines, int position) {
  var low = 0, high = lines.length;
  while (low < high) {
    final mid = (low + high) ~/ 2;
    if (lines[mid].start <= position) {
      low = mid + 1;
    } else {
      high = mid;
    }
  }
  return low - 1;
}
