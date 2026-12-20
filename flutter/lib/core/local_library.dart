import 'dart:io';

import 'catalog.dart';
import 'desktop_platform.dart';
import 'native.dart';

/// The same folder grant may cover several imported files. Keep it until the
/// final track under it is removed. The original audio is never modified.
class LocalLibrary {
  LocalLibrary(this.catalog, this.platform, {required this.persistent});

  final Catalog catalog;
  final DesktopPlatform platform;
  final bool persistent;
  final _grants = <String>{};
  List<Track> _tracks = const [];
  List<Track> get tracks => _tracks;
  Future<void> _pending = Future.value();

  // Order edits across file pickers, startup restoration and removal. The
  // next action can still run after a failed read or a cancelled picker.
  Future<T> _edit<T>(Future<T> Function() action) {
    final result = _pending.then((_) => action());
    _pending = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  Future<List<String>> _index(Json action) async {
    final result = await send({
      'op': 'device_library',
      'directory': await platform.libraryDirectory,
      'action': action,
    }) as Json;
    final rows = (result['tracks'] as List).cast<Json>();
    _tracks = rows.map(Track.indexed).toList(growable: false);
    return (result['skipped'] as List).cast<String>();
  }

  Future<void> restore() => _edit(() async {
    if (!persistent) return;
    _grants.addAll(await platform.musicAccess());
    await _index({'kind': 'read'});
  });

  // null means the picker was cancelled. An empty folder is a distinct result.
  Future<({List<Track> tracks, int skipped})?> pick({
    required bool folder,
  }) async {
    final root = folder ? await catalog.folder() : null;
    if (folder && root == null) return null;
    var skipped = 0;
    final paths = root == null
        ? await catalog.open()
        : await catalog.scan(root, onSkipped: () => skipped++);
    if (paths.isEmpty) {
      return folder ? (tracks: const <Track>[], skipped: skipped) : null;
    }
    final selected = paths.toSet();
    return _edit(() async {
      if (persistent) {
        final unreadable = await _index({
          'kind': 'import',
          'paths': selected.toList(),
        });
        skipped += unreadable.length;
        selected.removeAll(unreadable);
        if (selected.isEmpty) {
          return (tracks: const <Track>[], skipped: skipped);
        }
        if (root == null) {
          _grants.addAll(selected);
        } else {
          _grants.add(root);
        }
      } else {
        _tracks = {
          ..._tracks.map((t) => t.path!),
          ...selected,
        }.map(Track.fromPath).toList(growable: false);
      }
      final byPath = {for (final t in _tracks) t.path!: t};
      return (
        tracks: [for (final path in selected) ?byPath[path]],
        skipped: skipped,
      );
    });
  }

  Future<void> forget(Track song) => _edit(() async {
    if (persistent) {
      await _index({'kind': 'forget', 'path': song.path!});
    } else {
      _tracks = _tracks
          .where((e) => song.path != e.path)
          .toList(growable: false);
    }
    final live = <String>{};
    for (final t in _tracks) {
      live.add(t.path!);
      var parent = File(t.path!).parent;
      while (live.add(parent.path)) {
        parent = parent.parent;
      }
    }
    _grants.retainAll(live);
  });

  Future<bool> saveAccess() => _edit(() async {
    if (!persistent) return true;
    final requested = _grants.toList();
    final saved = await platform.musicAccess(requested);
    return saved.toSet().containsAll(requested);
  });
}
