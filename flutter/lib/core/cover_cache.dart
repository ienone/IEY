import 'dart:convert';
import 'dart:io';

import 'package:crypto/crypto.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart' show PlatformException;

typedef DownloadedCover = ({Uint8List bytes, bool cacheable});

/// One index for the process that holds the directory lock. File timestamps
/// preserve least-recently-used order across launches, without a second journal.
class CoverCache extends ChangeNotifier {
  CoverCache(Future<Directory?> directory, this._limit) {
    _pending = _open(directory);
  }

  static final _filename = RegExp(r'^[a-f0-9]{64}\.cover$');
  static final _thumbnail = RegExp(r'^param=\d+y\d+$');

  static bool accepts(Uri source) =>
      source.scheme == 'https' &&
      source.host.endsWith('.music.126.net') &&
      source.userInfo.isEmpty &&
      !source.hasPort &&
      source.path.toLowerCase().endsWith('.jpg') &&
      !source.hasFragment &&
      (!source.hasQuery || _thumbnail.hasMatch(source.query));

  late final Directory _directory;
  RandomAccessFile? _lock;
  late Future<void> _pending;
  final _sizes = <String, int>{};
  int _limit, _size = 0, _generation = 0;
  bool _closed = false;
  int get limit => _limit;
  int? get used => _lock == null ? null : _size;
  Future<void> get settled => _pending;

  Future<void> _open(Future<Directory?> location) async {
    RandomAccessFile? handle;
    try {
      final path = await location;
      if (path == null || _closed) return;
      _directory = await path.create(recursive: true);
      handle = await _file('.lock').open(mode: FileMode.append);
      await handle.lock();
      final files = <({String key, FileStat stat})>[];
      await for (final entry in path.list(followLinks: false)) {
        if (entry is! File) continue;
        final name = entry.uri.pathSegments.last;
        if (name == '.pending') {
          await entry.delete();
        } else if (_filename.hasMatch(name)) {
          final stat = await entry.stat();
          if (stat.type == FileSystemEntityType.file) {
            files.add((key: name, stat: stat));
          }
        }
      }
      files.sort((a, b) => a.stat.modified.compareTo(b.stat.modified));
      for (final file in files) {
        _sizes[file.key] = file.stat.size;
        _size += file.stat.size;
      }
      await _trim(_limit);
      _lock = handle;
      handle = null;
      if (!_closed) notifyListeners();
    } on FileSystemException {
      // Another process may own the cache. Streaming covers remains available.
    } on PlatformException catch (error) {
      debugPrint('无法打开封面缓存 (${error.code})');
    } finally {
      await handle?.close();
    }
  }

  File _file(String name) => File.fromUri(_directory.uri.resolve(name));
  Future<T> _serial<T>(Future<T> Function() operation) {
    final result = _pending.then((_) => operation());
    _pending = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  Future<void> _remove(String key) async {
    try {
      await _file(key).delete();
    } on PathNotFoundException {
      // The OS can reclaim cache files independently of the app.
    }
    _size -= _sizes.remove(key) ?? 0;
  }

  Future<void> _trim(int bytes) async {
    while (_sizes.isNotEmpty && (_size > bytes || bytes == 0)) {
      await _remove(_sizes.keys.first);
    }
  }

  Future<Uint8List?> _read(String key) async {
    if (_closed || _lock == null || !_sizes.containsKey(key)) return null;
    final file = _file(key);
    try {
      final bytes = await file.readAsBytes();
      await file.setLastModified(DateTime.now());
      _sizes[key] = _sizes.remove(key)!;
      return bytes;
    } on PathNotFoundException {
      _size -= _sizes.remove(key) ?? 0;
      if (!_closed) notifyListeners();
      return null;
    }
  }

  Future<void> _save(String key, Uint8List bytes, int ticket) async {
    if (_closed ||
        ticket != _generation ||
        _lock == null ||
        bytes.isEmpty ||
        bytes.length > _limit ||
        _sizes.containsKey(key)) {
      return;
    }
    final temp = await _file('.pending').create(exclusive: true);
    try {
      await temp.writeAsBytes(bytes);
      await _trim(_limit - bytes.length);
      await temp.rename(_file(key).path);
    } on FileSystemException {
      await temp.delete();
      rethrow;
    }
    _sizes[key] = bytes.length;
    _size += bytes.length;
    if (!_closed) notifyListeners();
  }

  /// Decode before committing. A damaged entry gets one fresh network read.
  Future<T> load<T>(
    Uri source,
    Future<DownloadedCover> Function(Uri) download,
    Future<T> Function(Uint8List) decode,
  ) async {
    if (!accepts(source) || _closed) {
      return decode((await download(source)).bytes);
    }
    final key = '${sha256.convert(utf8.encode(source.toString()))}.cover';
    final ticket = _generation;
    try {
      final bytes = await _serial(() => _read(key));
      if (bytes != null) {
        try {
          return await decode(bytes);
        } on Exception {
          await _serial(() async {
            if (!_closed && ticket == _generation) await _remove(key);
          });
        }
      }
    } on FileSystemException {
      // Disk errors should not prevent the network fallback.
    }
    final response = await download(source);
    final image = await decode(response.bytes);
    if (response.cacheable && !_closed) {
      try {
        await _serial(() => _save(key, response.bytes, ticket));
      } on FileSystemException catch (error) {
        debugPrint('封面缓存写入失败 (${error.osError?.errorCode})');
      }
    }
    return image;
  }

  Future<void> resize(int capacity) => _serial(() async {
    if (_lock == null || _closed) return;
    await _trim(capacity);
    _limit = capacity;
    if (!_closed) notifyListeners();
  });

  Future<void> clear() {
    _generation++;
    return _serial(() async {
      if (_lock == null || _closed) return;
      await _trim(0);
      if (!_closed) notifyListeners();
    });
  }

  @override
  void dispose() {
    _closed = true;
    _serial(() async {
      await _lock?.close();
      _lock = null;
    });
    super.dispose();
  }
}
