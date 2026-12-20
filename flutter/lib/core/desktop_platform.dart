import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';

import 'native.dart';

final DesktopPlatform desktopPlatform = Platform.isMacOS
    ? MacDesktop()
    : FileDesktop();

const projectPages = {
  'home': '',
  'issues': '/issues',
  'releases': '/releases',
  'latest': '/releases/latest',
};

abstract class DesktopPlatform {
  Future<Json>? _pendingInfo;
  Future<Json> get _info => _pendingInfo ??= _loadInfo();

  Future<Json> _loadInfo() async {
    try {
      return await send({'op': 'desktop_info'}) as Json;
    } on MusicError catch (error) {
      _pendingInfo = null;
      throw PlatformException(
        code: error.kind ?? 'storage',
        message: error.message,
      );
    }
  }

  Future<String> get directory async => (await _info)['directory'];
  Future<String> get libraryDirectory async =>
      Directory.fromUri(Directory(await directory).uri.resolve('music')).path;
  Future<Directory?> get artworkDirectory async {
    final path = (await _info)['artwork'] as String?;
    return path == null ? null : Directory(path);
  }

  Future<String?> version() async {
    const product = String.fromEnvironment('IEY_PRODUCT_VERSION');
    return product.isEmpty ? (await _info)['version'] : product;
  }

  Future<String?> preferences([String? value]);
  Future<String?> audio([String? value]);
  Future<Json?> resume(int owner);
  Future<void> checkpoint(Json value);
  Future<void> forget(int owner);
  Future<List<String>> musicAccess([List<String>? paths]) async => paths ?? [];
  Future<bool> open(String page);
}

class MacDesktop extends DesktopPlatform {
  static const _channel = MethodChannel('studio.iey.music/player');
  @override
  Future<String?> version() => _channel.invokeMethod<String>('version');
  @override
  Future<String?> preferences([String? value]) =>
      _channel.invokeMethod<String>('preferences', value);
  @override
  Future<String?> audio([String? value]) =>
      _channel.invokeMethod<String>(value == null ? 'restore' : 'save', value);
  @override
  Future<Json?> resume(int owner) =>
      _channel.invokeMapMethod<String, dynamic>('resume', owner);
  @override
  Future<void> checkpoint(Json value) =>
      _channel.invokeMethod<void>('checkpoint', value);
  @override
  Future<void> forget(int owner) =>
      _channel.invokeMethod<void>('forget', owner);
  @override
  Future<List<String>> musicAccess([List<String>? paths]) async =>
      await _channel.invokeListMethod<String>('musicAccess', paths) ?? [];
  @override
  Future<bool> open(String page) async =>
      await _channel.invokeMethod<bool>('project', page) ?? false;
}

// Serialize cursor and queue writes so a late save cannot undo a logout.
class FileDesktop extends DesktopPlatform {
  Future<void> _pending = Future.value();
  Future<T> _serial<T>(Future<T> Function() operation) {
    final result = _pending.then((_) async {
      try {
        return await operation();
      } on FileSystemException catch (e) {
        throw PlatformException(code: 'storage', message: e.message);
      }
    });
    // The caller owns the failure. The next operation must still run.
    _pending = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  Future<File> _file(String key) async => File('${await directory}/$key.json');
  Future<String?> _read(String key) async {
    final file = await _file(key);
    if (!await file.exists()) return null;
    return file.readAsString();
  }

  Future<void> _write(String key, String data) async {
    final file = await _file(key);
    final dir = await file.parent.createTemp('.save-');
    try {
      final temp = await File('${dir.path}/data')
          .writeAsString(data, flush: true);
      await temp.rename(file.path);
    } finally {
      await dir.delete(recursive: true);
    }
  }

  Future<String?> _setting(String key, String? value) => _serial(() async {
    if (value == null) return _read(key);
    await _write(key, value);
    return null;
  });
  @override
  Future<String?> preferences([String? value]) =>
      _setting('preferences', value);
  @override
  Future<String?> audio([String? value]) => _setting('audio', value);
  Future<void> _remove(String key) async {
    final file = await _file(key);
    if (await file.exists()) await file.delete();
  }

  @override
  Future<Json?> resume(int owner) => _serial(() async {
    final raw = await _read('queue-$owner');
    if (raw == null) return null;
    final base = jsonDecode(raw);
    if (base is! Json || base['owner'] != owner || base['queue'] is! String) {
      throw const FormatException('Invalid queue');
    }
    final cursor = await _read('cursor-$owner');
    if (cursor == null) return base;
    // A bad position update must not discard the last complete snapshot.
    try {
      final state = jsonDecode(cursor);
      if (state is! Json ||
          state['owner'] != owner ||
          state['position'] is! int) {
        return base;
      }
      return {...state, 'queue': base['queue']};
    } on FormatException {
      return base;
    }
  });

  // Position updates never read, decode or rewrite the full track list.
  @override
  Future<void> checkpoint(Json value) => _serial(() async {
    final owner = value['owner'] as int;
    final key = 'queue-$owner';
    if (value['queue'] != null) {
      // Invalidate the old cursor before replacing its queue. If interrupted,
      // the previous complete snapshot is still internally consistent.
      await _remove('cursor-$owner');
      await _write(key, jsonEncode(value));
    } else {
      if (!await (await _file(key)).exists()) {
        throw PlatformException(code: 'missing_queue');
      }
      await _write('cursor-$owner', jsonEncode(value));
    }
  });

  @override
  Future<void> forget(int owner) => _serial(() async {
    await _remove('queue-$owner');
    await _remove('cursor-$owner');
  });

  @override
  Future<bool> open(String page) async {
    final path = projectPages[page];
    if (path == null) return false;
    final url = 'https://github.com/ienone/IEY$path';
    try {
      final result = Platform.isWindows
          ? await Process.run('rundll32.exe', [
              'url.dll,FileProtocolHandler',
              url,
            ])
          : await Process.run('xdg-open', [url]);
      return result.exitCode == 0;
    } on ProcessException {
      return false;
    }
  }
}
