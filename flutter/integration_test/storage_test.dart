import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/cover_cache.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/ui/design/cover_image.dart';
import 'package:iey_flutter/ui/settings/storage_settings.dart';
import 'package:material_ui/material_ui.dart';

import 'desktop_binding.dart';

class _Files extends DesktopPlatform {
  _Files(this.root);
  final Directory root;

  @override
  Future<String> get directory async => root.path;
}

void main() {
  initializeDesktopTests();
  testWidgets(
    'Desktop storage restores the cover limit and clears only its own files',
    (tester) async {
      final location = await desktopPlatform.artworkDirectory;
      expect(location?.isAbsolute, isTrue);
      expect(
        location?.uri.pathSegments.where((p) => p.isNotEmpty).last,
        'artwork',
      );
      expect(location?.path, isNot(await desktopPlatform.directory));

      final root = await Directory.systemTemp.createTemp('iey-settings-');
      addTearDown(() => root.delete(recursive: true));
      final platform = _Files(root);
      final prefs = Preferences(true, platform: platform);
      addTearDown(prefs.dispose);
      final covers = Directory.fromUri(root.uri.resolve('artwork/'));
      final disk = CoverCache(Future.value(covers), prefs.diskBytes);
      addTearDown(() async {
        disk.dispose();
        await disk.settled;
      });
      await disk.load(
        Uri.parse('https://p1.music.126.net/fixture/1.jpg'),
        (_) async => (bytes: Uint8List(1024), cacheable: true),
        (bytes) async => bytes.length,
      );
      expect(disk.used, 1024);
      await tester.pumpWidget(
        CoverScope(
          disk: disk,
          child: Prefs(
            settings: prefs,
            child: const MaterialApp(home: Scaffold(body: StorageSettings())),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('调整上限').last);
      await tester.pumpAndSettle();
      await tester.enterText(find.byType(TextFormField), '32');
      await tester.pump();
      await tester.tap(find.text('保存'));
      await tester.pumpAndSettle();
      await disk.settled;
      await prefs.flush();
      expect(disk.limit, 32000000);
      await tester.tap(find.text('清理缓存'));
      await tester.pumpAndSettle();
      await disk.settled;
      await tester.pumpAndSettle();
      expect(disk.used, 0);
      expect(
        await covers.list().where((f) => f.path.endsWith('.cover')).isEmpty,
        isTrue,
      );
      final restored = Preferences(true, platform: platform);
      addTearDown(restored.dispose);
      await restored.load();
      expect(restored.diskBytes, 32000000);
      await tester.pumpWidget(const SizedBox());
    },
  );
}
