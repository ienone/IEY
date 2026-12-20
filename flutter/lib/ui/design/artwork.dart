import 'package:material_ui/material_ui.dart';

import '../../core/artwork.dart';
import 'cover_blur.dart';
import 'cover_image.dart';

class Artwork extends StatelessWidget {
  const Artwork(
    this.url, {
    super.key,
    required this.size,
    this.radius = 12,
    this.playlistId,
    this.decodePixels,
    this.caption = false,
    this.memoryOnly = false,
    this.placeholder,
  });
  final int? playlistId, decodePixels;
  final bool caption, memoryOnly;
  final Widget? placeholder;
  Widget recover(Widget fallback) {
    final id = playlistId;
    if (id == null) return fallback;
    final future = ArtworkRecovery.fallback(id, url ?? '');
    return FutureBuilder(
      future: future,
      builder: (_, snap) {
        final cover = snap.data;
        if (cover == null || cover == url) return fallback;
        return Artwork(
          cover,
          size: size,
          radius: radius,
          memoryOnly: memoryOnly,
        );
      },
    );
  }

  final String? url;
  final double size, radius;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final fallback =
        placeholder ??
        ColoredBox(
          color: colors.secondaryContainer,
          child: Icon(
            Icons.music_note_rounded,
            color: colors.onSecondaryContainer,
            size: size * .48,
          ),
        );
    // Use the same thumbnail buckets as ArtworkCache.kt. Minor layout changes
    // should hit the same network and decoded-image cache entries.
    final requested = (size * MediaQuery.devicePixelRatioOf(context)).ceil();
    final pixels =
        decodePixels ??
        const [
          64,
          96,
          128,
          192,
          256,
          384,
          512,
          640,
        ].firstWhere((n) => n >= requested, orElse: () => 640);
    final disk = memoryOnly ? null : CoverScope.of(context);
    final safe = Uri.tryParse(url ?? '');
    final src =
        safe != null &&
            safe.hasAuthority &&
            ['https', 'http'].contains(safe.scheme)
        ? safe.replace(scheme: 'https')
        : null;
    final thumb =
        src != null &&
            src.host.endsWith('.music.126.net') &&
            (!src.hasQuery || RegExp(r'^param=\d+y\d+$').hasMatch(src.query))
        ? src.replace(queryParameters: {'param': '${pixels}y$pixels'})
        : src;
    Widget frame(
      BuildContext context,
      Widget child,
      int? frame,
      bool synchronous,
    ) {
      if (frame == null) return fallback;
      if (caption && child is RawImage && child.image != null) {
        return FadedArtwork(child.image!, ArtworkFade.caption);
      }
      return child;
    }

    return ClipRRect(
      borderRadius: BorderRadius.circular(radius),
      child: SizedBox.square(
        dimension: size,
        child: src == null || thumb == null
            ? recover(fallback)
            : Image(
                image: ResizeImage(coverImage(thumb, disk), width: pixels),
                key: ValueKey(url),
                fit: BoxFit.cover,
                frameBuilder: frame,
                excludeFromSemantics: caption,
                gaplessPlayback: true,
                errorBuilder: (_, _, _) => thumb == src
                    ? recover(fallback)
                    : Image(
                        image: ResizeImage(
                          coverImage(src, disk),
                          width: pixels,
                        ),
                        fit: BoxFit.cover,
                        frameBuilder: frame,
                        excludeFromSemantics: caption,
                        gaplessPlayback: true,
                        errorBuilder: (_, _, _) => recover(fallback),
                      ),
              ),
      ),
    );
  }
}
