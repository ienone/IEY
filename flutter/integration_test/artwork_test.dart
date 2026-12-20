import 'dart:io';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/cover_cache.dart';
import 'package:iey_flutter/ui/design/artwork_theme.dart';
import 'package:iey_flutter/ui/design/cover_image.dart';
import 'package:material_ui/material_ui.dart';

import 'desktop_binding.dart';

/// Only replace the network. Exercise the real image decoder, thumbnail
/// retry, isolate quantizer, palette cache and themed widget.
class _Covers extends CoverCache {
  _Covers() : super(Future.value(null), 0);

  bool online = false;
  int attempts = 0;

  @override
  Future<T> load<T>(
    Uri source,
    Future<DownloadedCover> Function(Uri) download,
    Future<T> Function(Uint8List) decode,
  ) async {
    final primary = source.path == '/primary.jpg';
    if (primary) {
      attempts++;
      if (!online) throw const SocketException('offline');
    }
    final recorder = ui.PictureRecorder();
    ui.Canvas(recorder).drawColor(
      primary ? const Color(0xffff0000) : const Color(0xff0000ff),
      ui.BlendMode.src,
    );
    final picture = recorder.endRecording();
    final image = await picture.toImage(128, 128);
    try {
      final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
      return await decode(bytes!.buffer.asUint8List());
    } finally {
      picture.dispose();
      image.dispose();
    }
  }
}

void main() {
  initializeDesktopTests();
  testWidgets('A fallback color yields to the cover after reconnecting', (
    tester,
  ) async {
    final cache = _Covers();
    addTearDown(cache.dispose);
    final base = ThemeData(colorSchemeSeed: const Color(0xff008000));
    late Color color;
    Future<void> showCover(int visit) async {
      await tester.pumpWidget(
        MaterialApp(
          theme: base,
          home: MediaQuery(
            data: const MediaQueryData(disableAnimations: true),
            child: CoverScope(
              disk: cache,
              child: CoverTheme(
                key: ValueKey(visit),
                url: 'https://p1.music.126.net/primary.jpg',
                fallback: 'https://p1.music.126.net/backup.jpg',
                child: Builder(
                  builder: (context) {
                    color = Theme.of(context).colorScheme.primary;
                    return const SizedBox.shrink();
                  },
                ),
              ),
            ),
          ),
        ),
      );
      for (var i = 0; i < 100 && color == base.colorScheme.primary; i++) {
        await tester.pump(const Duration(milliseconds: 50));
      }
    }

    await showCover(0);
    expect(color.b, greaterThan(color.r));
    expect(cache.attempts, 2);
    // The parent can rebuild whenever a volume slider moves. The same
    // on-screen cover must not hit both failed URLs on every update.
    for (var i = 0; i < 3; i++) {
      await showCover(0);
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(cache.attempts, 2);
    cache.online = true;
    await showCover(1);
    expect(color.r, greaterThan(color.b));
    expect(cache.attempts, 3);
    await showCover(2);
    expect(color.r, greaterThan(color.b));
    expect(cache.attempts, 3);
  });
}
