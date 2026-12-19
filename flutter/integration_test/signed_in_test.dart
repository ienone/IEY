import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/stage.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/ui/library.dart';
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
    await tester.tap(find.text('我的'));
    await visible(find.text('创建的歌单'));
    await visible(find.byTooltip('播放喜欢的音乐'));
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
    await tester.tap(find.text('播放队列'));
    await visible(find.text('队列还是空的'));
    await tester.tap(find.byTooltip('返回'));
    await visible(find.text('播放全部'));
    // Prepare silently, then mute only the Rust device. Do not change the
    // user's volume preference or the Mac's output level.
    final player = list.player;
    for (var i = 0; i < list.rows.length && i < 5; i++) {
      await player.select(list.rows, i, play: false);
      if (player.canSeek) break;
    }
    expect(player.canSeek, isTrue, reason: player.error);
    await send({'op': 'volume', 'level': 0.0});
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
