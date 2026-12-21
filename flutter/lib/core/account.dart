import 'package:flutter/foundation.dart';

import 'authentication.dart';
import 'cached_request.dart';
import 'catalog.dart';
import 'native.dart';
import 'personal.dart';

Future<Object?> account(String method, [Json fields = const {}]) => send({
  'op': 'account',
  'action': {'method': method, ...fields},
});
List<Track> tracks(Object? data) =>
    (data as List).cast<Json>().map(Track.online).toList(growable: false);

class ArtistInfo {
  ArtistInfo(Json data)
    : title = data['title'],
      portrait = data['portrait'],
      cover = data['cover'],
      biography = data['description'],
      songs = tracks(data['tracks']);
  final String title;
  final String? portrait, cover, biography;
  final List<Track> songs;
}

class Session extends ChangeNotifier {
  Session({this.request = library, SessionRequest authenticate = account})
    : auth = Authentication(authenticate),
      _music = PersonalLibrary(request);
  final SessionRequest request;
  final Authentication auth;

  PersonalLibrary _music;
  PersonalLibrary get music => _music;

  void _resetLibrary() {
    _music.dispose();
    _music = PersonalLibrary(request);
    _recent.clear();
  }

  Json? profile;
  int? get id => profile?['id'] as int?;
  bool restoring = false;
  bool _corruptSession = false;
  String? error;
  String? syncError;
  List<Json> lists = const [];
  List<Json> get playlists =>
      lists.where((row) => row['favorites'] != true).toList();

  List<Json> ordered(List<int> pins) {
    final pinnedIds = pins.toSet();
    return [
      ...pinned(pins),
      ...playlists.where((row) => !pinnedIds.contains(row['id'])),
    ];
  }

  List<Json> pinned(List<int> ids) {
    final byId = {for (final row in playlists) row['id']: row};
    return [for (final id in ids) ?byId[id]];
  }

  // A preview and the neighbours it preloads share the playlist order with
  // the first page. Only keep the three live decks' ID lists in Dart.
  final _previews = <int, Future<Json>>{};
  Future<Json> playlistPreview(int id) {
    final existing = _previews.remove(id);
    if (existing != null) return _previews[id] = existing;
    while (_previews.length >= 3) {
      _previews.remove(_previews.keys.first);
    }
    late final Future<Json> load;
    load = request('playlist', {'id': id, 'offset': 0, 'limit': 5})
        .then((value) => value as Json)
        .catchError((Object e) {
          if (_previews[id] == load) _previews.remove(id);
          throw e;
        });
    return _previews[id] = load;
  }

  final _revisions = <int, int>{};
  int playlistRevision(int id) => _revisions[id] ?? 0;
  static const playlistPageSize = 50;

  Future<Json> firstPage(int id) async {
    final cached = _previews[id];
    if (cached == null) {
      return await request('playlist', {
        'id': id,
        'offset': 0,
        'limit': playlistPageSize,
      }) as Json;
    }
    final page = await cached;
    final rows = page['tracks'] as List;
    final ids = (page['ids'] as List?)?.cast<int>();
    if (ids == null || ids.length <= rows.length) return page;
    final more = await request('playlist_songs', {
      'ids': ids
          .skip(rows.length)
          .take(playlistPageSize - rows.length)
          .toList(),
    }) as List;
    return {
      ...page,
      'tracks': [...rows, ...more],
    };
  }

  final _recent = CachedRequest<List<Json>>();
  List<Json>? get cachedRecent => _recent.value;
  Future<List<Json>> recent({bool refresh = false}) => _recent.read(
    () async => id == null
        ? const <Json>[]
        : (await request('recent', const {}) as List).cast<Json>(),
    refresh: refresh,
  );

  Json? get likedPlaylist => lists
      .where((p) => p['favorites'] == true && p['owner'] == id)
      .firstOrNull;
  Json? heartSource(Track? current) {
    final list = likedPlaylist;
    if (list == null || favorites.isEmpty) return null;
    final seed =
        favorites.where((t) => t.id == current?.id).firstOrNull ??
        favorites.first;
    return {'playlist': list['id'], 'song': seed.id};
  }

  final _artists = <int, Future<ArtistInfo>>{};
  Future<ArtistInfo> artist(int id, {bool refresh = false}) {
    final cached = _artists.remove(id);
    if (!refresh && cached != null) return _artists[id] = cached;
    if (_artists.length >= 6) _artists.remove(_artists.keys.first);
    late final Future<ArtistInfo> pending;
    pending = request('artist', {'id': id})
        .then((data) => ArtistInfo(data as Json))
        .catchError((Object error) {
          if (_artists[id] == pending) _artists.remove(id);
          throw error;
        });
    return _artists[id] = pending;
  }

  List<Track> favorites = const [];
  Set<int> liked = {};
  final _editing = <int>{};
  bool syncing = false;
  final _levels = <int, Future<Set<String>?>>{};
  Future<Set<String>?> qualitiesFor(int id) {
    if (_levels.length >= 32 && !_levels.containsKey(id)) {
      _levels.remove(_levels.keys.first);
    }
    final cached = _levels[id];
    if (cached != null) return cached;
    late final Future<Set<String>?> result;
    result = request('qualities', {'id': id})
        .then<Set<String>?>((value) => (value as List).cast<String>().toSet())
        .catchError((Object _) {
          if (identical(_levels[id], result)) _levels.remove(id);
          return null;
        });
    return _levels[id] = result;
  }

