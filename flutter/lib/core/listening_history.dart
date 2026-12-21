import 'catalog.dart';
import 'native.dart';

typedef SongStats = ({int count, int? firstAt, int heardMs, int? at});
typedef PlayHistory = ({List<Track> songs, Map<int, DateTime> days});

/// A per-listener view of the persisted rows. Only the most recent entries
/// carry display metadata. Device songs resolve through the current index.
class ListeningHistory {
  ListeningHistory(Object? rows, Object? archive)
    : _recent = rows is List
          ? rows.whereType<Json>().where(_valid).toList()
          : [],
      _archive = {
        if (archive is Json)
          for (final entry in archive.entries)
            if ((int.tryParse(entry.key) ?? 0) > 0)
              if (entry.value case final Json stats when _validStats(stats))
                entry.key: stats,
      };

  List<Json> _recent;
  final Json _archive;
  List<Json> get recent => _recent;
  Json get archive => _archive;
  int get length => _recent.length + _archive.length;

  static bool _validStats(Json row) {
    final count = row['count'] ?? 1;
    final heard = row['heardMs'] ?? 0;
    return count is int &&
        count > 0 &&
        count <= 0x7fffffff &&
        heard is int &&
        heard >= 0 &&
        _validTime(row['firstAt']) &&
        _validTime(row['at']);
  }

  static bool _validTime(Object? value) =>
      value == null ||
      (value is int && value >= 0 && value <= 8640000000000000);

  static bool _valid(Json row) {
    if (!_validStats(row)) return false;
    if (row['deviceId'] case final int id) return id > 0;
    try {
      final song = Track.online(row);
      return (song.id ?? 0) > 0 && song.path == null;
    } on TypeError {
      // A damaged row should not hide the rest of this listener's history.
      return false;
    }
  }

  static int _key(Json row) => row['deviceId'] ?? row['id'];
  static int _time(Json row) => row['at'] as int? ?? 0;

  Json? _row(int id) =>
      _recent.where((e) => _key(e) == id).firstOrNull ??
      _archive['$id'] as Json?;

  SongStats? stats(int? id) {
    if (id == null) return null;
    final row = _row(id);
    if (row == null) return null;
    final count = row['count'] as int? ?? 1;
    final at = row['at'] as int?;
    return (
      count: count,
      firstAt: row['firstAt'] as int? ?? (count == 1 ? at : null),
      heardMs: row['heardMs'] as int? ?? 0,
      at: at,
    );
  }

  bool credit(int id, int delta) {
    final row = _row(id);
    if (row == null) return false;
    row['heardMs'] = (row['heardMs'] ?? 0) + delta;
    return true;
  }

  static ({List<int> current, List<int> archived}) _order(List<Json> rows) =>
      recentOrder(rows.map(_key).toList(), rows.map(_time).toList());

  // As on Android, a pause and resume moves this selection to the top
  // without crediting an extra play. A new selection may name the same song.
  (int, int)? _lastSelection;
  void record(Track song, int at, {int? selection}) {
    final id = song.historyId!;
    final previous = stats(id);
    final key = selection == null ? null : (id, selection);
    final resumed = key != null && key == _lastSelection;
    final count = previous?.count ?? 0;
    final entry = <String, dynamic>{
      if (song.deviceId != null) 'deviceId': id else ...song.toJson(),
      'at': at,
      'firstAt': previous?.firstAt ?? previous?.at ?? at,
      'count': resumed && previous != null
          ? count
          : (count + 1).clamp(1, 0x7fffffff),
      'heardMs': previous?.heardMs ?? 0,
    };
    final rows = [entry, ..._recent];
    final order = _order(rows);
    _archive.remove('$id');
    for (final index in order.archived) {
      final row = rows[index];
      _archive['${_key(row)}'] = {
        'firstAt': row['firstAt'] ?? row['at'],
        'count': row['count'] ?? 1,
        'heardMs': row['heardMs'] ?? 0,
      };
    }
    _recent = [for (final index in order.current) rows[index]];
    _lastSelection = key;
    _last = null;
  }

  List<Json>? _remote;
  List<Track>? _files;
  PlayHistory? _last;

  PlayHistory merge(List<Json> remote, List<Track> files) {
    if (_last != null &&
        identical(_remote, remote) &&
        identical(_files, files)) {
      return _last!;
    }
    _remote = remote;
    _files = files;
    final rows = [..._recent, ...remote];
    final songs = <Track>[], days = <int, DateTime>{};
    // Keep all service rows for display. The 100-song limit only applies to
    // local storage, and local metadata wins ties on the same timestamp.
    final order = _order(rows);
    late final library = {for (final track in files) track.deviceId: track};
    for (final i in order.current.followedBy(order.archived)) {
      final row = rows[i];
      final id = _key(row);
      final track = row['deviceId'] == null ? Track.online(row) : library[id];
      if (track == null) continue;
      songs.add(track);
      if (_time(row) > 0) {
        final played = DateTime.fromMillisecondsSinceEpoch(_time(row));
        days[id] = DateTime(played.year, played.month, played.day);
      }
    }
    return _last = (songs: songs, days: days);
  }
}
