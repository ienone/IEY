import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/pair.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/ui/player/stage.dart';

class TestPair extends PairSession {
  TestPair(super.player, super.session);
  final response = Completer<Json>();
  final writes = <Json>[];
  @override
  Future<Object?> call(String method, [Json data = const {}]) async {
    switch (method) {
      case 'connect':
        return {'link': 'fixture', 'room': 'test', 'created': false};
      case 'poll':
        return response.future;
      case 'send':
        writes.add(data);
      case 'leave':
        return null;
      default:
        fail('unexpected command');
    }
    return null;
  }
}

void main() {
  test(
    'Heart requests coalesce, retry after failure and respect account changes',
    () async {
      final pending = <Completer<int>>[];
      final session = Session(
        request: (section, args) {
          final call = Completer<int>();
          pending.add(call);
          return call.future;
        },
      );
      addTearDown(session.dispose);
      final first = session.hearts(1);
      expect(session.hearts(1), same(first));
      pending.single.completeError(const MusicError('offline'));
      expect(await first, isNull);
      final retry = session.hearts(1);
      expect(pending, hasLength(2));
      session.adopt(null);
      final fresh = session.hearts(1);
      pending[1].completeError(const MusicError('stale'));
      expect(await retry, isNull);
      pending.last.complete(0);
      expect(await fresh, 0);
      expect(session.hearts(1), same(fresh));
    },
  );

  const a = Track(id: 1, title: 'first', artist: 'artist', duration: 3000);
  const b = Track(id: 2, title: 'second', artist: 'artist', duration: 4000);
  const file = Track(path: 'local.wav', title: 'local', artist: '');
  test(
    'Recent music merges local and cloud history in stable playback order',
    () {
      final prefs = Preferences(false);
      addTearDown(prefs.dispose);
      prefs.save('recent', [
        {...a.toJson(), 'at': 30},
        {...b.toJson(), 'at': 20},
      ]);
      final rows = prefs.plays.merge([
        {...b.toJson(), 'title': 'newer', 'at': 40},
        {...a.toJson(), 'title': 'duplicate', 'at': 30},
        {...a.toJson(), 'id': 4},
        {...a.toJson(), 'id': 3},
      ], const []).songs;
      expect(rows.map((s) => s.id), [2, 1, 4, 3]);
      expect(rows.first.title, 'newer');
      expect(rows[1].title, a.title);
      expect(prefs.plays.merge([], const []).songs.map((s) => s.id), [1, 2]);
    },
  );
  test('A restored queue can scrub before the decoder starts', () async {
    final player = Player()..restoreQueue([a, b], 1, 2500, 3);
    addTearDown(player.dispose);
    expect(player.canScrub, isTrue);
    await player.seek(1370);
    expect(player.clock.value.position, 1370);
    expect(player.playing, isFalse);
    expect(player.canSeek, isFalse);
    await player.seek(-100);
    expect(player.clock.value.position, 0);
    await player.seek(5000);
    expect(player.clock.value.position, 4000);
  });
  test('Appending a late playlist page cannot undo a queue edit', () {
    final player = Player();
    addTearDown(player.dispose);
    final rows = [a, b, a];
    player.restoreQueue(rows, 0, 1700, 0);
    final before = player.queue;
    player.reorder(1, 0);
    player.appendPage(before, [b]);
    expect(player.queue, [a, a, b]);
    expect(player.index, 0);
    player.appendPage(player.queue, [b]);
    expect(player.queue, [a, a, b, b]);
    expect(player.index, 0);
    expect(player.clock.value.position, 1700);
  });

  test(
    'Room polling yields to local input and stops on account change',
    () async {
      final account = Session()..profile = {'id': 42};
      const current = Track(id: 3, title: 'current', artist: 'artist');
      final player = Player()..restoreQueue([current, a, b, file], 0, 90, 0);
      final pair = TestPair(player, account);
      addTearDown(account.dispose);
      addTearDown(player.dispose);
      addTearDown(pair.dispose);
      await pair.connect(null);
      expect(pair.link, isNotNull);
      player.reorder(0, 1);
      pair.response.complete({
        'tracks': [],
        'order': [3, 1, 2],
        'play': null,
      });
      await Future<void>.delayed(Duration.zero);
      expect(player.queue, [current, b, a, file]);
      expect(pair.writes.single['ids'], [3, 2, 1]);
      account.adopt(null);
      expect(pair.link, isNull);
      player.reorder(0, 1);
      expect(pair.writes.length, 1);
    },
  );
  test(
    'Lyrics follow seeks before the first line and at repeated timestamps',
    () {
      final lines = [
        {'ms': 50},
        {'ms': 100},
        {'ms': 100},
        {'ms': 300},
      ];
      expect(lyricIndex(lines, 0), -1);
      expect(lyricIndex(lines, 100), 2);
      expect(lyricIndex(lines, 900), 3);
      expect(lyricIndex(lines, 75), 0);
    },
  );
}
