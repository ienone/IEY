import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:material_ui/material_ui.dart';

enum ArtworkFade {
  caption(.26, 1, 12),
  portraitLeft(.29, 0, 22),
  portraitBottom(.42, .94, 12);

  const ArtworkFade(this.clearAt, this.softAt, this.radius);
  final double clearAt, softAt, radius;
}

/// Share the same two-pass filter for the daily covers and artist portraits.
/// The source frame is owned by Image or ArtistPicture.
class FadedArtwork extends StatelessWidget {
  const FadedArtwork(this.image, this.fade, {super.key, this.cropTop = 0});
  final ui.Image image;
  final ArtworkFade fade;
  final int cropTop;
  static final _program = ui.FragmentProgram.fromAsset(
    'shaders/cover_blur.frag',
  );

  @override
  Widget build(BuildContext context) {
    final scale = MediaQuery.devicePixelRatioOf(context);
    return RepaintBoundary(
      child: FutureBuilder(
        future: _program,
        builder: (_, program) => CustomPaint(
          painter: _CoverPainter(image, cropTop, fade, scale, program.data),
          size: Size.infinite,
        ),
      ),
    );
  }
}

class _CoverPainter extends CustomPainter {
  _CoverPainter(this.image, this.cropTop, this.fade, this.scale, this.program);
  final ui.Image image;
  final int cropTop;
  final ArtworkFade fade;
  final double scale;
  final ui.FragmentProgram? program;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty) return;
    final horizontal = fade == ArtworkFade.portraitLeft;
    final photoWidth = horizontal ? size.width / 1.38 : size.width;
    final left = size.width - photoWidth;
    final source = Size(
      image.width.toDouble(),
      (image.height - cropTop).toDouble(),
    );
    final fit = applyBoxFit(
      BoxFit.cover,
      source,
      Size(photoWidth, size.height),
    );
    final alignment = fade == ArtworkFade.caption
        ? Alignment.center
        : Alignment.topCenter;
    final crop = alignment.inscribe(
      fit.source,
      Offset(0, cropTop.toDouble()) & source,
    );
    final effect = program;
    if (effect == null) {
      canvas.drawImageRect(
        image,
        crop,
        Rect.fromLTWH(left, 0, photoWidth, size.height),
        Paint()..filterQuality = FilterQuality.low,
      );
      return;
    }

    final radius = math.min(48.0, fade.radius * scale);
    final retina = fade == ArtworkFade.caption && radius >= 18;
    final density = retina ? scale / 2 : scale;
    final width = (size.width * density).ceil(),
        height = (size.height * density).ceil();
    final viewport = Rect.fromLTWH(0, 0, width.toDouble(), height.toDouble());
    final delta = fade.softAt - fade.clearAt;

    void pass(Canvas target, ui.Image input, {required bool first}) {
      final shader = effect.fragmentShader();
      try {
        shader
          ..setFloat(0, viewport.width)
          ..setFloat(1, viewport.height)
          ..setFloat(2, horizontal ? 1 / (viewport.width * delta) : 0)
          ..setFloat(3, horizontal ? 0 : 1 / (viewport.height * delta))
          ..setFloat(4, -fade.clearAt / delta)
          ..setFloat(5, retina ? radius / 2 : radius)
          ..setFloat(6, left * density)
          ..setFloat(7, crop.left / image.width)
          ..setFloat(8, crop.top / image.height)
          ..setFloat(9, crop.width / image.width)
          ..setFloat(10, crop.height / image.height)
          ..setFloat(11, first ? 1 : 0)
          ..setFloat(12, first ? 0 : 1)
          ..setFloat(13, !first && retina ? 1 : 0)
          ..setImageSampler(0, input, filterQuality: FilterQuality.low)
          ..setImageSampler(1, image, filterQuality: FilterQuality.low);
        target.drawRect(viewport, Paint()..shader = shader);
      } finally {
        shader.dispose();
      }
    }

    final recorder = ui.PictureRecorder();
    pass(Canvas(recorder), image, first: true);
    final picture = recorder.endRecording();
    try {
      final intermediate = picture.toImageSync(width, height);
      canvas.save();
      try {
        canvas.scale(size.width / width, size.height / height);
        pass(canvas, intermediate, first: false);
      } finally {
        canvas.restore();
        intermediate.dispose();
      }
    } finally {
      picture.dispose();
    }
  }

  @override
  bool shouldRepaint(_CoverPainter old) =>
      image != old.image ||
      cropTop != old.cropTop ||
      fade != old.fade ||
      scale != old.scale ||
      program != old.program;
}
