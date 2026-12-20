import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/discovery/catalog_tiles.dart';
import 'package:iey_flutter/ui/discovery/search_page.dart';
import 'package:iey_flutter/ui/library/manager.dart';
import 'package:iey_flutter/ui/library/my_library.dart';
import 'package:iey_flutter/ui/library/track_list.dart';
import 'package:iey_flutter/ui/library/track_row.dart';
import 'package:iey_flutter/ui/library/track_tools.dart';
import 'package:iey_flutter/ui/messages/comments.dart';
import 'package:iey_flutter/ui/player/stage.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';

import 'desktop_binding.dart';

// Opt-in. Only reads the logged-in user's collections. Never print account data.
void main() {
  initializeDesktopTests();
  testWidgets('Restore private session, open collections, queue and return', (
    tester,
  ) async {
    Future<void> visible(Finder target) async {
      for (var i = 0; i < 150 && target.evaluate().isEmpty; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(target.evaluate().isNotEmpty, isTrue);
      await tester.pump(const Duration(milliseconds: 300));
    }

    Workspace workspace() =>
        tester.widget<Workspace>(find.byType(Workspace).first);

    Future<void> tap(Finder target) async {
      await visible(target);
      await tester.ensureVisible(target.first);
      await tester.pump(const Duration(milliseconds: 100));
      await tester.tap(target.first);
      await tester.pump(const Duration(milliseconds: 400));
    }

    Future<void> back() => tap(find.byTooltip('返回'));
    final playCollection = find.byType(CollectionPlayback);
    await tester.pumpWidget(IeyApp(catalog: Catalog(), restore: true));
    await visible(find.text('今日推荐'));
    await visible(find.byTooltip('播放私人 FM'));
    await visible(find.byTooltip('播放最近播放'));
    final radio = workspace().player.radio;
    expect(radio.mode, 'default');
    await tap(find.byTooltip('调频'));
    await tap(find.text('探索'));
    for (var i = 0; i < 150 && radio.loading; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(radio.mode, 'EXPLORE', reason: radio.error);
    await tap(find.text('发现'));
    await visible(find.text('官方排行榜'));
    await visible(find.text('歌单广场'));
    await tap(find.text('歌单广场'));
    await visible(find.byType(CatalogRows));
    expect(
      tester.widget<CatalogRows>(find.byType(CatalogRows).first).items,
      isNotEmpty,
    );
    await tap(find.text('我的'));
    await visible(find.byType(Collection));
    await visible(find.text('我喜欢的音乐'));
    await visible(find.byTooltip('上一周'));
    await tester.tap(find.byTooltip('上一周'));
    await tester.pump();
    await tester.tap(find.byTooltip('下一周'));
    await tester.pump();
    await tap(find.text('本地音乐'));
    await visible(find.text('添加音乐'));
    await tap(find.text('云盘'));
    await visible(find.byTooltip('打开云盘'));
    await workspace().session.music.cloud();
    await tester.pump();
    expect(find.text('云盘读取失败'), findsNothing);
    await tap(find.text('我喜欢的音乐'));
    await visible(playCollection);
    final list = tester.widget<TrackList>(find.byType(TrackList));
    expect(list.rows.isNotEmpty, isTrue);
    await tester.drag(find.byType(TrackList), const Offset(0, -380));
    await tester.pump(const Duration(milliseconds: 500));
    await back();
    await visible(find.text('最近播放'));
    await tap(find.text('最近播放'));
    await visible(playCollection);
    await tester.tap(find.byTooltip('播放队列'));
    await visible(find.text('队列还是空的'));
    await back();
    await visible(playCollection);
    final shell = workspace();
    final owned = shell.session.lists
        .where(
          (p) =>
              p['owner'] == shell.session.id &&
              p['favorites'] != true &&
              p['size'] > 0,
        )
        .firstOrNull;
    if (owned != null) {
      final cover = await library('track_cover', {'id': owned['id']});
      expect(cover, anyOf(isNull, isA<String>()));
      shell.go('playlist', owned['title'], {'id': owned['id'], 'item': owned});
      await tester.pump();
      await visible(playCollection);
      await tester.tap(find.byTooltip('歌单内查找和排序'));
      await visible(find.byTooltip('退出歌单查找'));
      await tester.tap(find.byTooltip('退出歌单查找'));
      await tester.pump();
      await tap(find.text('管理'));
      await visible(find.byType(PlaylistManager));
      await tap(find.text('曲目'));
      await visible(find.text('全选'));
      await tap(find.text('全选'));
      await visible(find.text('取消全选'));
      await tap(
        find.descendant(
          of: find.byType(PlaylistManager),
          matching: find.text('取消'),
        ),
      );
      await tester.pump(const Duration(milliseconds: 450));
      await back();
      await visible(find.byType(TrackList));
    }
    // Prepare silently, then mute only the Rust device. Do not change the
    // user's volume preference or the system output level.
    final player = list.player;
    for (var i = 0; i < list.rows.length && i < 5; i++) {
      await player.select(list.rows, i, play: false);
      if (player.canSeek) break;
    }
    expect(player.canSeek, isTrue, reason: player.error);
    setOutputVolume(0);
    await player.toggle();
    try {
      await tester.pump(const Duration(milliseconds: 950));
      expect(player.playing, isTrue);
      expect(player.clock.value.position, greaterThan(0));
      await player.seek(2500);
      expect(player.clock.value.position, greaterThanOrEqualTo(2400));
      final lines = await library('lyrics', {'id': player.track!.id}) as List;
      expect(lines.isNotEmpty, isTrue);
      await tester.tap(find.byTooltip('打开播放器'));
      await visible(find.byType(Stage));
      await tester.pump(const Duration(milliseconds: 900));
      await tester.tap(find.byTooltip('更多播放操作'));
      await visible(find.text('校准歌词'));
      await tap(find.text('校准歌词'));
      await visible(find.text('原始时间'));
      await tap(find.text('提前'));
      expect(find.text('提前 200 ms'), findsOneWidget);
      await tap(find.text('重置'));
      expect(find.text('原始时间'), findsOneWidget);
      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await tester.pump(const Duration(milliseconds: 400));
      await tester.tap(find.byTooltip('收起舞台'));
      await visible(find.byTooltip('打开播放器'));
      await tap(find.byTooltip('待播队列'));
      await visible(find.byTooltip('关闭队列'));
      await tester.tap(find.byTooltip('歌词'));
      await visible(find.byType(Lyrics));
      await tester.tap(find.byTooltip('评论'));
      await visible(find.byType(CommentsPanel));
      await visible(find.byTooltip('写评论'));
      await tester.pump(const Duration(seconds: 1));
      expect(find.text('重试'), findsNothing);
      await tester.tap(find.byTooltip('关闭侧栏'));
      await tester.pump(const Duration(milliseconds: 350));
      await tap(find.text('设置'));
      await visible(find.text('外观与动效'));
      final narrow = find.text('深色').evaluate().isEmpty;
      if (narrow) await tap(find.text('外观与动效'));
      await tap(find.text('深色'));
      await tester.pump(const Duration(milliseconds: 400));
      expect(tester.widget<Prefs>(find.byType(Prefs)).notifier!.get('mode'), 2);
      await back();
      if (narrow) await back();
      await visible(find.byType(TrackList));
      final song = player.track!;
      expect(player.format.quality, isNotNull);
      expect((await library('single', {'id': song.id}) as List).length, 1);
      expect(
        (await library('terms', {'query': '晴天'}) as List).isNotEmpty,
        isTrue,
      );
      if (song.albumId != null) {
        final album = await library('album', {'id': song.albumId}) as Json;
        expect((album['tracks'] as List).isNotEmpty, isTrue);
      }
      if (song.artistId != null) {
        final artist = await library('artist', {'id': song.artistId}) as Json;
        expect((artist['tracks'] as List).isNotEmpty, isTrue);
      }
      workspace().go('search', '搜索', {'query': '晴天', 'kind': 'lyrics'});
      final search = find.byType(SearchPage);
      Finder results(Type type) =>
          find.descendant(of: search, matching: find.byType(type));
      await visible(results(TrackRow));
      await tap(find.descendant(of: search, matching: find.text('综合')));
      await visible(results(TrackRow));
      await tap(find.descendant(of: search, matching: find.text('专辑')));
      await visible(results(CatalogTile));
      await back();
      await visible(find.byType(TrackList));
    } finally {
      if (player.playing) await player.toggle();
      player.clear();
    }
    await tester.pump(const Duration(milliseconds: 500));
    expect(tester.takeException(), isNull);
  }, skip: !const bool.fromEnvironment('IEY_TEST_ACCOUNT'));
}
