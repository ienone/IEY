import 'dart:io';
import 'dart:ui' show PointerDeviceKind;

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/discovery/search.dart';
import 'package:iey_flutter/ui/player/seek_bar.dart';
import 'package:iey_flutter/ui/player/stage.dart';
import 'package:iey_flutter/ui/player/transport.dart';
import 'package:iey_flutter/ui/shell/listening_pane.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';
import 'package:iey_flutter/ui/shell/workspace_viewport.dart';
import 'package:material_ui/material_ui.dart';

import 'support/desktop_finders.dart';
import 'support/test_catalog.dart';

Future<void> command(WidgetTester tester, LogicalKeyboardKey key) async {
  final keyModifier = Platform.isMacOS
      ? LogicalKeyboardKey.metaLeft
      : LogicalKeyboardKey.controlLeft;
  await tester.sendKeyDownEvent(keyModifier);
  await tester.sendKeyEvent(key);
  await tester.sendKeyUpEvent(keyModifier);
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('Dragging to zero keeps the pre-drag volume for unmute', (
    tester,
  ) async {
    final player = Player();
    addTearDown(player.dispose);
    await tester.pumpWidget(
      MaterialApp(
        home: Material(child: Center(child: VolumeButton(player))),
      ),
    );
    await tester.tap(tooltip('音量'));
    await tester.pumpAndSettle();
    final start = tester.getCenter(find.byType(Slider)) - const Offset(15, 0);
    await tester.tapAt(start);
    await tester.pumpAndSettle();
    final initial = player.volume;
    expect(initial, inExclusiveRange(.3, .5));
    // Keep a single mouse pointer through multiple slider rebuilds. A series
    // of independent taps would legitimately update the last audible value.
    final drag = await tester.startGesture(
      start,
      kind: PointerDeviceKind.mouse,
    );
    await tester.pump(const Duration(milliseconds: 50));
    for (var i = 1; i <= 30; i++) {
      await drag.moveTo(start - Offset(62 * i / 30, 0));
      await tester.pump(const Duration(milliseconds: 22));
      if (i == 15) expect(player.volume, inExclusiveRange(0, initial));
    }
    await drag.up();
    await tester.pumpAndSettle();
    expect(player.volume, 0);
    await tester.tap(tooltip('取消静音'));
    await tester.pumpAndSettle();
    expect(player.volume, initial);
  });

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
    expect(p.plays.stats(track.id)?.count, 2);
    p.owner = 2;
    expect(p.offset(track), 0);
    expect(p.pins, isEmpty);
    expect(p.terms, isEmpty);
    expect(p.plays.recent, isEmpty);
    p.owner = 1;
    expect(p.pins, [33]);
    expect(p.offset(track), -100);
    p.dispose();
  });
  testWidgets('The stage can reverse mid-flight and respects reduced motion', (
    tester,
  ) async {
    await tester.pumpWidget(IeyApp(catalog: TestCatalog()));
    await tester.pumpAndSettle();
    final w = tester.widget<Workspace>(find.byType(Workspace).first);
    w.player.restoreQueue(
      [const Track(title: '本地测试', artist: '本地音乐', path: 'test.wav')],
      0,
      0,
      0,
    );
    await tester.pumpAndSettle();
    w.go('stage', '播放器');
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 90));
    w.back();
    await tester.pumpAndSettle();
    expect(find.byType(Stage), findsNothing);
    tester.widget<Prefs>(find.byType(Prefs)).notifier!.set('reduced', true);
    await tester.pumpAndSettle();
    w.go('stage', '播放器');
    await tester.pump();
    expect(find.byType(Stage), findsOneWidget);
    w.back();
    await tester.pump();
    expect(find.byType(Stage), findsNothing);
  });

  testWidgets(
    'The same queue can switch between pinned and overlay while resizing',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1280, 850);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      await tester.pumpWidget(IeyApp(catalog: TestCatalog()));
      await tester.pumpAndSettle();
      final workspace = tester.widget<Workspace>(find.byType(Workspace).first);
      final prefs = tester.widget<Prefs>(find.byType(Prefs)).notifier!;
      final main = find.byType(WorkspaceViewport);
      final pane = find.byType(ListeningPane);
      double width(Finder view) =>
          MediaQuery.sizeOf(tester.element(view)).width;
      prefs.set('pinPanel', true);
      workspace.player.restoreQueue(
        [const Track(title: '队列测试', artist: '本地', path: '/queue.wav')],
        0,
        0,
        0,
      );
      workspace.queue();
      await tester.pumpAndSettle();
      expect(tester.widget<ListeningPane>(pane).pinned, isTrue);
      expect(width(main), 896);
      expect(width(pane), 384);
      expect(tester.getSize(main).width, width(main));

      await tester.tap(find.text('播放队列'));
      await tester.pumpAndSettle();
      expect(pane, findsNothing);
      expect(find.text('待播'), findsOneWidget);
      expect(width(main), 1280);
      workspace.back();
      await tester.pumpAndSettle();
      expect(tester.widget<ListeningPane>(pane).pinned, isTrue);
      expect(find.text('待播'), findsOneWidget);

      tester.view.physicalSize = const Size(660, 480);
      await tester.pumpAndSettle();
      expect(tester.widget<ListeningPane>(pane).pinned, isFalse);
      expect(width(main), 660);
      expect(width(pane), 420);
      workspace.back();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 40));
      workspace.queue();
      await tester.pumpAndSettle();
      expect(pane, findsOneWidget);
      expect(workspace.player.track?.path, '/queue.wav');

      prefs.set('reduced', true);
      await tester.pumpAndSettle();
      workspace.back();
      await tester.pump();
      expect(pane, findsNothing);
      tester.view.physicalSize = const Size(1280, 850);
      await tester.pumpAndSettle();
      expect(width(main), 1280);
    },
  );

  testWidgets('The full queue can open history even without a current song', (
    tester,
  ) async {
    await tester.pumpWidget(IeyApp(catalog: TestCatalog()));
    await tester.pumpAndSettle();
    final prefs = tester.widget<Prefs>(find.byType(Prefs)).notifier!;
    prefs.record(const Track(id: 9, title: '刚才听过', artist: '歌手'));
    final w = tester.widget<Workspace>(find.byType(Workspace).first);
    w.go('queue', '播放队列');
    await tester.pumpAndSettle();
    await tester.tap(find.text('历史'));
    await tester.pumpAndSettle();
    expect(find.text('刚才听过'), findsOneWidget);
    await tester.tap(find.text('待播'));
    await tester.pumpAndSettle();
    expect(find.text('队列还是空的'), findsOneWidget);
  });

  testWidgets('Escape leaves suggestions and returns Space to playback', (
    tester,
  ) async {
    final catalog = TestCatalog(
      request: (section, _) async => section == 'terms' ? ['晴天伴奏'] : [],
    )..result.complete([]);
    await tester.pumpWidget(IeyApp(catalog: catalog));
    await tester.pumpAndSettle();
    final player = tester
        .widget<Workspace>(find.byType(Workspace).first)
        .player;
    var toggles = 0;
    player.roomToggle = () async {
      toggles++;
    };
    await command(tester, LogicalKeyboardKey.keyK);
    final field = find.byType(EditableText);
    final editor = tester.widget<EditableText>(field);
    tester.testTextInput.updateEditingValue(
      const TextEditingValue(
        text: 'qing',
        composing: TextRange(start: 0, end: 4),
      ),
    );
    await tester.pump();
    expect(await tester.sendKeyDownEvent(LogicalKeyboardKey.escape), isFalse);
    await tester.sendKeyUpEvent(LogicalKeyboardKey.escape);
    await tester.pump();
    expect(editor.focusNode.hasFocus, isTrue);
    expect(editor.controller.value.composing.isCollapsed, isFalse);

    await tester.enterText(field, '晴天');
    await tester.pump(const Duration(milliseconds: 350));
    await tester.pumpAndSettle();
    expect(find.text('晴天伴奏'), findsOneWidget);
    await tester.sendKeyEvent(LogicalKeyboardKey.escape);
    await tester.pumpAndSettle();
    expect(find.text('晴天伴奏'), findsNothing);
    expect(editor.focusNode.hasFocus, isFalse);
    await tester.sendKeyEvent(LogicalKeyboardKey.space);
    await tester.pump();
    expect(toggles, 1);
    expect(field, findsOneWidget);
    expect(editor.controller.text, '晴天');
  });

  testWidgets('Submitting or leaving search releases desktop shortcuts', (
    tester,
  ) async {
    final catalog = TestCatalog()..result.complete([]);
    await tester.pumpWidget(IeyApp(catalog: catalog));
    await tester.pumpAndSettle();
    final player = tester
        .widget<Workspace>(find.byType(Workspace).first)
        .player;
    final initial = player.volume;
    await command(tester, LogicalKeyboardKey.keyK);
    await tester.enterText(find.byType(EditableText), '晴天');
    await command(tester, LogicalKeyboardKey.arrowDown);
    expect(player.volume, initial, reason: 'Typing must not adjust the player');
    await tester.testTextInput.receiveAction(TextInputAction.search);
    await tester.pumpAndSettle();
    await command(tester, LogicalKeyboardKey.arrowDown);
    expect(player.volume, closeTo(initial - .05, .001));
    await command(tester, LogicalKeyboardKey.keyK);
    expect(
      tester.widget<EditableText>(find.byType(EditableText)).focusNode.hasFocus,
      isTrue,
    );
    await tester.sendKeyEvent(LogicalKeyboardKey.escape);
    await tester.pumpAndSettle();
    await command(tester, LogicalKeyboardKey.comma);
    expect(find.text('外观与动效'), findsOneWidget);
  });

  testWidgets(
    'Keyboard history and controls at the minimum desktop window size',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(660, 480);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      await tester.pumpWidget(IeyApp(catalog: TestCatalog()));
      await tester.pumpAndSettle();
      await command(tester, LogicalKeyboardKey.comma);
      expect(find.text('外观与动效'), findsOneWidget);
      await command(tester, LogicalKeyboardKey.bracketLeft);
      expect(find.text('测试歌曲'), findsOneWidget);
      await command(tester, LogicalKeyboardKey.bracketRight);
      expect(find.text('外观与动效'), findsOneWidget);
      final w = tester.widget<Workspace>(find.byType(Workspace).first);
      w.go('local', '本地音乐');
      await tester.pumpAndSettle();
      await tester.tap(find.text('添加音乐'));
      await tester.pumpAndSettle();
      expect(find.text('导入文件夹'), findsOneWidget);
      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await tester.pumpAndSettle();
      w.player.restoreQueue(
        List.generate(4, (i) => Track(id: i + 1, title: '歌曲$i', artist: '艺人')),
        1,
        0,
        0,
      );
      await tester.pumpAndSettle();
      await tester.tap(find.bySemanticsLabel('歌曲1的更多操作'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('待播队列'));
      await tester.pumpAndSettle();
      await tester.tap(find.bySemanticsLabel('列表内查找'));
      await tester.pumpAndSettle();
      await tester.enterText(find.byType(EditableText).last, '歌曲1');
      await tester.pumpAndSettle();
      expect(find.text('歌曲2'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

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
      await tester.tap(find.byType(SearchPill));
      await tester.pumpAndSettle();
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
      await tester.tap(find.bySemanticsLabel('返回'));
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
