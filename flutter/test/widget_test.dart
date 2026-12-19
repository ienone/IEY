import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/ui/workspace.dart';
import 'package:iey_flutter/ui/search.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/seek_bar.dart';
import 'package:material_ui/material_ui.dart';

class TestCatalog extends Catalog {
  final result = Completer<List<Track>>();
  @override
  Future<List<Chart>> charts() async => [];
  @override
  Future<List<Map<String, dynamic>>> search(
    String query,
    String kind,
    int offset,
  ) async => kind == 'song'
      ? [for (final song in await result.future) song.toJson()]
      : [];

  @override
  Future<List<Track>> songs({String? query, int? chart}) async {
    if (query != null) return result.future;
    return [const Track(id: 1, title: '测试歌曲', artist: '测试歌手')];
  }
}

void main() {
  test('Shared links, user preferences and search history stay scoped', () {
    expect(
      musicLink('分享 https://music.163.com/#/song?id=234&userid=5')?.kind,
      'single',
    );
    expect(
      musicLink('https://y.music.163.com/m/playlist/44?userid=1')?.args['id'],
      44,
    );
    expect(musicLink('https://music.163.com/artist?userid=12'), isNull);
    expect(musicLink('https://music.163.com.example/songs?id=1'), isNull);
    final p = Preferences(false)..owner = 1;
    const track = Track(id: 7, title: 'test', artist: 'a');
    p
      ..remember('a')
      ..remember('b')
      ..remember('a')
      ..record(track)
      ..record(track)
      ..adjust(track, -100)
      ..pin(33);
    expect(p.terms, ['a', 'b']);
    expect(p.recent.single['count'], 2);
    p.owner = 2;
    expect(p.offset(track), 0);
    expect(p.pins, isEmpty);
    expect(p.terms, isEmpty);
    expect(p.recent, isEmpty);
    p.owner = 1;
    expect(p.pins, [33]);
    expect(p.offset(track), -100);
    p.dispose();
  });
  testWidgets('Keyboard history and controls at the minimum Mac window size', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(660, 480);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    await tester.pumpWidget(IeyApp(catalog: TestCatalog()));
    await tester.pumpAndSettle();
    Future<void> command(LogicalKeyboardKey key) async {
      await tester.sendKeyDownEvent(LogicalKeyboardKey.metaLeft);
      await tester.sendKeyEvent(key);
      await tester.sendKeyUpEvent(LogicalKeyboardKey.metaLeft);
      await tester.pumpAndSettle();
    }

    await command(LogicalKeyboardKey.comma);
    expect(find.text('外观与动效'), findsOneWidget);
    await command(LogicalKeyboardKey.bracketLeft);
    expect(find.text('测试歌曲'), findsOneWidget);
    await command(LogicalKeyboardKey.bracketRight);
    expect(find.text('外观与动效'), findsOneWidget);
    final w = tester.widget<Workspace>(find.byType(Workspace).first);
    w.go('local', '本地音乐');
    await tester.pumpAndSettle();
    expect(find.text('导入文件夹'), findsOneWidget);
    w.player.restoreQueue(
      List.generate(4, (i) => Track(id: i + 1, title: '歌曲$i', artist: '艺人')),
      1,
      0,
      0,
    );
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('查看队列'));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('列表内查找'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(EditableText).last, '歌曲1');
    await tester.pumpAndSettle();
    expect(find.text('歌曲2'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'Narrow and wide navigation remains usable while a search completes',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1120, 740);
      final catalog = TestCatalog();
      await tester.pumpWidget(IeyApp(catalog: catalog));
      await tester.pumpAndSettle();
      expect(find.text('测试歌曲'), findsOneWidget);
      await tester.enterText(find.byType(EditableText), '音乐');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await tester.pump();
      expect(find.text('综合'), findsOneWidget);
      await tester.pump(const Duration(milliseconds: 250));
      await tester.tap(find.text('播放队列'));
      await tester.pumpAndSettle();
      catalog.result.complete([]);
      tester.view.physicalSize = const Size(660, 480);
      await tester.pumpAndSettle();
      expect(find.text('队列还是空的'), findsOneWidget);
      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();
      expect(find.text('没有匹配结果'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'Drag preview survives clock updates, commits once, and cancels on selection change',
    (tester) async {
      final clock = ValueNotifier<Clock>((position: 5000, duration: 60000));
      addTearDown(clock.dispose);
      final commits = <int>[];
      Widget view(int key) => MaterialApp(
        home: Scaffold(
          body: MediaQuery(
            data: const MediaQueryData(
              disableAnimations: true,
              textScaler: TextScaler.linear(1.6),
            ),
            child: PlaybackSeekBar(
              key: ValueKey(key),
              clock: clock,
              playing: true,
              onSeek: (ms) async {
                commits.add(ms);
              },
            ),
          ),
        ),
      );
      await tester.pumpWidget(view(0));
      await tester.pumpAndSettle();
      final center = tester.getCenter(find.byType(Slider));
      final gesture = await tester.startGesture(center);
      await gesture.moveBy(const Offset(80, 0));
      await tester.pump();
      clock.value = (position: 6000, duration: 60000);
      await tester.pump();
      expect(find.text('0:06'), findsNothing);
      expect(commits, isEmpty);
      await gesture.up();
      await tester.pumpAndSettle();
      expect(commits.single, inInclusiveRange(30000, 42000));
      final next = await tester.startGesture(center);
      await tester.pumpWidget(view(1));
      await next.up();
      await tester.pumpAndSettle();
      expect(commits, hasLength(1));
      final cancelled = await tester.startGesture(center);
      await cancelled.moveBy(const Offset(60, 0));
      await cancelled.cancel();
      await tester.pumpAndSettle();
      expect(commits, hasLength(1));
    },
  );
}
