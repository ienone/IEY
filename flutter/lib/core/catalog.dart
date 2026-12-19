import 'package:file_selector/file_selector.dart';

import 'native.dart';

class Track {
  const Track({
    required this.title,
    required this.artist,
    this.album = '',
    this.cover,
    this.id,
    this.path,
    this.duration = 0,
  });
  final String title, artist, album;
  final String? cover, path;
  final int? id;
  final int duration;

  factory Track.online(Json song) => Track(
    title: song['title'],
    artist: song['artist'],
    album: song['album'],
    cover: song['cover'],
    id: song['id'],
    duration: song['duration'],
  );
  factory Track.local(XFile file) => Track(
    title: file.name.replaceFirst(RegExp(r'\.[^.]+$'), ''),
    artist: '本地音乐',
    path: file.path,
  );
}

typedef Chart = ({int id, String title, String? cover});

class Catalog {
  Future<List<Chart>> charts() async {
    final rows = await send({'op': 'charts'}) as List;
    return [
      for (final row in rows.cast<Json>())
        (
          id: row['id'] as int,
          title: row['title'] as String,
          cover: row['cover'] as String?,
        ),
    ];
  }

  Future<List<Track>> songs({String? query, int? chart}) async {
    final rows = await send(
      query != null
          ? {'op': 'search', 'query': query}
          : chart != null
          ? {'op': 'playlist', 'id': chart}
          : {'op': 'songs'},
    ) as List;
    return rows.cast<Json>().map(Track.online).toList(growable: false);
  }

  Future<List<Track>> open() async {
    const music = XTypeGroup(
      label: '音频',
      extensions: ['mp3', 'flac', 'm4a', 'wav', 'ogg', 'aac'],
    );
    return (await openFiles(acceptedTypeGroups: [music]))
        .map(Track.local)
        .toList(growable: false);
  }
}
