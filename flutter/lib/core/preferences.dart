import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart' show PlatformException;
import 'package:material_ui/material_ui.dart';

import 'catalog.dart';
import 'desktop_platform.dart';
import 'listening_history.dart';
import 'native.dart';

// Names are the existing on-disk keys. Each switch has one default shared by
// the controls that edit it and the features that read it.
enum PreferenceFlag {
  auto(false),
  record(true),
  sync(false),
  storeSearch(true),
  credits(true),
  showTools(true),
  side(true),
  openOnLyrics(false),
  spectrum(false),
  blur(true),
  word(true),
  media(true),
  contrast(false),
  reduced(false),
  pinPanel(false),
  squareArtist(true),
  compactRail(false),
  useCustom(false);

  const PreferenceFlag(this.initial);
  final bool initial;
}

enum AmbientMode { off, player, app }

class Preferences extends ChangeNotifier {
  bool operator [](PreferenceFlag flag) => option(flag.name, flag.initial);
  void operator []=(PreferenceFlag flag, bool value) => set(flag.name, value);

  AmbientMode get ambient =>
      AmbientMode.values[index(
        'ambient',
        AmbientMode.values.length,
        AmbientMode.player.index,
      )];
  set ambient(AmbientMode mode) => set('ambient', mode.index);

  final DesktopPlatform platform = desktopPlatform;
  static const defaultImageCache = 24000000;
  static const defaultDiskCache = 256000000;
  Json _data = {};
  int? _owner;
  int? get owner => _owner;
  set owner(int? next) {
    if (next == _owner) return;
    _partMs = 0;
    _owner = next;
    _history = null;
  }

  final statistics = ValueNotifier<int>(0);
  Timer? _flush;
  int _partMs = 0;
  Json? get _days => switch (own('days')) {
    final Json days => days,
    _ => null,
  };

  Iterable<DateTime> get listeningDays =>
      _days?.keys.map(DateTime.tryParse).whereType<DateTime>() ?? const [];

  int seconds(DateTime day) {
    final value = _days?[day.toIso8601String().split('T').first];
    return value is int ? value : 0;
  }

  void listened(int delta, {int? songId}) {
    if (!this[PreferenceFlag.record] || delta <= 0) return;
    final credited = songId != null && plays.credit(songId, delta);
    _partMs += delta;
    if (_partMs >= 1000) {
      final day = DateTime.now();
      final key = day.toIso8601String().split('T').first;
      final days = _days ?? <String, dynamic>{};
      days[key] = seconds(day) + _partMs ~/ 1000;
      _data['${_prefix}days'] = days;
      _partMs %= 1000;
    } else if (!credited) {
      return;
    }
    _flush ??= Timer(const Duration(seconds: 10), () {
      _flush = null;
      statistics.value++;
      _persist();
    });
  }

  bool _closed = false;
  String get _prefix => 'user.${owner ?? "guest"}.';
  int index(String key, int length, [int fallback = 0]) {
    final value = _data[key];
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
  double get lyricScale => switch (_data['size']) {
    .84 => .84,
    1.24 => 1.24,
    _ => 1,
  };
  Object? get(String key) => _data[key];
  Object? own(String key) => get('$_prefix$key');
  T option<T extends Object>(String key, T fallback) {
    final value = get(key);
    return value is T ? value : fallback;
  }

  void set(String key, Object? value) => update({key: value});
  void update(Map<String, Object?> fields) {
    _data.addAll(fields);
    notifyListeners();
    _persist();
  }

  Future<void>? _writing;
  void _persist() {
    _writing = _write(jsonEncode(_data));
  }

  Future<void> _write(String json) async {
    try {
      await platform.preferences(json);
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
    // A write can still be in flight after the debounce timer fired.
    await _writing;
  }

  void save(String key, Object? value) => set('$_prefix$key', value);
  Future<void> load() async {
    try {
      final raw = await platform.preferences();
      if (raw == null || _closed) return;
      final stored = jsonDecode(raw);
      if (stored is! Json) return;
      _history = null;
      _data = stored;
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
  List<String> get playerTools => switch (get('tools')) {
    final List values =>
      values.whereType<String>().where(tools.containsKey).toSet().toList(),
    _ => defaultTools,
  };

  List<String> get terms => switch (own('terms')) {
    final List values => values.whereType<String>().toList(),
    _ => const [],
  };
  static final _whitespace = RegExp(r'\p{White_Space}+', unicode: true);

  void remember(String term) {
    if (!this[PreferenceFlag.storeSearch]) return;
    final seen = <String>{};
    final recent = <String>[];
    for (final raw in [term, ...terms.take(12)]) {
      final value = raw.replaceAll(_whitespace, ' ').trim();
      if (value.isEmpty || value.length > 160) continue;
      if (seen.add(value.toLowerCase())) recent.add(value);
      if (recent.length == 12) break;
    }
    save('terms', recent);
  }

  List<int> get pins => switch (own('pins')) {
    final List values => values.whereType<int>().toList(),
    _ => const [],
  };
  void pin(int id) =>
      save('pins', pins.contains(id) ? ([...pins]..remove(id)) : [id, ...pins]);
  ListeningHistory? _history;
  ListeningHistory get plays =>
      _history ??= ListeningHistory(own('recent'), own('older'));

  void record(Track song, {int? selection}) {
    if (!this[PreferenceFlag.record] || song.historyId == null) return;
    plays.record(
      song,
      DateTime.now().millisecondsSinceEpoch,
      selection: selection,
    );
    _data['${_prefix}older'] = plays.archive;
    save('recent', plays.recent);
  }

  void clearHistory() {
    _history = null;
    _data.remove('${_prefix}older');
    save('recent', <Json>[]);
  }

  int offset(Track song) {
    final value = own('offset.${song.historyId ?? song.path}');
    return value is int ? value : 0;
  }

  void adjust(Track song, int ms) =>
      save('offset.${song.historyId ?? song.path}', ms);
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
