import 'package:flutter/foundation.dart';

import 'catalog.dart';
import 'native.dart';

class PlaySource {
  const PlaySource(
    this.kind,
    this.title, [
    this.args = const {},
    this.filter = '',
  ]);
  final String kind, title, filter;
  final Json args;

  // A route's display metadata can change independently of the queue.
  Json get identity => {
    for (final e in args.entries)
      if (e.key != 'item' && e.key != 'offset')
        e.key: kind == 'search' && e.key == 'kind' && e.value == 'all'
            ? 'song'
            : e.value,
  };
  bool matches(PlaySource other) =>
      kind == other.kind &&
      filter == other.filter &&
      (kind == 'playlist'
          ? args['id'] == other.args['id']
          : mapEquals(identity, other.identity));
  Json toJson() => {
    'kind': kind,
    'title': title,
    'args': args,
    'filter': filter,
  };
  factory PlaySource.fromJson(Json data) =>
      PlaySource(data['kind'], data['title'], data['args'], data['filter']);
}

enum TransportAction { stopTimer, followRoom, replay, stop, refillRadio, next }

typedef ListenReport = ({int owner, int song, int? source, int seconds});
typedef Completion = ({TransportAction action, ListenReport? report});

class _Row {
  const _Row(this.key, this.track, this.sourceIndex);
  final int key, sourceIndex;
  final Track track;
}

// Rust owns order and the playhead. The view holds track objects by occurrence,
// including two copies of the same song and entries added outside the source.
class PlaybackQueue {
  static final _cleanup = nativeFinalizer(
    (session) => timeline(session, 'dispose'),
  );
  bool _attached = false;
  static int _nextSession = 0;
  final int _session = ++_nextSession;
  int _nextKey = 0;
  List<_Row> _rows = const [];
  List<_Row>? _original;
  List<Track> songs = const [];
  int slot = -1;
  int mode = 0;
  PlaySource? source;
  int fetched = 0;
  int version = 0;
  int key(int i) => _rows[i].key;
  int position(int i) => _rows[i].sourceIndex;
  // Rust resolves a file path with the same ID function as the device library.
  Object _identity(Track song) => song.path ?? song.id!;
  List<Object> _entry(_Row row) => [row.key, _identity(row.track)];
  Object? _call(String kind, [Json values = const {}]) {
    if (!_attached) {
      _cleanup.attach(this, _session, detach: this);
      _attached = true;
    }
    return timeline(_session, kind, values);
  }

  void _publish(Json order, [List<_Row> batch = const []]) {
    final byKey = {
      for (final r in _rows) r.key: r,
      for (final r in batch) r.key: r,
    };
    List<_Row> resolve(List keys) => [for (final k in keys) byKey[k]!];
    _rows = resolve(order['keys']);
    _original = order['original'] == null ? null : resolve(order['original']);
    slot = order['slot'];
    songs = [for (final r in _rows) r.track];
  }

  List<Json> snapshot() {
    final original = _original;
    final rank = original == null
        ? null
        : {for (final (i, r) in original.indexed) r.key: i};
    return [
      for (final r in _rows)
        {
          ...r.track.toJson(),
          'sourceIndex': r.sourceIndex,
          if (rank != null) 'originalIndex': rank[r.key],
        },
    ];
  }

  void replace(
    List<Track> tracks,
    int index,
    PlaySource? origin, {
    List<Json>? saved,
    int? loaded,
  }) {
    version++;
    source = origin;
    fetched = loaded ?? tracks.length;
    final rows = [
      for (final (i, t) in tracks.indexed)
        _Row(++_nextKey, t, saved?[i]['sourceIndex'] ?? i),
    ];
    List<int>? original;
    if (mode == 2 && saved != null) {
      // Only a complete permutation can restore the order before shuffle.
      final ranks = List.filled(rows.length, -1);
      for (final (i, item) in saved.indexed) {
        if (item['originalIndex'] case final int rank
            when rank >= 0 && rank < ranks.length) {
          ranks[rank] = i;
        }
      }
      original = ranks.contains(-1)
          ? List.generate(rows.length, (i) => i)
          : ranks;
    }
    final order = _call('replace', {
      'rows': rows.map(_entry).toList(),
      'slot': index,
      'mode': mode,
      'radio': origin?.kind == 'fm',
      'original': original,
      'manual': [
        for (final r in rows)
          if (r.sourceIndex < 0) _identity(r.track),
      ],
    }) as Json;
    _rows = const [];
    _publish(order, rows);
  }

