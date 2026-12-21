import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/cached_request.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/personal.dart';

const _song = Track(id: 82, title: 'first', artist: 'artist');
const _emptyLikes = {'ids': <int>[], 'tracks': <Json>[]};

void main() {
  test('A login result arriving after disposal cannot revive a session', () {
    final session = Session(request: (method, _) => fail(method))..dispose();
    session.adopt({'id': 7});
    expect(session.id, isNull);
  });

  test('A late error cannot evict a refreshed result', () async {
    final cache = CachedRequest<int>();
    final first = Completer<int>();
    final pending = cache.read(() => first.future);
    expect(cache.read(() => fail('duplicate fetch')), same(pending));
    final failure = expectLater(pending, throwsA(isA<MusicError>()));
    expect(await cache.read(() async => 42, refresh: true), 42);
    first.completeError(const MusicError('offline'));
    await failure;
    expect(cache.value, 42);
    var immediate = false;
    cache.read(() => fail('evicted result')).then((value) {
      expect(value, 42);
      immediate = true;
    });
    expect(immediate, isTrue);
  });

  test(
    'Recent plays and artist pictures retry after a network error',
    () async {
      final calls = <String, int>{};
      final session = Session(
        request: (section, fields) async {
          final count = calls.update(section, (n) => n + 1, ifAbsent: () => 1);
          if (count == 1) throw const MusicError('offline');
          return switch (section) {
            'recent' => <Json>[
              {'id': 42},
            ],
            'portrait' => null,
            _ => fail('Unexpected request $section'),
          };
        },
      )..profile = {'id': 1};
      addTearDown(session.dispose);
      await expectLater(session.recent(), throwsA(isA<MusicError>()));
      await expectLater(session.music.portrait(2), throwsA(isA<MusicError>()));
      for (var i = 0; i < 2; i++) {
        expect((await session.recent()).single['id'], 42);
        expect(await session.music.portrait(2), isNull);
      }
      expect(calls, {'recent': 2, 'portrait': 2});
    },
  );

  test(
    'Guest dismissal distinguishes local corruption from temporary failures',
    () async {
      for (final kind in ['storage', 'network', 'login', 'corrupt_session']) {
        final calls = <String>[];
        final session = Session(
          authenticate: (method, _) async {
            calls.add(method);
            if (method == 'restore') throw MusicError('same hint', kind: kind);
            return null;
          },
        );
        addTearDown(session.dispose);
        await session.restore();
        await session.restore();
        expect(calls, ['restore', 'restore']);
        await session.continueAsGuest();
        expect(session.error, isNull);
        expect(calls, [
          'restore',
          'restore',
          if (kind == 'corrupt_session') 'discard_corrupt',
        ]);
      }
    },
  );

  test('A late dismissal failure cannot replace a new login', () async {
    final pending = Completer<Object?>();
    final session = Session(
      authenticate: (method, _) async {
        if (method == 'restore') {
          throw const MusicError('bad', kind: 'corrupt_session');
        }
        return pending.future;
      },
      request: (section, _) async =>
          section == 'lists' ? <Json>[] : _emptyLikes,
    );
    addTearDown(session.dispose);
    await session.restore();
    final dismissed = session.continueAsGuest();
    session.adopt({'id': 9});
    pending.completeError(const MusicError('late'));
    await dismissed;
    expect(session.id, 9);
    expect(session.error, isNull);
  });

  test('An earlier restore cannot replace a manual login', () async {
    final login = Completer<Json>();
    final session = Session(
      authenticate: (method, fields) {
        expect(method, 'restore');
        return login.future;
      },
      request: (section, fields) async =>
          section == 'lists' ? <Json>[] : _emptyLikes,
    );
    addTearDown(session.dispose);
    final pending = session.restore();
    session.adopt({'id': 2});
    login.complete({'id': 1});
    await pending;
    expect(session.id, 2);
    expect(session.restoring, isFalse);
  });

  test(
    'A logout invalidates pending library sync and releases saved pages',
    () async {
      final likes = Completer<Json>();
      final lists = Completer<List<Json>>();
      final saved = Completer<Json>();
      final session = Session(
        request: (section, fields) => switch (section) {
          'likes' => likes.future,
          'lists' => lists.future,
          'albums' => saved.future,
          _ => fail('Unexpected request $section'),
        },
        authenticate: (method, fields) async {
          expect(method, 'logout');
          return null;
        },
      )..profile = {'id': 1};
      addTearDown(session.dispose);
      final page = session.music.saved(SavedMedia.albums);
      final loading = page.loadMore();
      final refreshing = session.refresh();
      await session.logout();
      saved.complete({
        'items': <Json>[
          {'id': 3},
        ],
        'more': true,
      });
      likes.complete({
        'ids': [1],
        'tracks': <Json>[],
      });
      lists.complete([
        {'id': 2},
      ]);
      await Future.wait([refreshing, loading]);
      expect(session.id, isNull);
      expect(session.liked, isEmpty);
      expect(session.lists, isEmpty);
      expect(session.likesReady, isFalse);
      expect(page.items, isEmpty);
      expect(session.music.saved(SavedMedia.albums), isNot(same(page)));
    },
  );

  test(
    'An old edit cannot unlock a pending edit of the next account',
    () async {
      final changes = <int, Completer<void>>{};
      final session =
          Session(
              request: (section, fields) {
                switch (section) {
                  case 'likes':
                    return Future.value(_emptyLikes);
                  case 'lists':
                    return Future.value(<Json>[]);
                  case 'heart':
                    final owner = fields['owner'] as int;
                    if (changes.containsKey(owner)) {
                      fail('Repeated edit for $owner');
                    }
                    final pending = changes[owner] = Completer<void>();
                    return pending.future.then((_) => null);
                  default:
                    fail('Unexpected request $section');
                }
              },
            )
            ..profile = {'id': 1}
            ..likesReady = true;
      addTearDown(session.dispose);
      final attempted = expectLater(
        session.toggle(_song),
        throwsA(isA<MusicError>()),
      );
      final ready = Completer<void>();
      session.addListener(() {
        if (session.likesReady && !ready.isCompleted) ready.complete();
      });
      session.adopt({'id': 2});
      await ready.future;
      final fresh = session.toggle(_song);
      changes[1]!.complete();
      await attempted;
      await session.toggle(_song);
      expect(session.liked, isEmpty);
      changes[2]!.complete();
      await fresh;
      expect(session.liked, {82});
    },
  );
}
