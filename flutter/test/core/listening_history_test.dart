import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/listening_history.dart';
import 'package:iey_flutter/core/preferences.dart';

class _Store extends DesktopPlatform {
  String? saved;
  @override
  Future<String?> preferences([String? value]) async {
    if (value != null) saved = value;
    return saved;
  }
}

Track _track(int id) => Track(id: id, title: '歌曲 $id', artist: '测试歌手');

void main() {
  test('A saturated play count preserves first play and millisecond credit', () {
    final track = _track(1);
    final history = ListeningHistory([
      {...track.toJson(), 'count': 0x7fffffff, 'at': 20, 'firstAt': 10, 'heardMs': 1234},
    ], null);
    history.record(track, 30, selection: 1);
    expect(history.stats(1), (count: 0x7fffffff, firstAt: 10, heardMs: 1234, at: 30));
  });

  test('Search terms use the same normalization and limit as Android', () {
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    prefs
      ..remember('A   Band')
      ..remember('  第二首 ')
      ..remember(' a\tBand ')
      ..remember('   ')
      ..remember('🎤' * 81);
    expect(prefs.terms, ['a Band', '第二首']);
    for (var i = 0; i <= 12; i++) {
      prefs.remember('track $i');
    }
    expect(prefs.terms.length, 12);
    expect(prefs.terms.first, 'track 12');
    expect(prefs.terms.last, 'track 1');
    prefs
      ..set('storeSearch', false)
      ..remember('hidden');
    expect(prefs.terms.first, 'track 12');
  });

  test('A replay after eviction and restart preserves precise, private listener totals', () async {
    final disk = _Store();
    final prefs = Preferences(true, platform: disk)..owner = 3;
    final first = _track(1);
    prefs.record(first);
    final timestamp = prefs.plays.stats(1)!.firstAt;
    prefs.listened(1684, songId: 1);
    for (var i = 2; i <= 101; i++) {
      prefs.record(_track(i));
    }
    await prefs.flush();
    prefs.dispose();
    final reopened = Preferences(true, platform: disk)..owner = 3;
    addTearDown(reopened.dispose);
    await reopened.load();
    expect(reopened.plays.recent.length, 100);
    expect(reopened.plays.length, 101);
    expect(reopened.plays.stats(1)?.heardMs, 1684);
    expect(reopened.plays.archive['1'], isNot(contains('title')));
    reopened
      ..record(first)
      ..listened(521, songId: 1);
    final stats = reopened.plays.stats(1)!;
    expect(stats.firstAt, timestamp);
    expect(stats.count, 2);
    expect(stats.heardMs, 2205);
    expect(reopened.plays.archive, isNot(contains('1')));
    expect(reopened.plays.length, 101);
    reopened.owner = 4;
    expect(reopened.plays.length, 0);
    reopened.record(first);
    reopened.owner = 3;
    reopened.clearHistory();
    expect(reopened.plays.length, 0);
    expect(reopened.plays.stats(1), isNull);
    expect(reopened.own('older'), isNull);
    reopened.owner = 4;
    expect(reopened.plays.stats(1)?.count, 1);
  });

  test('Device history uses the current index and never stores paths or stale covers', () {
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    const id = (1 << 62) + 7;
    Track local(String title) => Track(
      deviceId: id,
      path: '/private/audio.wav',
      title: title,
      artist: '未知',
    );
    final first = local('原始标签');
    prefs
      ..record(first)
      ..listened(220, songId: id);
    expect(jsonEncode(prefs.own('recent')), isNot(contains('audio.wav')));
    expect(jsonEncode(prefs.own('recent')), isNot(contains('原始标签')));
    final file = local('更新标签');
    final remote = [_track(7).toJson()];
    final updated = prefs.plays.merge(remote, [file]);
    expect(updated.songs.first.title, '更新标签');
    expect(updated.songs.first.id, isNull);
    expect(updated.days.keys, contains(id));
    expect(prefs.plays.stats(id)?.heardMs, 220);
    expect(prefs.plays.merge(remote, const []).songs.single.id, 7);
    expect(Track.online(file.toJson()).historyId, id);
    prefs
      ..set('record', false)
      ..record(file)
      ..listened(511, songId: id);
    expect(prefs.plays.stats(id)?.count, 1);
    expect(prefs.plays.stats(id)?.heardMs, 220);
  });

  test('Closing before a whole second still persists song time', () async {
    final disk = _Store();
    final prefs = Preferences(true, platform: disk);
    prefs
      ..record(_track(4))
      ..listened(332, songId: 4);
    await prefs.flush();
    prefs.dispose();
    final next = Preferences(true, platform: disk);
    addTearDown(next.dispose);
    await next.load();
    expect(next.plays.stats(4)?.heardMs, 332);
    expect(next.listeningDays, isEmpty);
    expect(next.own('days'), isNull);
  });

  test('An unreadable row does not break browsing or the next play', () async {
    final disk = _Store()
      ..saved = jsonEncode({
        'user.guest.recent': [
          {'id': -1, 'title': 'Missing data'},
          {..._track(7).toJson(), 'count': '3'},
          {..._track(8).toJson(), 'at': 9000000000000000},
          _track(6).toJson(),
        ],
        'user.guest.older': {
          '2': 'unfinished',
          '3': {'count': -2},
        },
        'user.guest.days': 'unfinished',
        'user.guest.terms': [7, 'ok'],
        'user.guest.pins': ['wrong', 42],
      });
    final prefs = Preferences(true, platform: disk);
    addTearDown(prefs.dispose);
    await prefs.load();
    expect(prefs.plays.merge(const [], const []).songs.single.id, 6);
    expect(prefs.plays.length, 1);
    expect(prefs.terms, ['ok']);
    expect(prefs.pins, [42]);
    prefs
      ..record(_track(2))
      ..listened(1500, songId: 2);
    expect(prefs.plays.stats(2)?.count, 1);
    expect(prefs.seconds(DateTime.now()), 1);
    await prefs.flush();
  });

  test('The local storage limit never truncates remote results', () {
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    prefs.record(_track(5));
    final remote = [for (var i = 1; i <= 119; i++) _track(i).toJson()];
    final rows = prefs.plays.merge(remote, const []).songs;
    expect(rows.length, 119);
    expect(rows.first.id, 5);
    expect(rows.last.id, 119);
    expect(prefs.plays.length, 1);
  });
}
