import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import 'cover_blur.dart';
import 'iey_ink.dart';
import 'ripple.dart';
import 'palette.dart';
export 'artwork_theme.dart' show ArtworkSurface, CoverTheme, WorkspaceFlow;

ThemeData ieyTheme(
  Brightness brightness, {
  required int seed,
  int? second,
  required PaletteStyle variant,
  bool contrast = false,
  bool reduced = false,
}) {
  final colors = IeyPalette(
    seed,
    variant,
    brightness,
    second: second,
    contrast: contrast,
  ).scheme;
  final typography = Typography.material2025(
    platform: TargetPlatform.macOS,
    colorScheme: colors,
  );
  final base = ThemeData(colorScheme: colors, typography: typography);
  final type = base.textTheme;
  final buttonFeedback = ieyButtonFeedback(reduced: reduced);
  return base.copyWith(
    splashFactory: reduced ? NoSplash.splashFactory : const IeyRippleFactory(),
    highlightColor: Colors.transparent,
    textTheme: type.copyWith(
      headlineLarge: type.headlineLarge?.copyWith(
        fontWeight: FontWeight.w700,
        fontSize: 32,
        height: 40 / 32,
      ),
      titleLarge: type.titleLarge?.copyWith(
        fontWeight: FontWeight.w600,
        fontSize: 22,
        height: 28 / 22,
      ),
      titleMedium: type.titleMedium?.copyWith(
        fontWeight: FontWeight.w500,
        fontSize: 16,
        height: 22 / 16,
      ),
      bodySmall: type.bodySmall?.copyWith(
        fontWeight: FontWeight.w400,
        fontSize: 13,
        height: 18 / 13,
      ),
    ),
    sliderTheme: const SliderThemeData(
      trackShape: GappedSliderTrackShape(),
      thumbShape: HandleThumbShape(),
      thumbSize: WidgetStatePropertyAll(Size(4, 44)),
      trackHeight: 12,
      trackGap: 6,
    ),
    scaffoldBackgroundColor: colors.surfaceContainerLow,
    iconButtonTheme: IconButtonThemeData(
      variant: StyleVariant.material3Expressive,
      style: buttonFeedback,
    ),
    filledButtonTheme: FilledButtonThemeData(
      variant: StyleVariant.material3Expressive,
      style: buttonFeedback,
    ),
    textButtonTheme: TextButtonThemeData(style: buttonFeedback),
    outlinedButtonTheme: OutlinedButtonThemeData(style: buttonFeedback),
    menuTheme: MenuThemeData(
      style: MenuStyle(
        visualDensity: VisualDensity.standard,
        backgroundColor: WidgetStatePropertyAll(colors.surfaceContainerHighest),
        elevation: const WidgetStatePropertyAll(8),
        surfaceTintColor: const WidgetStatePropertyAll(Colors.transparent),
        shape: const WidgetStatePropertyAll(
          RoundedRectangleBorder(
            borderRadius: BorderRadius.all(Radius.circular(16)),
          ),
        ),
      ),
    ),
    menuButtonTheme: MenuButtonThemeData(
      style: const ButtonStyle(
        visualDensity: VisualDensity.standard,
        minimumSize: WidgetStatePropertyAll(Size(112, 48)),
        shape: WidgetStatePropertyAll(MenuFeedbackShape()),
        padding: WidgetStatePropertyAll(
          EdgeInsets.symmetric(horizontal: 16, vertical: 6),
        ),
      ).merge(buttonFeedback),
    ),
    tooltipTheme: const TooltipThemeData(
      waitDuration: Duration(milliseconds: 550),
      preferBelow: false,
      padding: EdgeInsets.symmetric(horizontal: 10, vertical: 6),
    ),
  );
}

String timeLabel(int ms) =>
    '${ms ~/ 60000}:${(ms ~/ 1000 % 60).toString().padLeft(2, "0")}';

