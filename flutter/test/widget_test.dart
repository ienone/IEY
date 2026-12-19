import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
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
  Future<List<Track>> songs({String? query, int? chart}) async {
    if (query != null) return result.future;
    return [const Track(id: 1, title: '测试歌曲', artist: '测试歌手')];
  }
}

void main() {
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
      expect(find.text('“音乐”的搜索结果'), findsOneWidget);
      await tester.tap(find.text('播放队列'));
      await tester.pumpAndSettle();
      catalog.result.complete([]);
      tester.view.physicalSize = const Size(660, 480);
      await tester.pumpAndSettle();
      expect(find.text('队列还是空的'), findsOneWidget);
      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();
      expect(find.text('没有找到歌曲'), findsOneWidget);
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
