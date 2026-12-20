import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart' show PlatformException;
import 'package:material_ui/material_ui.dart';

import 'catalog.dart';
import 'desktop_platform.dart';
import 'native.dart';

typedef PlayHistory = ({List<Track> songs, Map<int, DateTime> days});

class Preferences extends ChangeNotifier {
  Preferences(this.persistent, {DesktopPlatform? platform})
    : _platform = platform ?? desktopPlatform;
  final DesktopPlatform _platform;
  static const defaultImageCache = 24 * 1024 * 1024;
  static const defaultDiskCache = 256000000;
  final bool persistent;
  Json data = {};
  int? _owner;
  int? get owner => _owner;
  set owner(int? next) {
    if (next == _owner) return;
    _partMs = 0;
    _owner = next;
  }

  final statistics = ValueNotifier<int>(0);
  Timer? _flush;
  int _partMs = 0;
  int seconds(DateTime day) =>
      own('days')?[day.toIso8601String().split('T').first] ?? 0;
  void listened(int delta, {int? songId}) {
    if (get('record') == false) return;
    if (songId != null && recent.firstOrNull?['id'] == songId) {
      final entry = recent.first;
      entry['heardMs'] = (entry['heardMs'] ?? 0) + delta;
    }
    _partMs += delta;
    if (_partMs < 1000) return;
    final day = DateTime.now();
    final key = day.toIso8601String().split('T').first;
    final days =
        data.putIfAbsent('${_prefix}days', () => <String, dynamic>{}) as Json;
    days[key] = (days[key] ?? 0) + _partMs ~/ 1000;
    _partMs %= 1000;
    _flush ??= Timer(const Duration(seconds: 10), () {
      _flush = null;
      statistics.value++;
      _persist();
    });
  }

  Future<Json?> importPlayback(int id) async {
    if (!persistent || own('imported') == true) return null;
    final file = File('${await _platform.directory}/import-$id.json');
    try {
      if (!await file.exists()) return null;
      final snapshot = jsonDecode(await file.readAsString()) as Json;
      if (_closed || id != owner) return null;
      if (recent.isEmpty) data['${_prefix}recent'] = snapshot['recent'];
      data['${_prefix}days'] = {
        ...snapshot['days'] as Json,
        ...?own('days') as Json?,
      };
      save('imported', true);
      return snapshot;
    } on FileSystemException {
      return null;
    } on FormatException {
      return null;
    }
  }

  bool _closed = false;
  String get _prefix => 'user.${owner ?? "guest"}.';
  int index(String key, int length, [int fallback = 0]) {
    final value = data[key];
    return value is int && value >= 0 && value < length ? value : fallback;
  }

  int get imageBytes => switch (get('imageBytes')) {
    final int bytes when bytes >= 4000000 && bytes <= 256000000 => bytes,
    _ => defaultImageCache,
  };
  int get diskBytes => switch (get('diskBytes')) {
    final int bytes when bytes >= 16000000 && bytes <= 8192000000 => bytes,
    _ => defaultDiskCache,
  };
  int get startup => index('startup', 4);
  int get alignment => index('align', 3, 1);
  ThemeMode get themeMode =>
      ThemeMode.values[index('mode', ThemeMode.values.length)];
  double get lyricScale => switch (data['size']) {
    .84 => .84,
    1.24 => 1.24,
    _ => 1,
  };
  dynamic get(String key) => data[key];
  dynamic own(String key) => get('$_prefix$key');
  void set(String key, dynamic value) {
    data[key] = value;
    notifyListeners();
    _persist();
  }

  Future<void>? _writing;
  void _persist() {
    if (persistent) _writing = _write(jsonEncode(data));
  }

  Future<void> _write(String json) async {
    try {
      await _platform.preferences(json);
    } on PlatformException catch (e) {
      debugPrint('未能保存偏好设置 (${e.code})');
    }
  }

  Future<void> flush() async {
    if (_flush != null) {
      _flush?.cancel();
      _flush = null;
      _persist();
    }
    // The Windows and Linux stores can still have an ordered write in flight.
    await _writing;
  }

