import 'dart:io';

import 'package:file_selector/file_selector.dart';

import 'native.dart';

class Track {
  const Track({
    required this.title,
    required this.artist,
    this.album = '',
    this.cloud = false,
    this.artistId,
    this.artistRefs = const [],
    this.albumId,
    this.cover,
    this.id,
    this.path,
    this.duration = 0,
  });
  final String title, artist, album;
  final String? cover, path;
  final int? id, artistId, albumId;
  final int duration;
  final List<Json> artistRefs;
  List<Json> get artists => artistRefs.isNotEmpty
      ? artistRefs
      : [
          if (artistId != null) {'id': artistId, 'name': artist},
        ];
  final bool cloud;

  Json toJson() => {
    'id': id,
    if (path != null) 'path': path,
    if (cloud) 'cloud': true,
    'title': title,
    'artist': artist,
    'album': album,
    'artistId': artistId,
    if (artistRefs.isNotEmpty) 'artistRefs': artistRefs,
    'albumId': albumId,
    'cover': cover,
    'duration': duration,
  };
  factory Track.online(Json song) => Track(
    title: song['title'],
    path: song['path'],
    cloud: song['cloud'] == true,
    artist: song['artist'],
    album: song['album'],
    artistId: song['artistId'],
    artistRefs: (song['artistRefs'] as List?)?.cast<Json>() ?? const [],
    albumId: song['albumId'],
    cover: song['cover'],
    id: song['id'],
    duration: song['duration'],
  );
  factory Track.fromPath(String path) => Track.local(XFile(path));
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

  Future<List<Json>> search(String query, String kind, int offset) async {
    final rows = await send({
      'op': 'library',
      'action': {
        'section': 'search',
        'query': query,
        'kind': kind,
        'offset': offset,
      },
    }) as List;
    return rows.cast<Json>();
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

  static const extensions = ['mp3', 'flac', 'm4a', 'wav', 'ogg', 'aac'];
  Future<String?> folder() => getDirectoryPath();
  Future<List<Track>> scan(String root) async {
    final paths = <String>[];
    await for (final f in Directory(
      root,
    ).list(recursive: true, followLinks: false)) {
      if (f is File &&
          extensions.contains(f.path.split('.').last.toLowerCase())) {
        paths.add(f.path);
      }
    }
    paths.sort();
    return paths.map(Track.fromPath).toList();
  }

  Future<List<Track>> open() async {
    const music = XTypeGroup(label: '音频', extensions: extensions);
    return (await openFiles(acceptedTypeGroups: [music]))
        .map(Track.local)
        .toList(growable: false);
  }
}
