import 'package:flutter/foundation.dart';

import 'account.dart';
import 'browse.dart';
import 'catalog.dart';
import 'native.dart';

const searchFacets = {
  'all': '综合',
  'song': '单曲',
  'playlist': '歌单',
  'artist': '歌手',
  'album': '专辑',
  'lyrics': '歌词',
};

class SearchVisit extends ChangeNotifier {
  SearchVisit(Catalog catalog, Json args)
    : facet = args['kind'] ?? 'all',
      results = CatalogSearch(catalog, args['query'] ?? '');
  String facet;
  CatalogSearch results;
  String get query => results.query;
  void search(String raw) {
    final term = raw.trim();
    if (term == query) return;
    results.dispose();
    results = CatalogSearch(results.catalog, term);
    notifyListeners();
  }

  @override
  void dispose() {
    results.dispose();
    super.dispose();
  }

  void select(String kind) {
    if (facet == kind) return;
    facet = kind;
    notifyListeners();
  }
}

/// Single and combined search share a song sequence but keep their own scroll
/// position. The other facets have independent paging cursors.
class CatalogSearch {
  CatalogSearch(this.catalog, this.query);
  final Catalog catalog;
  final String query;
  late final songs = _tracks('song'), lyrics = _tracks('lyrics');
  late final playlists = _entries('playlist'),
      artists = _entries('artist'),
      albums = _entries('album');
  final expanded = <int>{};
  final _samples = <int, Future<PlaylistSample>>{};
  Json? exact;
  Future<PlaylistSample> samples(int id, {bool retry = false}) {
    if (retry) _samples.remove(id);
    return _samples.putIfAbsent(
      id,
      () async => sample(
        await catalog.request('playlist', {'id': id, 'offset': 0, 'limit': 3})
            as Json,
      ),
    );
  }

  CatalogPage<Track> _tracks(String kind) =>
      CatalogPage((s) => s.id!, (offset) async {
        final rows = tracks(await catalog.search(query, kind, offset));
        return (items: rows, more: rows.length == 24, total: null);
      });
  CatalogPage<Json> _entries(String kind) =>
      CatalogPage((e) => e['id'], (offset) async {
        final rows = await catalog.search(query, kind, offset);
        if (kind == 'artist' && offset == 0) {
          final matches = rows.where(
            (entry) =>
                (entry['title'] as String).trim().toLowerCase() ==
                query.toLowerCase(),
          );
          exact = matches.length == 1 ? matches.first : null;
        }
        return (items: rows, more: rows.length == 24, total: null);
      });
  Map<String, CatalogPage<Object>> get overview => {
    'song': songs,
    'playlist': playlists,
    'artist': artists,
    'album': albums,
  };
  void dispose() {
    for (final page in [...overview.values, lyrics]) {
      page.dispose();
    }
  }

  void load(String facet) {
    final pages = facet == 'all'
        ? overview.values
        : [facet == 'lyrics' ? lyrics : overview[facet]!];
    for (final page in pages) {
      if (page.items.isEmpty && page.error == null) page.loadMore();
    }
  }
}
