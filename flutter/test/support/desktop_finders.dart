import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart' show Tooltip;

// flutter_test.byTooltip only recognizes Flutter's bundled Material widget.
Finder tooltip(String message) => find.byWidgetPredicate(
  (widget) => widget is Tooltip && widget.message == message,
  description: 'Tooltip "$message"',
);

// A signed-in listener reaches recent plays through the profile hover menu.
Future<void> openAccountMenu(WidgetTester tester) async {
  final menu = tooltip('账户选项');
  await tester.ensureVisible(menu);
  await tester.pump();
  final mouse = await tester.createGesture(kind: PointerDeviceKind.mouse);
  await mouse.addPointer();
  try {
    await mouse.moveTo(tester.getCenter(menu));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    await tester.tap(menu);
    await tester.pump(const Duration(milliseconds: 350));
  } finally {
    await mouse.removePointer();
  }
}
