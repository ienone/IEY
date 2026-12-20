import 'dart:io';

import 'catalog.dart';
import 'desktop_platform.dart';
import 'preferences.dart';

/// Keep access grants for selected folders while any of their tracks remain.
/// A grant can also represent a single file selected in the picker.
class LocalLibrary {
  LocalLibrary(this.catalog, this.prefs, this.platform);
  final Catalog catalog;
  final Preferences prefs;
  final DesktopPlatform platform;
  final _grants = <String>{};
  List<Track> _tracks = const [];
  List<Track> get tracks => _tracks;

  Future<void> restore() async {
    _grants.addAll(await platform.musicAccess());
    final paths = prefs.get('files');
    if (paths is List) {
      _merge(paths.whereType<String>().map(Track.fromPath));
    }
  }

  void _merge(Iterable<Track> batch) {
    _tracks = {
      for (final track in batch.followedBy(_tracks)) track.path!: track,
    }.values.toList(growable: false);
  }

  // null means the picker was cancelled. An empty folder is a distinct result.
  Future<List<Track>?> pick({required bool folder}) async {
    final root = folder ? await catalog.folder() : null;
    if (folder && root == null) return null;
    final files = root == null
        ? await catalog.open()
        : await catalog.scan(root);
    if (files.isEmpty) return folder ? const [] : null;
    if (root == null) {
      _grants.addAll(files.map((s) => s.path!));
    } else {
      _grants.add(root);
    }
    _merge(files);
    return files;
  }

  void forget(Track song) {
    _tracks = _tracks.where((e) => song.path != e.path).toList(growable: false);
    // Index surviving paths once instead of scanning the collection for every
    // grant. File.parent handles Windows drives, UNC paths and Unix roots.
    final live = <String>{};
    for (final t in _tracks) {
      live.add(t.path!);
      var parent = File(t.path!).parent;
      while (live.add(parent.path)) {
        parent = parent.parent;
      }
    }
    _grants.retainAll(live);
  }

  Future<bool> persist() async {
    if (!prefs.persistent) return true;
    prefs.set('files', [for (final track in _tracks) track.path!]);
    final requested = _grants.toList();
    final saved = await platform.musicAccess(requested);
    return saved.toSet().containsAll(requested);
  }
}
