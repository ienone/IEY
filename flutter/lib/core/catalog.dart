import 'dart:io';

import 'package:file_selector/file_selector.dart';

import 'native.dart';

String? catalogByline(Json item) =>
    item['by'] as String? ?? (item['artists'] as List?)?.join(' / ');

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
    this.deviceId,
    this.path,
    this.duration = 0,
  });
  final String title, artist, album;
  final String? cover, path;
  final int? id, artistId, albumId;
  // A device ID is local to this library. It must never be used for service
  // requests, cloud reports or invitations to listen together.
  final int? deviceId;
  int? get historyId => deviceId ?? id;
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
    if (deviceId != null) 'deviceId': deviceId,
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
  factory Track.online(Json song) {
    final refs = (song['artistRefs'] as List?)?.cast<Json>() ?? const <Json>[];
    return Track(
      title: song['title'],
      path: song['path'],
      deviceId: song['deviceId'],
      cloud: song['cloud'] == true,
      artist: song['artist'] ?? catalogByline(song) ?? '',
      album: song['album'],
      artistId: song['artistId'] ?? refs.firstOrNull?['id'],
      artistRefs: refs,
      albumId: song['albumId'],
      cover: song['cover'],
      id: song['id'],
      duration: song['duration'],
    );
  }
  factory Track.indexed(Json data) => Track(
    title: data['title'] as String,
    artist: data['artist'] as String? ?? '本地音乐',
    album: data['album'] as String,
    cover: data['cover'] as String?,
    duration: data['duration'] as int,
    path: data['path'] as String,
    deviceId: data['deviceId'] as int?,
  );
  factory Track.fromPath(String path) => Track(
    title: XFile(path).name.replaceFirst(RegExp(r'\.[^.]+$'), ''),
    artist: '本地音乐',
    path: path,
  );
}

typedef Chart = ({int id, String title, String? cover});

typedef SessionRequest = Future<Object?> Function(String, Json);

Future<Object?> library(String section, [Json fields = const {}]) => send({
  'op': 'library',
  'action': {'section': section, ...fields},
});

class Catalog {
  Catalog({this.request = library});
  final SessionRequest request;

  Future<List<String>> suggestions(String query) async {
    final rows = await request('terms', {'query': query}) as List;
    return rows
        .cast<String>()
        .map((s) => s.trim())
        .where((s) => s.isNotEmpty && s != query)
        .toSet()
        .take(6)
        .toList();
  }

  Future<List<Chart>> charts() async {
    final rows = await request('charts', const {}) as List;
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
    final rows = await request('search', {
      'query': query,
      'kind': kind,
      'offset': offset,
    }) as List;
    return rows.cast<Json>();
  }

  Future<List<Track>> songs({String? query, int? chart}) async {
    final rows = switch ((query, chart)) {
      (final query?, _) => await request('search', {
        'kind': 'song',
        'query': query,
        'offset': 0,
        'limit': 50,
      }) as List,
      (_, final id?) =>
        (await request('playlist', {'id': id, 'offset': 0}) as Json)['tracks']
            as List,
      _ => await request('songs', const {}) as List,
    };
    return rows.cast<Json>().map(Track.online).toList(growable: false);
  }

  static const extensions = ['mp3', 'flac', 'm4a', 'wav', 'ogg', 'aac', 'mp4'];
  Future<String?> pickLyrics() async {
    final file = await openFile(
      acceptedTypeGroups: const [
        XTypeGroup(label: '歌词', extensions: ['lrc']),
      ],
    );
    return file?.path;
  }

  Future<String?> folder() => getDirectoryPath();
  Future<List<String>> scan(String root, {void Function()? onSkipped}) async {
    final paths = <String>[];
    final folder = Directory(root);
    final pending = [folder];
    while (pending.isNotEmpty) {
      final next = pending.removeLast();
      try {
        await for (final entry in next.list(followLinks: false)) {
          if (entry is Directory) {
            pending.add(entry);
          } else if (entry is File &&
              extensions.contains(entry.path.split('.').last.toLowerCase())) {
            paths.add(entry.path);
          }
        }
      } on FileSystemException {
        if (next == folder) rethrow;
        onSkipped?.call();
      }
    }
    paths.sort();
    return paths;
  }

  Future<List<String>> open() async {
    const music = XTypeGroup(label: '音频', extensions: extensions);
    return (await openFiles(acceptedTypeGroups: [music]))
        .map((file) => file.path)
        .toList(growable: false);
  }
}
