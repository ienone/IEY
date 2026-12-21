import 'dart:isolate';

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'catalog.dart';
import 'native.dart';

enum TrackOrder {
  original('原始顺序'),
  title('按歌名'),
  artist('按歌手'),
  album('按专辑'),
  duration('按时长');

  const TrackOrder(this.label);
  final String label;
}

bool matchesTrack(Track t, String needle) =>
    needle.isEmpty ||
    t.title.toLowerCase().contains(needle) ||
    t.album.toLowerCase().contains(needle) ||
    (t.artistRefs.isEmpty
        ? t.artist.toLowerCase().contains(needle)
        : t.artistRefs.any(
            (a) => (a['name'] as String).toLowerCase().contains(needle),
          ));

List<int> _orderedSlots(List<Track> tracks, String query, TrackOrder order) {
  final needle = query.trim().toLowerCase();
  final slots = [
    for (var i = 0; i < tracks.length; i++)
      if (matchesTrack(tracks[i], needle)) i,
  ];
  if (order == TrackOrder.original) return slots;
  // Cache the normalized label once and use the source slot for equal keys.
  final keys = {
    for (final i in slots)
      i: switch (order) {
        TrackOrder.artist => tracks[i].artist.toLowerCase(),
        TrackOrder.album => tracks[i].album.toLowerCase(),
        TrackOrder.duration => tracks[i].duration,
        _ => tracks[i].title.toLowerCase(),
      } as Comparable,
  };
  slots.sort((a, b) {
    final sign = keys[a]!.compareTo(keys[b]);
    return sign == 0 ? a.compareTo(b) : sign;
  });
  return slots;
}

// Keep the original objects for queue selections and menu actions.
Future<List<int>> _sort(List<Track> songs, String query, TrackOrder order) =>
    Isolate.run(() => _orderedSlots(songs, query, order));

class TrackView extends ChangeNotifier {
  bool opened = false;
  String query = '';
  TrackOrder order = TrackOrder.original;
  bool get filtered => query.trim().isNotEmpty || order != TrackOrder.original;
  String get identity => filtered ? '${order.name}/${query.trim()}' : '';
  List<Track> _input = const [], rows = const [];
  List<int>? slots;
  int _generation = 0;
  bool sorting = false;

  void set({String? text, TrackOrder? sort, bool? open}) {
    query = text ?? query;
    order = sort ?? order;
    opened = open ?? opened;
    _apply();
  }

  void restore(String filter) {
    if (filter.isEmpty) return close();
    final split = filter.indexOf('/');
    if (split < 0) return;
    final name = filter.substring(0, split);
    final order =
        TrackOrder.values
            .where((o) => o.name == name || o.label == '按$name')
            .firstOrNull ??
        TrackOrder.original;
    set(open: true, sort: order, text: filter.substring(split + 1));
  }

  void close() => set(text: '', sort: TrackOrder.original, open: false);
  void show(List<Track> songs) {
    if (identical(_input, songs)) return;
    _input = songs;
    _apply();
  }

  @override
  void dispose() {
    _generation++;
    super.dispose();
  }

  void _apply() async {
    final generation = ++_generation;
    slots = null;
    sorting = false;
    if (!filtered) {
      rows = _input;
    } else {
      if (_input.length > Session.playlistPageSize) {
        sorting = true;
        rows = const [];
        notifyListeners();
        final result = await _sort(_input, query, order);
        if (generation != _generation) return;
        slots = result;
        sorting = false;
      } else {
        slots = _orderedSlots(_input, query, order);
      }
      rows = [for (final i in slots!) _input[i]];
    }
    notifyListeners();
  }
}

/// PageVisit.Playlist keeps a page-sized window even after a full-list action.
class RecordVisit extends ChangeNotifier {
  RecordVisit(this.session, this.id, this.album);
  final Session session;
  final int id;
  final bool album;
  final view = TrackView();
  int wanted = Session.playlistPageSize;
  List<Track> tracksLoaded = const [];
  List<int> _ids = const [];
  Json? detail;
  int get total => detail?['total'] ?? tracksLoaded.length;
  bool get complete => detail != null && total <= tracksLoaded.length;
  List<int> get remaining =>
      complete ? const [] : _ids.skip(tracksLoaded.length).toList();
  int _revision = -1, _epoch = 0;
  String? error;
  bool loading = false;
  bool Function()? _requireAll;

  @override
  void dispose() {
    _epoch++;
    view.dispose();
    super.dispose();
  }

  int? _targetId;
  void resume({int? targetId}) {
    _targetId = targetId;
    if (!album && session.playlistRevision(id) != _revision) {
      refresh();
    } else if (!complete && error == null) {
      load();
    }
  }

  void refresh() {
    _epoch++;
    _revision = session.playlistRevision(id);
    detail = null;
    tracksLoaded = const [];
    view.show(const []);
    _ids = const [];
    loading = false;
    _requireAll = null;
    load();
  }

  void next() {
    wanted += Session.playlistPageSize;
    load();
  }

  Future<void>? _pending;
  Future<void> load({bool Function()? requireAll}) {
    if (requireAll != null) _requireAll = requireAll;
    if (loading) return _pending!;
    return _pending = _load();
  }

  Future<void> _load() async {
    final epoch = _epoch;
    loading = true;
    error = null;
    notifyListeners();
    try {
      if (detail == null) {
        final data = album
            ? await session.request('album', {'id': id}) as Json
            : await session.firstPage(id);
        if (epoch != _epoch) return;
        final songs = tracks(data['tracks']);
        _ids = (data['ids'] as List?)?.cast<int>() ?? const [];
        // The typed list below retains the tracks; do not keep a second JSON copy.
        detail = Map.of(data)
          ..remove('tracks')
          ..remove('ids');
        tracksLoaded = songs;
        notifyListeners();
      }
      if (!view.filtered && _targetId != null) {
        final target = _ids.indexOf(_targetId!);
        if (target >= wanted) wanted = target + 1;
      }
      _targetId = null;
      while (!complete) {
        final full = view.filtered || (_requireAll?.call() ?? false);
        final offset = tracksLoaded.length;
        if (!full && offset >= wanted) break;
        final limit = full ? 500 : (wanted - offset).clamp(1, 500);
        final ids = _ids.skip(offset).take(limit).toList();
        if (ids.isEmpty) throw const MusicError('曲目加载失败');
        final page = tracks(
          await session.request('playlist_songs', {'ids': ids}),
        );
        if (epoch != _epoch) return;
        if (page.isEmpty) throw const MusicError('曲目加载失败');
        tracksLoaded = [...tracksLoaded, ...page];
        notifyListeners();
      }
    } catch (_) {
      if (epoch == _epoch) {
        error = album
            ? '专辑加载失败'
            : detail == null
            ? '歌单加载失败'
            : '曲目加载失败';
      }
    } finally {
      if (epoch == _epoch) {
        loading = false;
        _requireAll = null;
        view.show(tracksLoaded);
        notifyListeners();
      }
    }
  }
}
