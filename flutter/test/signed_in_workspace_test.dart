import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/ui/design/palette.dart';
import 'package:iey_flutter/ui/design/theme.dart';
import 'package:iey_flutter/ui/discovery/catalog_tiles.dart';
import 'package:iey_flutter/ui/discovery/search_page.dart';
import 'package:iey_flutter/ui/library/manager.dart';
import 'package:iey_flutter/ui/library/track_list.dart';
import 'package:iey_flutter/ui/library/track_row.dart';
import 'package:iey_flutter/ui/shell/home_shell.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';
import 'package:material_ui/material_ui.dart';

import 'support/desktop_finders.dart';

const _account = {'id': 3, 'name': '测试听众'};
const _playlist = {
  'id': 51,
  'title': '通勤歌单',
  'owner': 3,
  'size': 2,
  'by': '测试听众',
};
final _songs = [
  for (final i in [1, 2])
    Track(id: i, title: '歌曲$i', artist: '歌手', duration: 60000).toJson(),
];

class _Library extends Catalog {
  _Library({SessionRequest? request}) : super(request: request ?? _fetch);
  @override
  Future<List<Chart>> charts() async => [
    (id: 51, title: '第一榜', cover: null),
    (id: 52, title: '第二榜', cover: null),
  ];
  @override
  Future<List<Track>> songs({String? query, int? chart}) async => [];

  static Future<Object?> _fetch(String section, Json fields) async =>
      switch (section) {
        'profile' => _account,
        'artists' || 'albums' => {'items': <Json>[], 'more': false},
        'counts' => {'private': 0},
        'lists' => [_playlist],
        'likes' => {
          'ids': [1, 2],
          'tracks': _songs,
        },
        'playlist' => {
          'summary': _playlist,
          'tracks': _songs,
          'total': 2,
          'ids': [1, 2],
        },
        'recent' || 'radio_more' => _songs,
        'cloud' => {'tracks': <Json>[]},
        'daily' => {'tracks': _songs, 'reasons': <String, dynamic>{}},
        'recommended' || 'categories' => <Json>[],
        'record' => {
          'tracks': _songs,
          'counts': [6, 4],
        },
        'search' => switch (fields['kind']) {
          'song' || 'lyrics' => _songs,
          'album' => [
            {'id': 4, 'title': '某张专辑', 'by': '歌手'},
          ],
          _ => <Json>[],
        },
        'terms' => ['晴天', ' 晴朗 ', '晴朗', ''],
        'qualities' => <String>[],
        'comment_count' => 3,
        'comments' => {'items': <Json>[], 'more': false, 'total': 0},
        'hearts' => 7,
        'lyrics' => <Json>[
          {'text': '本地歌词', 'ms': 0, 'words': <List>[]},
          {'text': '第二句', 'ms': 3000, 'words': <List>[]},
        ],
        'portrait' => null,
        _ => throw StateError('Unexpected request: $section'),
      };
}

Future<Workspace> _start(
  WidgetTester tester, {
  int page = 2,
  SessionRequest? authenticate,
  SessionRequest? request,
}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(1280, 900);
  addTearDown(tester.view.reset);
  final prefs = Preferences(false)..set('startup', page);
  prefs.set('user.3.days', {'2023-08-01': 73});
  addTearDown(prefs.dispose);
  await tester.pumpWidget(
    Prefs(
      settings: prefs,
      child: MaterialApp(
        theme: ieyTheme(
          Brightness.light,
          seed: prefs.themeSeed,
          variant: prefs.paletteStyle,
        ),
        home: Home(
          catalog: _Library(request: request),
          prefs: prefs,
          restore: true,
          resume: false,
          authenticate:
              authenticate ??
              (action, _) async {
                expect(action, 'restore');
                return _account;
              },
        ),
      ),
    ),
  );
  await _settle(tester);
  final w = tester.widget<Workspace>(find.byType(Workspace).first);
  if (authenticate == null) expect(w.session.id, 3);
  return w;
}