  void save(String key, dynamic value) => set('$_prefix$key', value);
  Future<void> load() async {
    if (!persistent) return;
    try {
      final raw = await _platform.preferences();
      if (raw == null || _closed) return;
      final stored = jsonDecode(raw);
      if (stored is! Json) return;
      data = stored;
      notifyListeners();
    } on PlatformException catch (e) {
      debugPrint('无法读取偏好设置 (${e.code})');
    } on FormatException {
      debugPrint('偏好设置格式错误');
    }
  }

  static const tools = {
    'favorite': '喜欢',
    'queue': '待播队列',
    'comments': '歌曲评论',
    'together': '一起听',
    'timer': '定时关闭',
    'quality': '音质',
    'volume': '音量',
    'settings': '播放器显示',
  };
  static const defaultTools = ['favorite', 'queue', 'comments'];
  List<String> get playerTools =>
      (get('tools') as List? ?? defaultTools).cast<String>();
  List<String> get terms => (own('terms') as List? ?? []).cast<String>();
  void remember(String term) {
    if (get('storeSearch') != false) {
      save('terms', [term, ...terms.where((s) => s != term).take(19)]);
    }
  }

  List<int> get pins => (own('pins') as List? ?? []).cast<int>();
  void pin(int id) =>
      save('pins', pins.contains(id) ? ([...pins]..remove(id)) : [id, ...pins]);
  List<Json> get recent => (own('recent') as List? ?? []).cast<Json>();
  // CMP orders both sources by time. Prefer local metadata on a tie
  // and preserve the service's order when timestamps are missing.
  List<Track> mergedRecent(List<Json> remote) => history(remote).songs;

  PlayHistory? _lastHistory;
  List? _lastLocal;
  List<Json>? _lastRemote;
  PlayHistory history(List<Json> remote) {
    final local = own('recent') as List?;
    if (identical(local, _lastLocal) &&
        identical(remote, _lastRemote) &&
        _lastHistory != null) {
      return _lastHistory!;
    }
    _lastLocal = local;
    _lastRemote = remote;
    final entries = [...recent, ...remote].indexed.toList();
    int time(Json e) => e['at'] ?? 0;
    entries.sort((a, b) {
      final order = time(b.$2).compareTo(time(a.$2));
      return order != 0 ? order : a.$1.compareTo(b.$1);
    });
    final seen = <int>{}, songs = <Track>[], days = <int, DateTime>{};
    for (final (_, item) in entries) {
      final id = item['id'] as int;
      if (!seen.add(id)) continue;
      songs.add(Track.online(item));
      if (time(item) > 0) {
        final played = DateTime.fromMillisecondsSinceEpoch(time(item));
        days[id] = DateTime(played.year, played.month, played.day);
      }
    }
    return _lastHistory = (songs: songs, days: days);
  }

  void record(Track song) {
    if (get('record') == false || song.id == null) return;
    final previous = recent.where((e) => e['id'] == song.id).firstOrNull;
    final now = DateTime.now().millisecondsSinceEpoch;
    final entry = <String, dynamic>{
      ...song.toJson(),
      'count': (previous?['count'] ?? 0) + 1,
      'at': now,
      if (previous == null)
        'firstAt': now
      else if (previous['firstAt'] != null)
        'firstAt': previous['firstAt']
      else if (previous['count'] == 1 && previous['at'] != null)
        'firstAt': previous['at'],
      'heardMs': previous?['heardMs'] ?? 0,
    };
    save('recent', [
      entry,
      ...recent.where((e) => e['id'] != song.id).take(99),
    ]);
  }

  int offset(Track song) => own('offset.${song.id ?? song.path}') ?? 0;
  void adjust(Track song, int ms) => save('offset.${song.id ?? song.path}', ms);
  @override
  void dispose() {
    _flush?.cancel();
    statistics.dispose();
    _closed = true;
    super.dispose();
  }
}

class Prefs extends InheritedNotifier<Preferences> {
  const Prefs({super.key, required Preferences settings, required super.child})
    : super(notifier: settings);
  static Preferences of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<Prefs>()!.notifier!;
}