class Artwork extends StatelessWidget {
  const Artwork(
    this.url, {
    super.key,
    required this.size,
    this.radius = 12,
    this.playlistId,
    this.decodePixels,
    this.caption = false,
    this.placeholder,
  });
  final int? playlistId, decodePixels;
  final bool caption;
  final Widget? placeholder;
  static final _recovered = <(int, String), Future<String?>>{};
  Widget recover(Widget fallback) {
    final id = playlistId;
    if (id == null) return fallback;
    final k = (id, url ?? '');
    if (_recovered.length >= 64 && !_recovered.containsKey(k)) {
      _recovered.remove(_recovered.keys.first);
    }
    final future = _recovered.putIfAbsent(k, () async {
      try {
        return await library('track_cover', {'id': id}) as String?;
      } catch (_) {
        _recovered.remove(k);
        return null;
      }
    });
    return FutureBuilder(
      future: future,
      builder: (_, snap) {
        final cover = snap.data;
        if (cover == null || cover == url) return fallback;
        return Artwork(cover, size: size, radius: radius);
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
            : Image.network(
                thumb.toString(),
                key: ValueKey(url),
                fit: BoxFit.cover,
                cacheWidth: pixels,
                frameBuilder: frame,
                excludeFromSemantics: caption,
                gaplessPlayback: true,
                errorBuilder: (_, _, _) => thumb == src
                    ? recover(fallback)
                    : Image.network(
                        src.toString(),
                        fit: BoxFit.cover,
                        cacheWidth: pixels,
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

class Busy extends StatelessWidget {
  const Busy({super.key});
  @override
  Widget build(BuildContext context) => Center(
    child: MediaQuery.disableAnimationsOf(context)
        ? const Text('加载中…')
        : const LoadingIndicator(semanticsLabel: '加载中'),
  );
}

class Notice extends StatelessWidget {
  const Notice(this.message, {super.key, this.action, this.onTap});
  final String message;
  final String? action;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Wrap(
        alignment: WrapAlignment.center,
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 14,
        children: [
          Text(message, style: Theme.of(context).textTheme.bodyLarge),
          if (action != null)
            FilledButton.tonal(onPressed: onTap, child: Text(action!)),
        ],
      ),
    ),
  );
}

String releaseDate(int published) {
  final date = DateTime.fromMillisecondsSinceEpoch(
    published,
    isUtc: true,
  ).add(const Duration(hours: 8));
  return '${date.year}年${date.month}月${date.day}日';
}

String listeningDuration(int seconds) {
  if (seconds == 0) return '0 分钟';
  if (seconds < 60) return '$seconds 秒';
  final minutes = seconds ~/ 60;
  if (minutes < 60) return '$minutes 分钟';
  final hours = minutes ~/ 60;
  return minutes % 60 == 0 ? '$hours 小时' : '$hours 小时 ${minutes % 60} 分钟';
}

/// The desktop dock floats above the viewport. Reserve space only after the
/// final scroll item, so the rest of the list continues behind the controls.
class PageInsets extends InheritedWidget {
  const PageInsets({super.key, required this.dock, required super.child});
  final double dock;
  static double bottom(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<PageInsets>()?.dock ?? 0;
  static double gutter(BuildContext context, [double? width]) {
    final window = MediaQuery.sizeOf(context).width;
    final pad = window >= 840
        ? 32.0
        : window >= 600
        ? 24.0
        : 18.0;
    return pad + (width != null && width > 1120 ? (width - 1120) / 2 : 0);
  }

  static EdgeInsets list(BuildContext context, {double top = 16}) {
    final side = gutter(context);
    return EdgeInsets.fromLTRB(side, top, side, side + bottom(context));
  }

  @override
  bool updateShouldNotify(PageInsets oldWidget) => oldWidget.dock != dock;
}

/// A narrow desktop window keeps its regular gutter. On very wide
/// monitors the extra width stays outside the 1120 dp content column.
class PageColumn extends StatelessWidget {
  const PageColumn({super.key, required this.child, this.top = 0});
  final Widget child;
  final double top;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final side = PageInsets.gutter(context, box.maxWidth);
      return Padding(
        padding: EdgeInsets.fromLTRB(side, top, side, 0),
        child: child,
      );
    },
  );
}

class PageEndSpace extends StatelessWidget {
  const PageEndSpace({super.key});
  @override
  Widget build(BuildContext context) => SliverToBoxAdapter(
    child: SizedBox(
      height: PageInsets.gutter(context) + PageInsets.bottom(context),
    ),
  );
}

class LoadingTracks extends StatelessWidget {
  const LoadingTracks(this.label, {super.key, this.count = 3});
  final String label;
  final int count;
  @override
  Widget build(BuildContext context) => Semantics(
    label: label,
    child: CustomPaint(
      size: Size(double.infinity, 58.0 * count),
      painter: _TrackBlocks(
        Theme.of(context).colorScheme.surfaceContainerHighest,
        count,
      ),
    ),
  );
}

class _TrackBlocks extends CustomPainter {
  const _TrackBlocks(this.color, this.count);
  final Color color;
  final int count;
  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()..color = color;
    final width = size.width - 72;
    void block(double left, double top, double w, double h, double radius) {
      if (w <= 0) return;
      canvas.drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(left, top, w, h),
          Radius.circular(radius),
        ),
        paint,
      );
    }

    for (int i = 0; i < count; i++) {
      final top = 58.0 * i;
      block(10, top + 9, 40, 40, 10);
      block(62, top + 16, width * (.64 - (i % 3) * .09), 11, 6);
      block(62, top + 33, width * .31, 8, 6);
    }
  }

  @override
  bool shouldRepaint(_TrackBlocks old) =>
      old.color != color || old.count != count;
}
