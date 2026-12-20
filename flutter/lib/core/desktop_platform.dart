import 'dart:io';

import 'package:flutter/services.dart';

import 'checkpoint.dart';
import 'media/controls.dart';
import 'media/system.dart';
import 'native.dart';
import 'updates.dart';

final DesktopPlatform desktopPlatform = Platform.isMacOS
    ? MacDesktop()
    : DesktopPlatform();

class DesktopPlatform {
  MediaControls mediaControls() => systemMediaControls();

  // Windows and Linux already use native window decorations.
  Future<void> titleBarPressed(Duration timeStamp) async {}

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

  Future<List<String>> musicAccess([List<String>? paths]) async => paths ?? [];

  // Serialize writes so a late save cannot undo a logout.
  Future<void> _pending = Future.value();
  Future<T> _serial<T>(Future<T> Function() operation) {
    final result = _pending.then((_) async {
      try {
        return await operation();
      } on MusicError catch (error) {
        throw PlatformException(
          code: error.kind ?? 'storage',
          message: error.message,
        );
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
  Future<String?> preferences([String? value]) =>
      _setting('preferences', value);
  Future<String?> audio([String? value]) => _setting('audio', value);

  Future<Object?> _store(String owner, Json action) => _serial(
    () async => send({
      'op': 'checkpoint',
      'directory': await directory,
      'owner': owner,
      'action': action,
    }),
  );

  Future<QueueCheckpoint?> resume(String owner) async {
    final snapshot = await _store(owner, {'kind': 'read'}) as Json?;
    return snapshot == null ? null : QueueCheckpoint.fromJson(snapshot);
  }

  Future<String> replaceQueue(
    String owner,
    List<Json> rows,
    QueueCursor cursor,
  ) async => await _store(owner, {
    'kind': 'replace',
    'queue': rows,
    'head': cursor.toJson(),
  }) as String;

  Future<void> moveCursor(
    String owner,
    String revision,
    QueueCursor cursor,
  ) async {
    await _store(owner, {
      'kind': 'move',
      'revision': revision,
      'head': cursor.toJson(),
    });
  }

  Future<void> forget(String owner) async {
    await _store(owner, {'kind': 'forget'});
  }

  Future<bool> open(ProjectLink link) async {
    final url = link.url;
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

class MacDesktop extends DesktopPlatform {
  static const _channel = MethodChannel('studio.iey.music/player');
  @override
  Future<void> titleBarPressed(Duration timeStamp) =>
      _channel.invokeMethod<void>('titleBarPressed', timeStamp.inMicroseconds);
  @override
  Future<String?> version() => _channel.invokeMethod<String>('version');
  @override
  Future<List<String>> musicAccess([List<String>? paths]) async =>
      await _channel.invokeListMethod<String>('musicAccess', paths) ?? [];
  @override
  Future<bool> open(ProjectLink link) async =>
      await _channel.invokeMethod<bool>('project', link.url) ?? false;
}
