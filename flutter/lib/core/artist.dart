import 'account.dart';
import 'browse.dart';
import 'catalog.dart';
import 'native.dart';

enum ArtistSection {
  popular('热门歌曲'),
  all('全部歌曲'),
  albums('专辑');

  const ArtistSection(this.label);
  final String label;
}

class ArtistBrowse {
  ArtistBrowse(this.session, this.id, this.active)
    : detail = session.artist(id);
  final Session session;
  final int id;
  ArtistSection active;
  void dispose() {
    songs.dispose();
    releases.dispose();
  }

  Future<ArtistInfo> detail;
  late final songs = CatalogPage<Track>((t) => t.id!, (offset) async {
    final items = tracks(
      await session.request('artist_songs', {'id': id, 'offset': offset}),
    );
    return (items: items, more: items.length == 24, total: null);
  });
  late final releases = CatalogPage<Json>((t) => t['id'], (offset) async {
    final items = (await session.request('artist_albums', {
      'id': id,
      'offset': offset,
    }) as List).cast<Json>();
    return (items: items, more: items.length == 24, total: null);
  });
}
