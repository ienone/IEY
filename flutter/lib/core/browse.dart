import 'package:flutter/foundation.dart';

import 'account.dart';
import 'catalog.dart';
import 'native.dart';

typedef Slice<T> = ({List<T> items, bool more, int? total});

/// CatalogSearch.kt advances the upstream offset by the unfiltered page size.
/// The endpoint may repeat its last page even if it advertised more results.
class CatalogPage<T> extends ChangeNotifier {
  CatalogPage(this.id, this.fetch);
  final int Function(T) id;
  final Future<Slice<T>> Function(int offset) fetch;
  final _seen = PageIndex();
  final items = <T>[];
  int offset = 0;
  int? total;
  bool busy = false, complete = false;
  String? error;

  Future<void> loadMore() async {
    if (busy || complete) return;
    busy = true;
    error = null;
    notifyListeners();
    try {
      final page = await fetch(offset);
      final accepted = _seen.accept(page.items.map(id).toList(growable: false));
      items.addAll(accepted.map((i) => page.items[i]));
      offset += page.items.length;
      total = page.total ?? total;
      complete = !page.more || accepted.isEmpty;
      if (complete) _seen.dispose();
    } on MusicError catch (e) {
      error = e.message;
    } finally {
      busy = false;
      notifyListeners();
    }
  }
}

typedef PlaylistSample = ({List<Track> rows, List<int> remaining, int total});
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
  Future<List<Chart>>? _charts;
  Future<List<Track>>? _songs;
  Future<List<Json>>? _tags, _lists;
  final _previews = <int, Future<PlaylistSample>>{};
  Future<List<Chart>> charts({bool refresh = false}) {
    if (refresh) _charts = null;
    return _charts ??= catalog.charts();
  }

  void clearSongs() => _songs = null;

  Future<List<Track>> songs({bool refresh = false}) {
    if (refresh) clearSongs();
    return _songs ??= catalog.songs();
  }

  Future<PlaylistSample> preview(int id, {bool refresh = false}) {
    if (refresh) _previews.remove(id);
    return _previews.putIfAbsent(
      id,
      () async => sample(
        await library('playlist', {'id': id, 'offset': 0, 'limit': 3}) as Json,
      ),
    );
  }

  Future<List<Json>> recommended({bool refresh = false}) {
    if (refresh) _lists = null;
    return _lists ??= library('recommended')
        .then((r) => (r as List).cast<Json>());
  }

  Future<List<Json>> categories({bool refresh = false}) {
    if (refresh) _tags = null;
    return _tags ??= library('categories').then((result) {
      final seen = <String>{};
      return (result as List)
          .cast<Json>()
          .where((e) => seen.add(e['name']))
          .toList();
    });
  }
}

enum PlaylistTab { recommended, popular, featured }

class PlaylistDiscovery {
  PlaylistDiscovery({required this.tab, required this.category});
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
    page = _create();
  }

  CatalogPage<Json> _create() {
    final selected = category, highQuality = featured;
    int before = 0;
    return CatalogPage((p) => p['id'], (offset) async {
      final data = await library('discover', {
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