  void changeMode(int next) {
    _publish(_call('mode', {'mode': next}) as Json);
    mode = next;
  }

  void select(int index) {
    if (slot == index) return;
    if (_call('select', {'slot': index}) != true) {
      throw RangeError.index(index, songs);
    }
    slot = index;
  }

  int step(int delta) {
    final target = _call('step', {'delta': delta}) as int;
    if (target >= 0) slot = target;
    return target;
  }

  int sample(
    int selection,
    int? owner,
    int position,
    bool playing,
    bool jumped,
  ) => heardSample(_session, selection, owner ?? 0, position, playing, jumped);

  Completion finish({
    required int selection,
    required int? owner,
    required bool sync,
    required bool trial,
    required bool afterSong,
    required bool room,
  }) {
    final origin = source;
    final data = _call('finish', {
      'selection': selection,
      'owner': owner,
      'sync': sync,
      'trial': trial,
      'after_song': afterSong,
      'room': room,
      if (origin != null && origin.args['id'] is int)
        'source': '${origin.kind}/${origin.args['id']}',
    }) as Json;
    final report = data['report'] as Json?;
    return (
      action: TransportAction.values.byName(data['action'] as String),
      report: report == null
          ? null
          : (
              owner: report['owner'] as int,
              song: report['song'] as int,
              source: report['source'] as int?,
              seconds: report['seconds'] as int,
            ),
    );
  }

  TransportAction restart(bool afterSong) => TransportAction.values.byName(
    _call('restart', {'after_song': afterSong}) as String,
  );

  void append(List<Track> tracks) {
    final batch = [
      for (final (i, t) in tracks.indexed) _Row(++_nextKey, t, fetched + i),
    ];
    fetched += tracks.length;
    _publish(
      _call('append', {'rows': batch.map(_entry).toList()}) as Json,
      batch,
    );
  }

  bool enqueue(Track song, bool next) {
    final row = _Row(++_nextKey, song, -1);
    final order = _call('enqueue', {'row': _entry(row), 'next': next}) as Json?;
    if (order == null) return false;
    if (source?.kind == 'fm') source = null;
    _publish(order, [row]);
    return true;
  }

  int get pendingCount => slot < 0
      ? 0
      : songs.length - 1 - (mode == 3 || source?.kind == 'fm' ? slot : 0);
  int pendingSlot(int i) => (slot + 1 + i) % songs.length;

  // Apply the Rust move plan around the current slot, including a wrap past
  // the end. Flutter calls this only once, when the drag is committed.
  bool move(int from, int to) {
    final plan = _call('move', {'from': from, 'to': to}) as List?;
    if (plan == null) return false;
    final [int start, int a, int b] = plan;
    final n = _rows.length;
    final moving = _rows[(start + from) % n];
    final step = (to - from).sign;
    for (int i = from; i != to; i += step) {
      _rows[(start + i) % n] = _rows[(start + i + step) % n];
    }
    _rows[(start + to) % n] = moving;
    if (a >= 0) _original!.insert(b, _original!.removeAt(a));
    songs = [for (final r in _rows) r.track];
    return true;
  }

  bool Function()? remove(int at) {
    final result = _call('remove', {'at': at}) as Json?;
    if (result == null) return null;
    final removed = _rows[pendingSlot(at)];
    _publish(result);
    final ticket = version;
    return () {
      if (ticket != version) return false;
      final undo = _call('undo', {'key': removed.key}) as Json?;
      if (undo == null) return false;
      _publish(undo, [removed]);
      return true;
    };
  }

  void clearPending() {
    final order = _call('clear') as Json?;
    if (order == null) return;
    source = null;
    version++;
    _publish(order);
  }

  void clear() {
    version++;
    if (_attached) {
      _cleanup.detach(this);
      _attached = false;
      timeline(_session, 'dispose');
    }
    source = null;
    mode = 0;
    slot = -1;
    _rows = const [];
    _original = null;
    songs = const [];
  }
}
