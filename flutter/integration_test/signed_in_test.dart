import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/discovery/catalog_tiles.dart';
import 'package:iey_flutter/ui/library/track_list.dart';
import 'package:iey_flutter/ui/player/stage.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';
import 'package:integration_test/integration_test.dart';

// Opt-in. Only reads the logged-in user's collections. Never print account data.
void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  // Keep semantics enabled for the suite, including gaps between test frames.
  final semantics = WidgetsBinding.instance.ensureSemantics();
  tearDownAll(semantics.dispose);
  setUpAll(() async {
    await Future<void>.delayed(const Duration(seconds: 1));
  });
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

    await tester.pumpWidget(IeyApp(catalog: Catalog(), restore: true));
    await visible(find.text('今日推荐'));
    await visible(find.byTooltip('播放私人 FM'));
    await visible(find.byTooltip('播放最近播放'));
    await tester.tap(find.byTooltip('调频  默认'));
    await visible(find.text('探索'));
    await tester.tap(find.text('探索'));
    await visible(find.byTooltip('调频  探索'));
    await tester.tap(find.text('发现'));
    await visible(find.text('官方排行榜'));
    await visible(find.text('歌单广场'));
    await tester.tap(find.text('歌单广场'));
    await visible(find.byType(CatalogRows));
    expect(
      tester.widget<CatalogRows>(find.byType(CatalogRows).first).items,
      isNotEmpty,
    );
    await tester.tap(find.text('我的'));
    await visible(find.text('创建的歌单'));
    await visible(find.byTooltip('播放喜欢的音乐'));
    await tester.tap(find.byTooltip('上一周'));
    await tester.pump();
    await tester.tap(find.byTooltip('下一周'));
    await tester.pump();
    await tester.tap(find.text('本地音乐'));
    await visible(find.text('导入本地音乐'));
    await tester.tap(find.text('云盘'));
    await visible(find.byTooltip('打开云盘'));
    await tester.pump(const Duration(milliseconds: 900));
    expect(find.text('云盘加载失败'), findsNothing);
    await tester.tap(find.text('我喜欢的音乐'));
    await visible(find.text('播放全部'));
    final list = tester.widget<TrackList>(find.byType(TrackList));
    expect(list.rows.isNotEmpty, isTrue);
    await tester.drag(find.byType(TrackList), const Offset(0, -380));
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.byTooltip('返回'));
    await visible(find.text('最近播放'));
    await tester.tap(find.text('最近播放'));
    await visible(find.text('播放全部'));
    await tester.tap(find.byTooltip('播放队列'));
    await visible(find.text('队列还是空的'));
    await tester.tap(find.byTooltip('返回'));
    await visible(find.text('播放全部'));
    final shell = tester.widget<Workspace>(find.byType(Workspace).first);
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
      expect(cover is String, isTrue);
      shell.go('playlist', owned['title'], {'id': owned['id'], 'item': owned});
      await tester.pump();
      await visible(find.text('播放全部'));
      await tester.tap(find.byTooltip('歌单内查找和排序'));
      await visible(find.byTooltip('退出歌单查找'));
      await tester.tap(find.byTooltip('退出歌单查找'));
      await tester.pump();
      await tester.tap(find.text('管理'));
      await visible(find.text('全选'));
      await tester.tap(find.text('全选'));
      await visible(find.text('取消全选'));
      await tester.tap(find.byTooltip('关闭'));
      await tester.pump(const Duration(milliseconds: 450));
      await tester.tap(find.byTooltip('返回'));
      await visible(find.byType(TrackList));
    }
    // Prepare silently, then mute only the Rust device. Do not change the
    // user's volume preference or the Mac's output level.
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
      await tester.tap(find.text('校准歌词'));
      await visible(find.text('提前 0.2 秒'));
      await tester.tap(find.text('提前 0.2 秒'));
      await tester.pump(const Duration(milliseconds: 350));
      expect(find.text('提前 0.2 秒'), findsNWidgets(2));
      await tester.tap(find.text('重置'));
      await tester.tap(find.text('完成'));
      await tester.pump(const Duration(milliseconds: 400));
      await tester.tap(find.byTooltip('收起舞台'));
      await visible(find.byTooltip('打开播放器'));
      await tester.tap(find.byTooltip('查看队列'));
      await visible(find.byTooltip('关闭侧栏'));
      await tester.tap(find.byTooltip('歌词'));
      await visible(find.byType(Lyrics));
      await tester.tap(find.byTooltip('评论'));
      await visible(find.text('写评论'));
      await tester.pump(const Duration(seconds: 1));
      expect(find.text('重试'), findsNothing);
      await tester.tap(find.byTooltip('关闭侧栏'));
      await tester.pump(const Duration(milliseconds: 350));
      await tester.tap(find.byTooltip('设置'));
      await visible(find.text('外观'));
      await tester.tap(find.text('深色'));
      await tester.pump(const Duration(milliseconds: 400));
      expect(tester.widget<Prefs>(find.byType(Prefs)).notifier!.get('mode'), 2);
      await tester.tap(find.byTooltip('返回'));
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
      final w = tester.widget<Workspace>(find.byType(Workspace).first);
      w.go('search', '搜索', {'query': '晴天', 'kind': 'lyrics'});
      await tester.pump();
      await visible(find.text('播放全部'));
      await tester.tap(find.text('综合'));
      await visible(find.byType(CatalogGrid));
      await tester.tap(find.text('专辑').first);
      await tester.pump();
      await visible(find.byType(CatalogGrid));
      await tester.tap(find.byTooltip('返回'));
      await visible(find.byType(TrackList));
    } finally {
      if (player.playing) await player.toggle();
      player.clear();
    }
    await tester.pump(const Duration(milliseconds: 500));
    expect(tester.takeException(), isNull);
  }, skip: !const bool.fromEnvironment('IEY_TEST_ACCOUNT'));
}
