import 'account.dart';
import 'browse.dart';
import 'cached_request.dart';
import 'catalog.dart';
import 'native.dart';

enum SavedMedia {
  artists('artist', '歌手', '位'),
  albums('album', '专辑', '张');

  const SavedMedia(this.kind, this.label, this.unit);
  final String kind, label, unit;
  String get title => '收藏的$label';
  String count(int n) => '$n $unit';
}

class CloudContents {
  CloudContents(Json data)
    : used = data['used'],
      capacity = data['total'],
      songs = [
        for (final item in (data['tracks'] as List).cast<Json>())
          Track.online(item..['cloud'] = true),
      ];
  final int? used, capacity;
  final List<Track> songs;
}

class ListenerFacts {
  ListenerFacts(Json data)
    : avatar = data['avatar'],
      name = data['name'],
      background = data['background'],
      signature = data['signature'],
      level = data['level'],
      songs = data['songs'],
      follows = data['follows'],
      fans = data['fans'];
  final String? avatar, name, background, signature;
  final int? level, songs, follows, fans;
}

typedef RankingArtist = ({int id, String name, int songs});

class PlayRanking {
  PlayRanking(Json data)
    : songs = tracks(data['tracks']),
      counts = (data['counts'] as List).cast<int>();
  final List<Track> songs;
  final List<int> counts;
  late final List<RankingArtist> artists = _rankArtists();

  List<RankingArtist> _rankArtists() {
    // Each credited artist counts once per ranked song. Break ties by first credit.
    final credits = <int, ({String name, int songs, int first})>{};
    for (final song in songs) {
      final seen = <int>{};
      for (final artist in song.artists) {
        final id = artist['id'] as int?;
        if (id == null || id <= 0 || !seen.add(id)) continue;
        final prev = credits[id];
        credits[id] = (
          name: prev?.name ?? artist['name'] as String,
          songs: (prev?.songs ?? 0) + 1,
          first: prev?.first ?? credits.length,
        );
      }
    }
    final entries = credits.entries.toList()
      ..sort((a, b) {
        final order = b.value.songs.compareTo(a.value.songs);
        return order != 0 ? order : a.value.first.compareTo(b.value.first);
      });
    return [
      for (final e in entries.take(3))
        (id: e.key, name: e.value.name, songs: e.value.songs),
    ];
  }
}

/// Owned by one signed-in session. Overview panels and full pages read the same
/// pages, and a successful library mutation invalidates just its collection.
class PersonalLibrary {
  PersonalLibrary(this._request);
  final SessionRequest _request;

  void dispose() {
    for (final page in _saved.values) {
      page.dispose();
    }
    _saved.clear();
  }

  final _saved = <SavedMedia, CatalogPage<Json>>{};
  CatalogPage<Json> saved(SavedMedia media) => _saved.putIfAbsent(
    media,
    () => CatalogPage<Json>((v) => v['id'], (offset) async {
      final data = await _request(media.name, {'offset': offset}) as Json;
      return (
        items: (data['items'] as List).cast<Json>(),
        more: data['more'] == true,
        total: data['total'] as int?,
      );
    }),
  );
  void changed(String kind) {
    for (final item in SavedMedia.values) {
      if (kind == item.kind) _saved.remove(item)?.dispose();
    }
  }

  final _profile = CachedRequest<ListenerFacts>();
  Future<ListenerFacts> profile({bool refresh = false}) => _profile.read(
    () => _request(
      'profile',
      const {},
    ).then((data) => ListenerFacts(data as Json)),
    refresh: refresh,
  );

  final _cloud = CachedRequest<CloudContents>();
  void invalidateCloud() => _cloud.clear();
  Future<CloudContents> cloud({bool refresh = false}) => _cloud.read(
    () =>
        _request('cloud', const {}).then((data) => CloudContents(data as Json)),
    refresh: refresh,
  );

  DateTime? _date;
  final _ranking = <bool, CachedRequest<PlayRanking>>{};
  Future<PlayRanking> ranking(DateTime day, bool week, {bool refresh = false}) {
    if (day != _date) {
      _date = day;
      _ranking.clear();
    }
    return _ranking
        .putIfAbsent(week, CachedRequest<PlayRanking>.new)
        .read(
          () => _request('record', {
            'week': week,
          }).then((data) => PlayRanking(data as Json)),
          refresh: refresh,
        );
  }

  // Return to an inspected song with all sections already laid out, so
  // PageStorage can restore the previous position before the first frame.
  final _songDetails = <int, Json>{};
  Json songDetails(int id) {
    final sections = _songDetails.remove(id) ?? <String, dynamic>{};
    _songDetails[id] = sections;
    if (_songDetails.length > 8) _songDetails.remove(_songDetails.keys.first);
    return sections;
  }

  final _portraits = <int, CachedRequest<String?>>{};
  Future<String?> portrait(int id) {
    if (_portraits.length >= 12 && !_portraits.containsKey(id)) {
      _portraits.remove(_portraits.keys.first);
    }
    return _portraits
        .putIfAbsent(id, CachedRequest<String?>.new)
        .read(() async => await _request('portrait', {'id': id}) as String?);
  }
}
