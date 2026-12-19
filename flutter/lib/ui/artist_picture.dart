import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:material_ui/material_ui.dart';

/// ArtistCoverCrop.kt samples 23 columns across the upper seventh. Only trim
/// a flat strip followed by a pronounced, varied transition into the photo.
int _topBorder(int width, int height, ByteData pixels) {
  if (width < 64 || height < 64) return 0;
  int pixel(int x, int y) => pixels.getUint32((width * y + x) * 4) >> 8;
  final xs = [for (var i = 1; i <= 23; i++) i * width ~/ 24];
  final base = pixel(width ~/ 2, 0);
  int distance(int a, int b) => math.max(
    ((a >> 16) - (b >> 16)).abs(),
    math.max(
      (((a >> 8) & 255) - ((b >> 8) & 255)).abs(),
      ((a & 255) - (b & 255)).abs(),
    ),
  );
  for (var y = 0; y < height ~/ 7; y++) {
    if (xs.where((x) => distance(pixel(x, y), base) > 12).length < 3) continue;
    if (y < math.max(2, height ~/ 150)) return 0;
    final step = math.max(1, height ~/ 700);
    final inside = y + 2 * step, center = pixel(width ~/ 2, inside);
    final changed = xs
        .where((x) => distance(pixel(x, inside), base) > 14)
        .length;
    final varied = xs
        .where((x) => distance(pixel(x, inside), center) > 18)
        .length;
    return changed > xs.length ~/ 2 && varied >= xs.length ~/ 3 ? y + step : 0;
  }
  return 0;
}

/// Resolve once for the whole header. Resizing the window, switching the
/// section and collapsing the header all reuse the same decoded frame.
class ArtistPicture extends StatefulWidget {
  const ArtistPicture({
    super.key,
    required this.url,
    this.preview,
    required this.builder,
    required this.feather,
  });
  final String? url, preview;
  final bool feather;
  final Widget Function(double aspect, Widget? image) builder;
  @override
  State<ArtistPicture> createState() => _PictureState();
}

class _PictureState extends State<ArtistPicture> {
  ImageStream? stream;
  ImageStreamListener? listener;
  ImageInfo? frame;
  bool loaded = false;
  int crop = 0, generation = 0;
  @override
  void initState() {
    super.initState();
    load();
  }

  @override
  void didUpdateWidget(ArtistPicture old) {
    super.didUpdateWidget(old);
    if (old.url != widget.url || old.preview != widget.preview) load();
  }

  void clear() {
    if (listener != null) stream?.removeListener(listener!);
    listener = null;
    stream = null;
    frame?.dispose();
    frame = null;
    crop = 0;
  }

  @override
  void dispose() {
    generation++;
    clear();
    super.dispose();
  }

  void load({bool fallback = false}) {
    clear();
    final ticket = ++generation;
    final raw = fallback ? widget.preview : widget.url;
    final url = Uri.tryParse(raw ?? '');
    loaded =
        url == null ||
        !url.hasAuthority ||
        !['http', 'https'].contains(url.scheme);
    if (loaded || url == null) return;
    final source = url.replace(scheme: 'https');
    stream = ResizeImage(
      NetworkImage(source.toString()),
      width: 1024,
      allowUpscaling: false,
    ).resolve(ImageConfiguration.empty);
    listener = ImageStreamListener(
      (image, synchronous) async {
        stream?.removeListener(listener!);
        listener = null;
        final picture = image.image;
        int top = 0;
        try {
          final bytes = await picture.toByteData();
          if (bytes != null && mounted && ticket == generation) {
            top = _topBorder(picture.width, picture.height, bytes);
          }
        } finally {
          if (!mounted || ticket != generation) {
            image.dispose();
          } else {
            setState(() {
              frame = image;
              crop = top;
              loaded = true;
            });
          }
        }
      },
      onError: (Object error, StackTrace? stack) {
        if (!mounted || ticket != generation) return;
        if (!fallback && widget.preview != null && widget.preview != raw) {
          load(fallback: true);
        } else {
          setState(() => loaded = true);
        }
      },
    );
    stream!.addListener(listener!);
  }

  @override
  Widget build(BuildContext context) {
    final image = frame?.image;
    if (image == null) {
      return widget.builder(1, loaded ? null : const SizedBox.expand());
    }
    return widget.builder(
      image.width / (image.height - crop),
      RepaintBoundary(
        child: CustomPaint(
          painter: _Portrait(image, crop, widget.feather),
          size: Size.infinite,
        ),
      ),
    );
  }
}

class _Portrait extends CustomPainter {
  _Portrait(this.image, this.crop, this.feather);
  final bool feather;
  final ui.Image image;
  final int crop;
  @override
  void paint(Canvas canvas, Size size) {
    final source = Size(
      image.width.toDouble(),
      (image.height - crop).toDouble(),
    );
    final width = feather ? size.width / 1.38 : size.width;
    final left = size.width - width;
    final fit = applyBoxFit(BoxFit.cover, source, Size(width, size.height));
    final rect = Alignment.topCenter.inscribe(
      fit.source,
      Offset(0, crop.toDouble()) & source,
    );
    // Extend only the colour of the first interior pixel into the
    // feather. Keep the face of the portrait unfiltered at its own scale.
    if (feather) {
      canvas.save();
      canvas.clipRect(Rect.fromLTWH(0, 0, left + 1, size.height));
      canvas.drawImageRect(
        image,
        Rect.fromLTWH(rect.left + 1, rect.top, 1, rect.height),
        Rect.fromLTWH(0, 0, left + 1, size.height),
        Paint()
          ..filterQuality = FilterQuality.low
          ..imageFilter = ui.ImageFilter.blur(
            sigmaX: 0,
            sigmaY: 8,
            tileMode: TileMode.clamp,
          ),
      );
      canvas.restore();
    }
    canvas.drawImageRect(
      image,
      rect,
      Rect.fromLTWH(left, 0, width, size.height),
      Paint()..filterQuality = FilterQuality.low,
    );
  }

  @override
  bool shouldRepaint(_Portrait old) =>
      image != old.image || crop != old.crop || feather != old.feather;
}
