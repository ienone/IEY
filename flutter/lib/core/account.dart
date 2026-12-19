import 'package:flutter/foundation.dart';

import 'catalog.dart';
import 'native.dart';

Future<Object?> account(String method, [Json fields = const {}]) => send({
  'op': 'account',
  'action': {'method': method, ...fields},
});
Future<Object?> library(String section, [Json fields = const {}]) => send({
  'op': 'library',
  'action': {'section': section, ...fields},
});

List<Track> tracks(Object? data) =>
    (data as List).cast<Json>().map(Track.online).toList(growable: false);

class Session extends ChangeNotifier {
  Json? profile;
  int? get id => profile?['id'] as int?;
  bool restoring = false;
  String? error;
  String? syncError;
  List<Json> lists = const [];
  List<Track> favorites = const [];
  Set<int> liked = {};
  final _editing = <int>{};
  bool syncing = false;
  bool likesReady = false;
  int _epoch = 0;
  int _likesVersion = 0;

  Future<void> restore() async {
    if (restoring) return;
    final ticket = ++_epoch;
    restoring = true;
    error = null;
    notifyListeners();
    try {
      final data = await account('restore') as Json?;
      if (ticket == _epoch) adopt(data);
    } catch (e) {
      if (ticket == _epoch) {
        error = e.toString();
        restoring = false;
        notifyListeners();
      }
    }
  }

  void adopt(Json? user) {
    ++_epoch;
    profile = user;
    error = syncError = null;
    restoring = syncing = false;
    lists = const [];
    favorites = const [];
    liked = {};
    likesReady = false;
    _editing.clear();
    notifyListeners();
    if (user != null) refresh();
  }

  Future<void> refresh() async {
    if (syncing || id == null) return;
    final epoch = _epoch;
    final version = _likesVersion;
    syncing = true;
    syncError = null;
    notifyListeners();
    try {
      await Future.wait([
        library('lists').then((result) {
          if (epoch == _epoch) {
            lists = (result as List).cast<Json>();
            notifyListeners();
          }
        }),
        library('likes').then((result) {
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
    await account('logout');
    if (epoch == _epoch) adopt(null);
  }

  Future<Object?> change(String section, Json args) async {
    if (id == null) throw const MusicError('请先登录');
    final epoch = _epoch;
    final result = await library(section, {'owner': id, ...args});
    if (_epoch != epoch) throw const MusicError('账号已切换');
    return result;
  }

  Future<void> toggle(Track song) async {
    if (!likesReady) {
      if (!syncing) await refresh();
      if (!likesReady) throw const MusicError('喜欢的音乐尚未同步，请稍后重试');
    }
    final key = song.id!;
    if (!_editing.add(key)) return;
    final add = !liked.contains(key);
    try {
      await change('heart', {'id': key, 'liked': add});
      ++_likesVersion;
      if (add) {
        liked.add(key);
      } else {
        liked.remove(key);
      }
      favorites = [if (add) song, ...favorites.where((s) => s.id != key)];
      notifyListeners();
    } finally {
      _editing.remove(key);
    }
  }

  @override
  void dispose() {
    ++_epoch;
    super.dispose();
  }
}
