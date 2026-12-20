import 'package:flutter/gestures.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/discovery/search.dart';
import 'package:iey_flutter/ui/shell/window_header.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';

import 'support/test_catalog.dart';

class _Window extends DesktopPlatform {
  final presses = <Duration>[];
  @override
  Future<void> titleBarPressed(Duration timeStamp) async =>
      presses.add(timeStamp);
}

void main() {
  const gap = Offset(42, 48);

  testWidgets('Only a primary mouse press can start a native drag', (
    tester,
  ) async {
    final window = _Window();
    await tester.pumpWidget(
      WindowHeader(platform: window, back: () {}, forward: () {}),
    );
    await tester.tapAt(gap);
    await tester.tapAt(
      gap,
      kind: PointerDeviceKind.mouse,
      buttons: kSecondaryMouseButton,
    );
    expect(window.presses, isEmpty);
    const time = Duration(microseconds: 721005);
    final mouse = await tester.createGesture(kind: PointerDeviceKind.mouse);
    await mouse.down(gap, timeStamp: time);
    await mouse.up();
    expect(window.presses, [time]);
  });

  testWidgets(
    'Trackpad pans navigate once, never on pinch or vertical scroll',
    (tester) async {
      final steps = <String>[];
      await tester.pumpWidget(
        WindowHeader(
          platform: _Window(),
          back: () => steps.add('back'),
          forward: () => steps.add('forward'),
        ),
      );
      final pad = await tester.createGesture(kind: PointerDeviceKind.trackpad);
      for (final zoom in [1.2, 1.0]) {
        await pad.panZoomStart(gap);
        await pad.panZoomUpdate(
          gap,
          pan: Offset(1, zoom == 1 ? 50 : 0),
          scale: zoom,
        );
        await pad.panZoomUpdate(gap, pan: const Offset(100, 1));
        await pad.panZoomEnd();
      }
      expect(steps, isEmpty);
      for (final direction in [1.0, -1.0]) {
        await pad.panZoomStart(gap);
        for (final dx in [24.0, 65.0, 150.0, -65.0]) {
          await pad.panZoomUpdate(gap, pan: Offset(direction * dx, 2));
        }
        await pad.panZoomEnd();
      }
      expect(steps, ['back', 'forward']);
    },
  );

  testWidgets('Only header gaps accept wheel history and ignore momentum', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(1280, 850);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    await tester.pumpWidget(IeyApp(catalog: TestCatalog()));
    await tester.pumpAndSettle();
    Workspace workspace() =>
        tester.widget<Workspace>(find.byType(Workspace).first);
    final initial = workspace().page.kind;
    workspace().go('settings', '设置');
    await tester.pumpAndSettle();

    Future<void> wheel(Offset at, int ms, double dx) async {
      await tester.sendEventToBinding(
        PointerScrollEvent(
          timeStamp: Duration(milliseconds: ms),
          position: at,
          scrollDelta: Offset(dx, 0),
        ),
      );
      await tester.pumpAndSettle();
    }

    await wheel(tester.getCenter(find.byType(SearchPill)), 1, -60);
    await wheel(tester.getCenter(find.text('登录').first), 400, -60);
    await wheel(const Offset(600, 200), 800, -60);
    await wheel(gap, 1200, -25);
    expect(workspace().page.kind, 'settings');
    await wheel(gap, 1230, -25);
    expect(workspace().page.kind, initial);
    await wheel(gap, 1280, 90);
    expect(workspace().page.kind, initial);
    await wheel(const Offset(930, 32), 1800, 90);
    expect(workspace().page.kind, 'settings');
    await tester.tap(find.byType(SearchPill));
    await tester.pumpAndSettle();
    await wheel(tester.getCenter(find.byType(SearchInput)), 2200, -90);
    expect(workspace().page.kind, 'search');
  });
}
