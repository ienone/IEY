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
  final _request = CachedRequest<List<Json>>();

  void clear() {
    _key = null;
    _request.clear();
  }

  Future<List<Json>> load(Track song, {String? path, bool retry = false}) {
    final key = (song.id, song.path, song.cloud);
    if (_key != key || path != null || retry) clear();
    _key = key;
    return _request.read(() => _read(song, path));
  }

  Future<List<Json>> _read(Track song, String? path) async {
    if (song.id != null) {
      final result = await _load(song.cloud ? 'cloud_lyrics' : 'lyrics', {
        'id': song.id,
      });
      return (result as List).cast<Json>();
    }
    final file = File(
      path ?? song.path!.replaceFirst(RegExp(r'\.[^.]+$'), '.lrc'),
    );
    if (path == null && !await file.exists()) return [];
    final result = await send({'op': 'local_lyrics', 'path': file.path});
    return (result as List).cast<Json>();
  }
}

final _visible = RegExp(r'[^\s\p{Cf}\u2800\u3164]', unicode: true);
bool hasLyricText(String? s) => s != null && _visible.hasMatch(s);

class LyricCue {
  LyricCue(this.line, {this.gap, this.duration = 0});
  final Json line;
  final String? gap;
  final int duration;
  int get start => line['ms'];
  String get text => line['text'];
  String? get translation => line['translation'];
  String? get reading => line['romanization'];
  String get caption => hasLyricText(text)
      ? text
      : hasLyricText(translation)
      ? translation!
      : reading ?? '';
  late final List<List> words = (line['words'] as List).cast<List>();
  late final bool timed =
      words.isNotEmpty && words.map((w) => w[2]).join() == text;
}

// Same boundaries as Lyrics.kt. Only explicit empty timestamps mark rests.
// A hidden translation still ends the preceding rest.
List<LyricCue> lyricCues(
  List<Json> rows,
  int duration, {
  required bool translations,
  required bool romanization,
}) {
  final result = <LyricCue>[];
  Json? blank;
  void finishGap(int end, String label) {
    final row = blank;
    blank = null;
    if (row == null) return;
    final start = row['ms'] as int;
    if (end - start >= 4000 && (result.lastOrNull?.start ?? -1) < start) {
      result.add(LyricCue(row, gap: label, duration: end - start));
    }
  }

  for (final row in rows) {
    final original = hasLyricText(row['text']);
    final translated = hasLyricText(row['translation']);
    final reading = hasLyricText(row['romanization']);
    if (original || translated || reading) {
      finishGap(row['ms'], result.isEmpty ? '前奏' : '间奏');
      if (original || translations && translated || romanization && reading) {
        result.add(LyricCue(row));
      }
    } else if (result.lastOrNull?.start != row['ms']) {
      blank ??= row;
    }
  }
  if (result.isNotEmpty) finishGap(duration, '尾奏');
  return result;
}

int lyricIndex(List<Json> lines, int position) {
  var low = 0, high = lines.length;
  while (low < high) {
    final mid = (low + high) ~/ 2;
    if (lines[mid]['ms'] <= position) {
      low = mid + 1;
    } else {
      high = mid;
    }
  }
  return low - 1;
}
