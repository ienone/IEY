import 'dart:io';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/cover_cache.dart';
import 'package:iey_flutter/ui/design/artwork_theme.dart';
import 'package:iey_flutter/ui/design/cover_image.dart';
import 'package:iey_flutter/ui/design/palette.dart';
import 'package:iey_flutter/ui/design/theme.dart' show ieyTheme;
import 'package:material_ui/material_ui.dart';

import 'desktop_binding.dart';

Future<Uint8List> _rasterize(
  ui.PictureRecorder recorder,
  int size, {
  ui.ImageByteFormat format = ui.ImageByteFormat.rawRgba,
}) async {
  final picture = recorder.endRecording();
  try {
    final image = await picture.toImage(size, size);
    try {
      final bytes = await image.toByteData(format: format);
      return bytes!.buffer.asUint8List();
    } finally {
      image.dispose();
    }
  } finally {
    picture.dispose();
  }
}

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
    return decode(
      await _rasterize(recorder, 128, format: ui.ImageByteFormat.png),
    );
  }
}

void main() {
  initializeDesktopTests();
  testWidgets('The desktop theme renders distinct Chinese glyphs', (_) async {
    final theme = ieyTheme(
      Brightness.light,
      seed: AppPalette.ocean.seed,
      variant: PaletteStyle.cmf,
    );
    // Exercise the renderer. Fontconfig can list a CJK font even when
    // the engine draws the same missing-glyph box for every character.
    Future<Uint8List> render(String glyph) {
      final style = theme.textTheme.bodyMedium!.copyWith(fontSize: 36);
      final painter = TextPainter(
        text: TextSpan(text: glyph, style: style),
        textDirection: TextDirection.ltr,
      )..layout();
      final recorder = ui.PictureRecorder();
      painter.paint(ui.Canvas(recorder), Offset.zero);
      painter.dispose();
      return _rasterize(recorder, 64);
    }

    expect(await render('音'), isNot(orderedEquals(await render('乐'))));
  });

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
