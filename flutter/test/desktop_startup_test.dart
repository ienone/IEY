import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/checkpoint.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/media/controls.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/ui/design/palette.dart';
import 'package:iey_flutter/ui/design/theme.dart';
import 'package:iey_flutter/ui/shell/home_shell.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';
import 'package:material_ui/material_ui.dart';

import 'support/test_catalog.dart';

class _GuestDesktop extends DesktopPlatform implements MediaControls {
  final reads = <String>[];
  final writes = <(String, int)>[];
  @override
  MediaControls mediaControls() => this;
  @override
  void listen(MediaHandler? handler) {}
  @override
  Future<void> update(MediaState? state) async {}
  @override
  Future<String?> audio([String? value]) async => null;
  @override
  Future<QueueCheckpoint?> resume(String owner) async {
    reads.add(owner);
    return QueueCheckpoint.fromJson({
      'revision': 'test-queue',
      'queue': [
        const Track(
          title: '离线歌曲',
          artist: '本地',
          path: 'song.wav',
          duration: 60000,
        ).toJson(),
      ],
      'head': const QueueCursor(index: 0, mode: 0, position: 1250).toJson(),
    });
  }

  @override
  Future<void> moveCursor(
    String owner,
    String revision,
    QueueCursor cursor,
  ) async {
    writes.add((owner, cursor.position));
  }
}

void main() {
  testWidgets(
    'An offline login still restores and saves guest playback on a non-home page',
    (tester) async {
      final platform = _GuestDesktop();
      final prefs = Preferences(false, platform: platform)..set('startup', 3);
      addTearDown(prefs.dispose);
      final actions = <String>[];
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
              catalog: TestCatalog(),
              prefs: prefs,
              restore: true,
              resume: true,
              authenticate: (action, _) async {
                actions.add(action);
                throw const MusicError('离线，无法恢复登录', kind: 'network');
              },
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      final w = tester.widget<Workspace>(find.byType(Workspace).first);
      expect(w.page.kind, 'queue');
      expect(w.player.track?.path, 'song.wav');
      expect(w.player.clock.value.position, 1250);
      expect(find.text('离线，无法恢复登录'), findsOneWidget);
      await tester.tap(find.text('重试'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('以游客继续'));
      await tester.pumpAndSettle();
      expect(actions, ['restore', 'restore']);
      expect(w.session.error, isNull);
      expect(w.session.id, isNull);
      expect(platform.reads, ['guest']);
      await w.player.seek(1950);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
      await tester.pump();
      expect(platform.writes.last, ('guest', 1950));
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await w.player.seek(2600);
      await tester.pump(const Duration(milliseconds: 200));
      expect(platform.writes.last, ('guest', 2600));
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
}