Future<void> _settle(WidgetTester tester) async {
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 550));
  await tester.pump(const Duration(milliseconds: 350));
}

Future<void> _tap(WidgetTester tester, Finder finder) async {
  expect(finder, findsWidgets);
  if (finder.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(finder.first);
    await _settle(tester);
  }
  await tester.tap(finder.hitTestable().first);
  await _settle(tester);
}

Future<void> _close(WidgetTester tester) async {
  await tester.pumpWidget(const SizedBox.shrink());
  await tester.pumpAndSettle();
  expect(tester.takeException(), isNull);
}

void main() {
  testWidgets(
    'A duet opens the only other artist directly from an artist page',
    (tester) async {
      const duet = Track(
        id: 4,
        title: '合唱曲',
        artist: '甲 / 乙',
        artistRefs: [
          {'id': 21, 'name': '甲'},
          {'id': 22, 'name': '乙'},
        ],
      );
      final visits = <int>[];
      final w = await _start(
        tester,
        request: (section, fields) async {
          if (section == 'artist') {
            final id = fields['id'] as int;
            visits.add(id);
            return {
              'title': id == 21 ? '甲' : '乙',
              'tracks': [duet.toJson()],
            };
          }
          if (section == 'artist_songs' || section == 'artist_albums') {
            return <Json>[];
          }
          return _Library._fetch(section, fields);
        },
      );
      w.go('artist', '甲', {'id': 21});
      await _settle(tester);
      await _tap(tester, find.bySemanticsLabel('合唱曲的更多操作'));
      await _tap(tester, find.text('查看歌手'));
      expect(visits, [21, 22]);
      expect(
        tester.widget<Workspace>(find.byType(Workspace).first).page.args['id'],
        22,
      );
      await _close(tester);
    },
  );

  testWidgets(
    'An interrupted transition only exposes the active page to screen readers',
    (tester) async {
      await _start(tester, page: 1);
      Iterable<String> labels() => tester.semantics
          .simulatedAccessibilityTraversal()
          .map((node) => node.label);
      expect(labels(), contains('官方排行榜'));
      await tester.tap(find.text('设置').hitTestable().first);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 35));
      expect(find.text('官方排行榜'), findsOneWidget);
      expect(labels(), isNot(contains('官方排行榜')));
      await tester.tap(find.text('发现').hitTestable().first);
      await _settle(tester);
      expect(labels().where((label) => label == '官方排行榜'), hasLength(1));
      expect(labels(), isNot(contains('外观与动效')));
      await _close(tester);
    },
  );
  testWidgets(
    'Chart selection survives resizing and leaving settings via another tab',
    (tester) async {
      final requested = <int>[];
      final w = await _start(
        tester,
        page: 1,
        request: (section, fields) async {
          if (section == 'categories') return <Json>[];
          if (section == 'playlist') {
            final id = fields['id'] as int;
            requested.add(id);
            return {
              'tracks': [
                for (final t in _songs) {...t, 'title': '榜单$id-歌曲${t["id"]}'},
              ],
              'total': 2,
            };
          }
          return _Library._fetch(section, fields);
        },
      );
      expect(find.text('榜单51-歌曲1'), findsWidgets);
      await _tap(tester, find.text('第二榜'));
      tester.view.physicalSize = const Size(780, 720);
      await _settle(tester);
      expect(find.text('榜单52-歌曲2'), findsWidgets);
      await _tap(tester, find.text('设置'));
      await _tap(tester, find.text('我的'));
      await _tap(tester, find.text('发现'));
      expect(find.text('榜单52-歌曲2'), findsWidgets);
      expect(requested, [51, 52]);
      expect(
        tester.widget<Workspace>(find.byType(Workspace).first).entry,
        same(w.entry),
      );
      await _close(tester);
    },
  );

  testWidgets(
    'Locating the source restores its filter without another Back step',
    (tester) async {
      final w = await _start(tester);
      Workspace current() =>
          tester.widget<Workspace>(find.byType(Workspace).first);
      w.go('playlist', '通勤歌单', {'id': 51, 'item': _playlist});
      await _settle(tester);
      final visit = current().entry;
      for (final query in ['歌曲1', '歌曲2', '']) {
        final origin = PlaySource('playlist', '通勤歌单', {
          'id': 51,
        }, query.isEmpty ? '' : 'original/$query');
        final track = Track.online(query == '歌曲1' ? _songs.first : _songs.last);
        w.visit(Destination.source(origin, track, query.isEmpty ? 1 : 0));
        await _settle(tester);
        expect(current().entry, same(visit));
        if (query.isNotEmpty) {
          expect(
            tester
                .widgetList<TextField>(find.byType(TextField))
                .map((field) => field.controller?.text),
            contains(query),
          );
        }
      }
      w.back();
      await _settle(tester);
      expect(current().page.kind, 'mine');
      await _close(tester);
    },
  );

  testWidgets(
    'The history tab yields to a room queue and returns after leaving',
    (tester) async {
      final w = await _start(tester);
      w.go('queue', '播放队列');
      await _settle(tester);
      await _tap(tester, find.text('历史'));
      final room = w.room!;
      await room.action((_) async {
        room.room = 'test-room';
      });
      await _settle(tester);
      expect(find.text('房间待播'), findsOneWidget);
      expect(find.text('历史'), findsNothing);
      room.reset();
      await _settle(tester);
      expect(find.text('房间待播'), findsNothing);
      expect(find.text('歌曲1'), findsOneWidget);
      await _close(tester);
    },
  );

  testWidgets('History retries a failed request only on demand', (
    tester,
  ) async {
    var attempts = 0;
    final w = await _start(
      tester,
      request: (section, fields) async {
        if (section == 'recent' && ++attempts == 1) {
          throw const MusicError('离线');
        }
        return _Library._fetch(section, fields);
      },
    );
    w.go('queue', '播放队列');
    await _settle(tester);
    await _tap(tester, find.text('历史'));
    expect(find.text('无法加载播放记录'), findsOneWidget);
    await w.player.setVolume(.4);
    await _settle(tester);
    expect(attempts, 1);
    await _tap(tester, find.text('重试'));
    expect(attempts, 2);
    expect(find.text('歌曲1'), findsOneWidget);
    await _close(tester);
  });

  testWidgets(
    'Settings retains QR login when resizing replaces the login button',
    (tester) async {
      final confirmation = Completer<Json>();
      final w = await _start(
        tester,
        authenticate: (method, _) async => switch (method) {
          'restore' => null,
          'qr' => 'https://example.com/login',
          'poll' => await confirmation.future,
          _ => fail(method),
        },
      );
      expect(w.session.id, isNull);
      w.go('settings', '设置');
      await _settle(tester);
      final login = find.text('登录网易云音乐');
      final button = tester.element(login);
      await _tap(tester, login);
      tester.view.physicalSize = const Size(700, 720);
      await _settle(tester);
      expect(button.mounted, isFalse);
      await tester.pump(const Duration(seconds: 2));
      confirmation.complete({'phase': 'authorized', 'profile': _account});
      await _settle(tester);
      expect(w.session.id, 3);
      await _close(tester);
    },
  );

  testWidgets(
    'My music opens local files, cloud, likes and playlist management without changing the account',
    (tester) async {
      final w = await _start(tester);
      expect(w.page.kind, 'mine');
      await _tap(tester, tooltip('上一周'));
      await _tap(tester, tooltip('下一周'));
      await _tap(tester, find.text('本地音乐'));
      expect(find.text('添加音乐'), findsOneWidget);
      await _tap(tester, find.text('云盘'));
      expect(find.text('云盘里还没有歌曲'), findsOneWidget);
      await _tap(tester, find.text('我喜欢的音乐'));
      expect(tester.widget<TrackList>(find.byType(TrackList)).rows.length, 2);
      await _tap(tester, tooltip('返回'));
      await openAccountMenu(tester);
      await _tap(tester, find.text('最近播放'));
      expect(tester.widget<TrackList>(find.byType(TrackList)).rows.length, 2);
      await _tap(tester, tooltip('播放队列'));
      expect(find.text('队列还是空的'), findsOneWidget);
      await _tap(tester, tooltip('返回'));
      w.go('playlist', '通勤歌单', {'id': 51, 'item': _playlist});
      await _settle(tester);
      await _tap(tester, tooltip('歌单内查找和排序'));
      await _tap(tester, tooltip('退出歌单查找'));
      await _tap(tester, find.text('管理'));
      await _tap(
        tester,
        find.descendant(
          of: find.byType(PlaylistManager),
          matching: find.text('曲目'),
        ),
      );
      await _tap(tester, find.text('全选'));
      expect(find.text('取消全选'), findsOneWidget);
      await _tap(
        tester,
        find.descendant(
          of: find.byType(PlaylistManager),
          matching: find.text('取消'),
        ),
      );
      expect(w.session.lists, [_playlist]);
      await _close(tester);
    },
  );

  testWidgets(
    'Radio and lyrics, combined and album results use the active catalog',
    (tester) async {
      final w = await _start(tester, page: 0);
      expect(find.text('今日推荐'), findsWidgets);
      expect(tooltip('播放最近播放'), findsWidgets);
      expect(tooltip('播放私人 FM'), findsWidgets);
      await _tap(tester, tooltip('调频'));
      await _tap(tester, find.text('探索'));
      expect(w.player.radio.mode, 'EXPLORE');
      w.go('search', '搜索', {'query': '晴天', 'kind': 'lyrics'});
      await _settle(tester);
      final search = find.byType(SearchPage);
      Finder results(Type type) =>
          find.descendant(of: search, matching: find.byType(type));
      expect(results(TrackRow), findsWidgets);
      await _tap(
        tester,
        find.descendant(of: search, matching: find.text('综合')),
      );
      expect(results(TrackRow), findsWidgets);
      await _tap(
        tester,
        find.descendant(of: search, matching: find.text('专辑')),
      );
      expect(results(CatalogTile), findsWidgets);
      final visit = tester.widget<SearchPage>(search).visit;
      const origin = PlaySource('search', '搜索 晴天', {
        'query': '晴天',
        'kind': 'song',
      });
      w.visit(Destination.source(origin, Track.online(_songs.first), 0));
      await _settle(tester);
      expect(tester.widget<SearchPage>(search).visit, same(visit));
      expect(visit.facet, 'song');
      expect(results(TrackRow), findsWidgets);
      expect(await _Library().suggestions('晴天'), ['晴朗']);
      await _close(tester);
    },
  );

  testWidgets(
    'Player controls adjust and reset lyrics, open the queue, and return to settings',
    (tester) async {
      final w = await _start(tester);
      final song = Track.online(_songs.first);
      w.player.restoreQueue([song], 0, 500, 0);
      await _settle(tester);
      await _tap(tester, tooltip('打开播放器'));
      await _tap(tester, tooltip('更多播放操作'));
      await _tap(tester, find.text('校准歌词'));
      await _tap(tester, find.text('提前'));
      expect(find.text('提前 200 ms'), findsOneWidget);
      await _tap(tester, find.text('重置'));
      expect(find.text('原始时间'), findsOneWidget);
      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await _settle(tester);
      await _tap(tester, tooltip('收起舞台'));
      await _tap(tester, tooltip('待播队列'));
      expect(tooltip('关闭队列'), findsWidgets);
      await _tap(tester, tooltip('歌词'));
      await _tap(tester, tooltip('评论'));
      expect(tooltip('写评论'), findsOneWidget);
      await _tap(tester, tooltip('关闭侧栏'));
      await _tap(tester, find.text('设置'));
      expect(find.text('外观与动效'), findsWidgets);
      await _tap(tester, find.text('深色'));
      expect(
        tester.widget<Prefs>(find.byType(Prefs)).notifier!.themeMode,
        ThemeMode.dark,
      );
      await _close(tester);
    },
  );
}
