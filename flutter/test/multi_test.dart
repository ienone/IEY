import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/multi.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/pair.dart';
import 'package:iey_flutter/core/player.dart';

class FixtureRoom extends MultiSession {
  FixtureRoom(super.pair);
  final requests = <String>[];
  final vote = Completer<void>();
  final latest = Completer<Json>();
  MusicError? beatError;
  Completer<Json>? pendingBeat;
  bool delayed = false;
  int count = 1;
  @override
  Future<Object?> call(String method, [Json data = const {}]) async {
    requests.add(method);
    switch (method) {
      case 'match':
        return {'wait': 8000};
      case 'join':
      case 'create':
        return {
          'room': 'r',
          'chat': 'c',
          'members': [],
          'play': {'specified': true},
        };
      case 'members':
      case 'queue':
        return <Json>[];
      case 'vote':
        await vote.future;
        return null;
      case 'beat':
        if (pendingBeat case final pending?) return pending.future;
        if (beatError case final error?) throw error;
        return {'specified': true};
      case 'status':
        return {'room': 'r', 'status': 'MATCHED'};
      case 'history':
        if (delayed) return latest.future;
        return {
          'items': [
            for (var i = data['cursor'] == null ? 1 : 0; i <= count; i++)
              {
                'key': '$i',
                'time': i,
                'text': 'line',
                'sender': {'id': 8},
              },
          ],
          'next': data['cursor'] == null ? 'page2' : null,
        };
      case 'send':
      case 'exit':
        return null;
      default:
        throw StateError(method);
    }
  }
}

void main() {
  late FixtureRoom m;
  late Session account;
  late Player player;
  setUp(() {
    account = Session()..profile = {'id': 7};
    player = Player()
      ..restoreQueue([const Track(id: 1, title: 'test', artist: 'a')], 0, 0, 0);
    m = FixtureRoom(PairSession(player, account));
  });
  tearDown(() {
    m.dispose();
    m.pair.dispose();
    player.dispose();
    account.dispose();
  });
  test('A pending playback toggle can finish after disposal', () async {
    final room = FixtureRoom(m.pair);
    await room.enter('create');
    await Future<void>.delayed(Duration.zero);
    final pending = room.pendingBeat = Completer<Json>();
    final toggle = player.roomToggle!();
    expect(room.requests.last, 'beat');
    room.dispose();
    pending.complete({'specified': true});
    await toggle;
    expect(room.active, isFalse);
    expect(player.roomToggle, isNull);
  });

  test('Only a room rejection with code 488 ends the room', () async {
    await m.enter('create');
    await Future<void>.delayed(Duration.zero);
    m.beatError = const MusicError('488', kind: 'network');
    await m.beat();
    expect(m.active, isTrue);
    m.beatError = const MusicError('已关闭', kind: 'room', code: 488);
    await m.beat();
    expect(m.active, isFalse);
  });
  test(
    'Match, deduplicate polls and votes, stop intercepting after exit',
    () async {
      await m.enter('match');
      expect(m.matching, isTrue);
      await m.beat();
      await Future<void>.delayed(Duration.zero);
      expect(m.error, isNull);
      expect(m.active, isTrue);
      expect(m.requests.where((v) => v == 'join').length, 1);
      expect(m.messages.length, 1);
      m.count = 2;
      await m.history();
      await m.history();
      expect(m.unread, 1);
      await m.history(older: true);
      expect(m.messages.map((m) => m['time']), [0, 1, 2]);
      expect(m.cursor, isNull);
      final first = player.roomSelect!(player.track!);
      await player.roomSelect!(player.track!);
      expect(m.requests.where((v) => v == 'vote').length, 1);
      m.vote.complete();
      await first;
      m.draft = 'test';
      await m.post('test');
      expect(m.draft, isEmpty);
      await m.leave();
      expect(player.roomSelect, isNull);
      expect(m.connected, isFalse);
      expect(m.messages, isEmpty);
    },
  );
  test(
    'A late chat response after account change cannot restore the room',
    () async {
      await m.enter('create');
      m.delayed = true;
      final latePage = m.history();
      account.adopt(null);
      m.latest.complete({
        'items': [
          {'time': 100, 'text': 'late'},
        ],
      });
      await latePage;
      expect(m.connected, isFalse);
      expect(m.messages, isEmpty);
      expect(player.roomToggle, isNull);
      expect(player.roomEnded, isNull);
    },
  );
}
