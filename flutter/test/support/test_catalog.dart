import 'dart:async';

import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';

Future<Object?> _offline(String section, Json fields) async =>
    throw const MusicError('Offline test catalog');

class TestCatalog extends Catalog {
  TestCatalog({super.request = _offline});
  final result = Completer<List<Track>>();
  @override
  Future<List<Chart>> charts() async => [];
  @override
  Future<List<Map<String, dynamic>>> search(
    String query,
    String kind,
    int offset,
  ) async => kind == 'song'
      ? [for (final song in await result.future) song.toJson()]
      : [];

  @override
  Future<List<Track>> songs({String? query, int? chart}) async {
    if (query != null) return result.future;
    return [const Track(id: 1, title: '测试歌曲', artist: '测试歌手')];
  }
}
