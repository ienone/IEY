import 'package:flutter/foundation.dart';

import 'account.dart';
import 'cached_request.dart';
import 'catalog.dart';
import 'location.dart';
import 'native.dart';

typedef Slice<T> = ({List<T> items, bool more, int? total});

/// CatalogSearch.kt advances the upstream offset by the unfiltered page size.
/// The endpoint may repeat its last page even if it advertised more results.
class CatalogPage<T> extends ChangeNotifier {
  CatalogPage(this.id, this.fetch);
  final int Function(T) id;
  final Future<Slice<T>> Function(int offset) fetch;
  final _seen = <int>{};
  final items = <T>[];
  int offset = 0;
  int? total;
  bool busy = false, complete = false;
  String? error;

  bool _disposed = false;
  @override
  void dispose() {
    _disposed = true;
    _seen.clear();
    super.dispose();
  }

  Future<void> loadMore() async {
    if (_disposed || busy || complete) return;
    busy = true;
    error = null;
    notifyListeners();
    try {
      final page = await fetch(offset);
      if (_disposed) return;
      final before = items.length;
      items.addAll(page.items.where((item) => _seen.add(id(item))));
      offset += page.items.length;
      total = page.total ?? total;
      complete = !page.more || items.length == before;
      if (complete) _seen.clear();
    } on MusicError catch (e) {
      error = e.message;
    } finally {
      busy = false;
      if (!_disposed) notifyListeners();
    }
  }
}

typedef PlaylistSample = ({List<Track> rows, List<int> remaining, int total});
Future<PlaylistSample> playlistSample(Catalog catalog, int id) async => sample(
  await catalog.request('playlist', {'id': id, 'offset': 0, 'limit': 3})
      as Json,
);

PlaylistSample sample(Json page) {
  final rows = tracks(page['tracks']);
  final ids = (page['ids'] as List?)?.cast<int>() ?? const <int>[];
  return (
    rows: rows,
    remaining: ids.skip(rows.length).toList(growable: false),
    total: page['total'] as int,
  );
}

/// Shared by Home, Discover and their full lists for one account and day.
class DiscoverFeed {
  DiscoverFeed(this.catalog);
  final Catalog catalog;
  final day = DateTime.now();
  final _charts = CachedRequest<List<Chart>>();
  final _songs = CachedRequest<List<Track>>();
  final _tags = CachedRequest<List<Json>>();
  final _lists = CachedRequest<List<Json>>();
  final _previews = <int, CachedRequest<PlaylistSample>>{};

  Future<List<Chart>> charts({bool refresh = false}) =>
      _charts.read(catalog.charts, refresh: refresh);

  void clearSongs() => _songs.clear();
  Future<List<Track>> songs({bool refresh = false}) =>
      _songs.read(catalog.songs, refresh: refresh);

  Future<PlaylistSample> preview(int id, {bool refresh = false}) => _previews
      .putIfAbsent(id, CachedRequest<PlaylistSample>.new)
      .read(() => playlistSample(catalog, id), refresh: refresh);

  Future<List<Json>> recommended({bool refresh = false}) => _lists.read(
    () => catalog
        .request('recommended', const {})
        .then((r) => (r as List).cast<Json>()),
    refresh: refresh,
  );

  Future<List<Json>> categories({bool refresh = false}) {
    return _tags.read(
      () => catalog.request('categories', const {}).then((result) {
        final seen = <String>{};
        return (result as List)
            .cast<Json>()
            .where((e) => seen.add(e['name']))
            .toList();
      }),
      refresh: refresh,
    );
  }
}

class SongCollection {
  SongCollection(this._request, this.kind, this.args) {
    if (kind == 'fm') args ??= const RadioMode('default');
    if (kind == 'releases') args ??= const ReleaseRegion(0);
    load();
  }
  final SessionRequest _request;
  final String kind;
  MusicSource? args;
  late Future<List<Track>> songs;

  void load() {
    final fields = switch (args) {
      MediaRef(:final id) => {'id': id},
      _ => args?.toJson() ?? const <String, dynamic>{},
    };
    songs = _request(kind == 'releases' ? 'new' : kind, fields).then(tracks);
  }
}

enum PlaylistTab { recommended, popular, featured }

class PlaylistDiscovery {
  PlaylistDiscovery(this.catalog, {required this.tab, required this.category});
  final Catalog catalog;
  PlaylistTab tab;
  String category;
  String? group;
  late CatalogPage<Json> page = _create();
  bool get featured => tab == PlaylistTab.featured;
  int revision = 0;
  bool _lastFeatured = false;

  void select(PlaylistTab next, String name, List<Json> tags) {
    tab = next;
    if (next == PlaylistTab.recommended) return;
    if (featured &&
        !tags.any((t) => t['name'] == name && t['featured'] == true)) {
      name = '全部';
    }
    if (name == category && featured == _lastFeatured) return;
    if (_lastFeatured != featured) group = null;
    category = name;
    _lastFeatured = featured;
    revision++;
    page.dispose();
    page = _create();
  }

  void dispose() => page.dispose();

  CatalogPage<Json> _create() {
    final selected = category, highQuality = featured;
    int before = 0;
    return CatalogPage((p) => p['id'], (offset) async {
      final data = await catalog.request('discover', {
        'category': selected,
        'offset': offset,
        'featured': highQuality,
        'before': before,
      }) as Json;
      before = data['before'] ?? before;
      return (
        items: (data['items'] as List).cast<Json>(),
        more: data['more'] as bool,
        total: null,
      );
    });
  }
}