  final Map<int, Future<int?>> _hearts = {};
  Future<int?> hearts(int id) {
    if (_hearts.length >= 300 && !_hearts.containsKey(id)) {
      _hearts.remove(_hearts.keys.first);
    }
    final cached = _hearts[id];
    if (cached != null) return cached;
    final pending = request('hearts', {
      'id': id,
    }).then<int?>((value) => value as int);
    late final Future<int?> result;
    result = pending.catchError((Object _) {
      if (identical(_hearts[id], result)) _hearts.remove(id);
      return null;
    });
    return _hearts[id] = result;
  }

  bool likesReady = false;
  bool _disposed = false;
  int _epoch = 0;
  int _likesVersion = 0;

  Future<void> restore() async {
    if (restoring) return;
    final ticket = ++_epoch;
    restoring = true;
    _corruptSession = false;
    error = null;
    notifyListeners();
    try {
      final data = await auth.restore();
      if (ticket == _epoch) adopt(data);
    } catch (e) {
      if (ticket == _epoch) {
        _corruptSession = e is MusicError && e.kind == 'corrupt_session';
        error = e is MusicError ? e.message : '恢复登录失败';
        restoring = false;
        notifyListeners();
      }
    }
  }

  Future<void> continueAsGuest() async {
    if (_disposed || id != null || error == null) return;
    error = null;
    notifyListeners();
    // Transient failures must remain recoverable on the next launch.
    if (!_corruptSession) return;
    final ticket = _epoch;
    try {
      await auth.discardCorrupt();
    } on MusicError catch (e) {
      if (ticket != _epoch) return;
      error = e.message;
      notifyListeners();
    }
  }

  void adopt(Json? user) {
    if (_disposed) return;
    ++_epoch;
    profile = user;
    _hearts.clear();
    _levels.clear();
    _previews.clear();
    _artists.clear();
    _resetLibrary();
    _revisions.clear();
    error = syncError = null;
    restoring = syncing = false;
    lists = const [];
    favorites = const [];
    liked = {};
    likesReady = false;
    _editing.clear();
    notifyListeners();
    if (user != null) {
      refresh();
    }
  }

  Future<void> refresh({bool reloadLibrary = false}) async {
    if (syncing || id == null) return;
    if (reloadLibrary) _resetLibrary();
    final epoch = _epoch;
    final version = _likesVersion;
    syncing = true;
    syncError = null;
    notifyListeners();
    try {
      await Future.wait([
        request('lists', const {}).then((result) {
          if (epoch == _epoch) {
            lists = (result as List).cast<Json>();
            notifyListeners();
          }
        }),
        request('likes', const {}).then((result) {
          if (epoch == _epoch && version == _likesVersion) {
            final data = result as Json;
            favorites = tracks(data['tracks']);
            likesReady = true;
            liked = (data['ids'] as List).cast<int>().toSet();
            notifyListeners();
          }
        }),
      ]);
    } catch (e) {
      if (epoch == _epoch) syncError = e.toString();
    } finally {
      if (epoch == _epoch) {
        syncing = false;
        notifyListeners();
      }
    }
  }

  Future<void> logout() async {
    final epoch = _epoch;
    await auth.logout();
    if (epoch == _epoch) adopt(null);
  }

  Future<Object?> change(String section, Json args) async {
    if (id == null) throw const MusicError('请先登录');
    final epoch = _epoch;
    final result = await request(section, {...args, 'owner': id});
    if (_epoch != epoch) throw const MusicError('账号已切换');
    if (section == 'create') {
      final created = result as Json;
      lists = [created, ...lists.where((row) => row['id'] != created['id'])];
      notifyListeners();
    }
    if (section == 'save' && args['kind'] != 'playlist') {
      music.changed(args['kind']);
      notifyListeners();
    }
    if (section == 'match_cloud' || section == 'remove_cloud') {
      music.invalidateCloud();
    }
    if (const {
      'edit',
      'delete',
      'add',
      'remove',
      'edit_tracks',
    }.contains(section)) {
      final key = args['id'] as int;
      _previews.remove(key);
      _revisions[key] = playlistRevision(key) + 1;
    }
    return result;
  }

  Future<void> toggle(Track song) async {
    final epoch = _epoch;
    if (!likesReady) {
      if (!syncing) await refresh();
      if (epoch != _epoch) throw const MusicError('账号已切换');
      if (!likesReady) throw const MusicError('喜欢的音乐尚未同步，请稍后重试');
    }
    final key = song.id!;
    if (!_editing.add(key)) return;
    final add = !liked.contains(key);
    try {
      await change('heart', {'id': key, 'liked': add});
      if (epoch != _epoch) throw const MusicError('账号已切换');
      ++_likesVersion;
      _hearts.remove(key);
      if (add) {
        liked.add(key);
      } else {
        liked.remove(key);
      }
      favorites = [if (add) song, ...favorites.where((s) => s.id != key)];
      notifyListeners();
    } finally {
      if (epoch == _epoch) _editing.remove(key);
    }
  }

  @override
  void dispose() {
    _disposed = true;
    ++_epoch;
    _music.dispose();
    super.dispose();
  }
}
