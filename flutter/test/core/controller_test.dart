import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/browse.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/catalog_search.dart';
import 'package:iey_flutter/core/discussion.dart';
import 'package:iey_flutter/core/inbox.dart';
import 'package:iey_flutter/core/lyrics.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/core/track_view.dart';

void main() {
  const peer = (id: 7, name: 'user', avatar: null);
  const first = Track(id: 1, title: 'Z', artist: 'Artist', duration: 3);
  const second = Track(id: 2, title: 'A', artist: 'Artist', duration: 8);

  test('Catalog offsets count duplicates and a repeated page ends the feed', () async {
    final offsets = <int>[];
    final page = CatalogPage<int>((id) => id, (offset) async {
      offsets.add(offset);
      final rows = offset == 0 ? [1, 1, 2] : [2, 3];
      return (items: rows, more: true, total: null);
    });
    addTearDown(page.dispose);
    for (var i = 0; i < 4; i++) {
      await page.loadMore();
    }
    expect(page.items, [1, 2, 3]);
    expect(offsets, [0, 3, 5]);
    expect(page.complete, isTrue);
  });

  test('Reopening a failed playlist preview or lyric retries and shares the result', () async {
    final calls = <String, int>{};
    Future<Object?> request(String section, Json fields) async {
      if ((calls[section] = (calls[section] ?? 0) + 1) == 1) {
        throw const MusicError('offline');
      }
      return section == 'playlist'
          ? {
              'tracks': [first.toJson()],
              'total': 1,
            }
          : <Json>[
              {'text': 'line'},
            ];
    }

    final results = CatalogSearch(Catalog(request: request), 'Z');
    addTearDown(results.dispose);
    final source = LyricSource(request);
    await expectLater(results.samples(4), throwsA(isA<MusicError>()));
    await expectLater(source.load(first), throwsA(isA<MusicError>()));
    final preview = results.samples(4);
    final lyrics = source.load(first);
    expect(results.samples(4), same(preview));
    expect(source.load(first), same(lyrics));
    expect((await preview).rows.single.id, first.id);
    expect((await lyrics).single['text'], 'line');
    await results.samples(4);
    await source.load(first);
    expect(calls, {'playlist': 2, 'lyrics': 2});
  });

  test('Track filtering preserves source slots for repeated songs', () {
    final view = TrackView();
    addTearDown(view.dispose);
    final songs = [first, second, first];
    view.show(songs);
    view.set(text: ' ARTIST ', sort: TrackOrder.title);
    expect(view.rows, [second, first, first]);
    expect(view.slots, [1, 0, 2]);
    final restored = TrackView()..show(songs);
    addTearDown(restored.dispose);
    restored.restore(view.identity);
    expect(restored.slots, view.slots);
    view.close();
    expect(view.rows, same(songs));
    expect(view.filtered, isFalse);
  });

  test('A late album page cannot replace a refreshed page', () async {
    final pages = <Completer<Json>>[];
    final session = Session(
      request: (section, fields) {
        expect(section, 'album');
        final page = Completer<Json>();
        pages.add(page);
        return page.future;
      },
    );
    addTearDown(session.dispose);
    final visit = RecordVisit(session, 1, true);
    addTearDown(visit.dispose);
    final firstLoad = visit.load();
    visit.refresh();
    final secondLoad = visit.load();
    expect(pages, hasLength(2));
    pages.last.complete({
      'tracks': [second.toJson()],
    });
    await secondLoad;
    pages.first.complete({
      'tracks': [first.toJson()],
    });
    await firstLoad;
    expect(visit.view.rows.single.id, 2);
    expect(visit.complete, isTrue);
  });

  test('A playlist page retry requests the same unconsumed IDs', () async {
    final requested = <List<int>>[];
    final session = Session(
      request: (section, fields) async {
        if (section == 'playlist') {
          return {
            'ids': [1, 2, 1],
            'total': 3,
            'tracks': [first.toJson()],
          };
        }
        expect(section, 'playlist_songs');
        requested.add(fields['ids'] as List<int>);
        if (requested.length == 1) throw const MusicError('offline');
        return [second.toJson(), first.toJson()];
      },
    );
    addTearDown(session.dispose);
    final visit = RecordVisit(session, 1, false);
    addTearDown(visit.dispose);
    await visit.load();
    expect(visit.error, isNotNull);
    expect(visit.remaining, [2, 1]);
    await visit.load();
    expect(visit.error, isNull);
    expect(visit.view.rows.map((s) => s.id), [1, 2, 1]);
    expect(requested, [
      [2, 1],
      [2, 1],
    ]);
  });

  test(
    'Reply drafts survive a failed post and stay with their comment',
    () async {
      final calls = <Json>[];
      final session = Session(
        request: (section, fields) async {
          if (section == 'comment') calls.add(fields);
          throw const MusicError('offline');
        },
      )..profile = {'id': 3};
      addTearDown(session.dispose);
      final discussion = Discussion(44, session);
      final target = SongComment({
        'id': 17,
        'name': 'author',
        'text': 'a',
        'likes': 1,
        'replies': 0,
        'liked': false,
        'time': 0,
      });
      discussion.compose(null);
      discussion.editor!.text = 'draft';
      discussion.compose(target);
      discussion.editor!.text = 'reply';
      expect(await discussion.submit('post', target), isFalse);
      expect(discussion.editor!.failed, isTrue);
      expect(calls.single['comment'], target.id);
      expect(calls.single['owner'], 3);
      discussion.back();
      discussion.compose(null);
      expect(discussion.editor!.text, 'draft');
      discussion.compose(target);
      expect(discussion.editor!.text, 'reply');
      discussion.dispose();
      expect(await discussion.submit('post', target), isFalse);
      expect(calls, hasLength(1));
    },
  );

  test('A pending private message cannot consume the next draft', () async {
    final sent = Completer<Object?>();
    var calls = 0;
    final session = Session(
      request: (section, fields) {
        expect(section, 'message');
        expect(fields['peer'], peer.id);
        expect(fields['content'], 'one');
        calls++;
        return sent.future;
      },
    )..profile = {'id': 1};
    addTearDown(session.dispose);
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    final inbox = Mailbox(session, prefs, false);
    final page = inbox.page(peer.id)..draft = 'one';
    final pending = inbox.sendMessage(peer);
    page.draft = 'two';
    await inbox.sendMessage(peer);
    sent.complete(null);
    await pending;
    expect(page.draft, 'two');
    expect(calls, 1);
    inbox.dispose();
    await inbox.sendMessage(peer);
    expect(calls, 1);
  });

  testWidgets('A late failed badge refresh cannot restart a disposed mailbox', (
    tester,
  ) async {
    final contacts = Completer<Json>();
    final calls = <String>[];
    final session = Session(
      request: (section, fields) async {
        calls.add(section);
        if (section == 'counts') return <String, dynamic>{};
        return contacts.future;
      },
    )..profile = {'id': 1};
    addTearDown(session.dispose);
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    final inbox = Mailbox(session, prefs, true);
    await tester.pump();
    expect(calls, ['counts', 'inbox']);
    inbox.dispose();
    contacts.completeError(const MusicError('offline'));
    await tester.pump(const Duration(seconds: 91));
    expect(calls, ['counts', 'inbox']);
  });
}
