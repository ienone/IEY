import 'package:material_ui/material_ui.dart';

import '../core/account.dart';

ThemeData ieyTheme(
  Brightness brightness, {
  int seed = 0xff388563,
  DynamicSchemeVariant variant = DynamicSchemeVariant.fidelity,
  bool contrast = false,
}) {
  final colors = ColorScheme.fromSeed(
    seedColor: Color(seed),
    dynamicSchemeVariant: variant,
    contrastLevel: contrast && brightness == Brightness.dark ? 0.8 : 0.0,
    brightness: brightness,
  );
  final typography = Typography.material2025(
    platform: TargetPlatform.macOS,
    colorScheme: colors,
  );
  final base = ThemeData(colorScheme: colors, typography: typography);
  final type = base.textTheme;
  return base.copyWith(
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
    iconButtonTheme: const IconButtonThemeData(
      variant: StyleVariant.material3Expressive,
    ),
    filledButtonTheme: const FilledButtonThemeData(
      variant: StyleVariant.material3Expressive,
    ),
    tooltipTheme: const TooltipThemeData(
      waitDuration: Duration(milliseconds: 450),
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
    this.placeholder,
  });
  final int? playlistId, decodePixels;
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
    ) => frame == null ? fallback : child;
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
                gaplessPlayback: true,
                errorBuilder: (_, _, _) => thumb == src
                    ? recover(fallback)
                    : Image.network(
                        src.toString(),
                        fit: BoxFit.cover,
                        cacheWidth: pixels,
                        frameBuilder: frame,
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

class ArtworkSurface extends StatefulWidget {
  const ArtworkSurface({super.key, required this.url, required this.child});
  final String? url;
  final Widget child;
  @override
  State<ArtworkSurface> createState() => _ArtworkSurfaceState();
}

class _ArtworkSurfaceState extends State<ArtworkSurface> {
  static final colors = <String, Future<ColorScheme?>>{};
  static Future<ColorScheme?>? palette(BuildContext context, String? cover) {
    final uri = Uri.tryParse(cover ?? '');
    if (uri == null ||
        !uri.hasAuthority ||
        !['https', 'http'].contains(uri.scheme)) {
      return null;
    }
    final url = uri
        .replace(
          scheme: 'https',
          queryParameters: {...uri.queryParameters, 'param': '96y96'},
        )
        .toString();
    final brightness = Theme.of(context).brightness;
    final key = '$url/$brightness';
    if (colors.length >= 20 && !colors.containsKey(key)) {
      colors.remove(colors.keys.first);
    }
    return colors.putIfAbsent(key, () async {
      try {
        return await ColorScheme.fromImageProvider(
          provider: ResizeImage(NetworkImage(url), width: 96),
          brightness: brightness,
        );
      } catch (_) {
        colors.remove(key);
        return null;
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final scheme = palette(context, widget.url);
    final base = Theme.of(context).colorScheme;
    return FutureBuilder(
      future: scheme,
      builder: (context, snapshot) {
        final c = scheme == null ? null : snapshot.data;
        return AnimatedContainer(
          duration: MediaQuery.disableAnimationsOf(context)
              ? Duration.zero
              : const Duration(milliseconds: 420),
          decoration: BoxDecoration(
            gradient: LinearGradient(
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
              colors: [
                Color.alphaBlend(
                  (c?.primary ?? base.primary).withValues(
                    alpha: c == null ? 0 : .12,
                  ),
                  base.surface,
                ),
                base.surface,
                Color.alphaBlend(
                  (c?.tertiary ?? base.tertiary).withValues(
                    alpha: c == null ? 0 : .08,
                  ),
                  base.surface,
                ),
              ],
            ),
          ),
          child: widget.child,
        );
      },
    );
  }
}

class CoverTheme extends StatelessWidget {
  const CoverTheme({super.key, required this.url, required this.child});
  final String? url;
  final Widget child;
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: _ArtworkSurfaceState.palette(context, url),
    builder: (context, snap) {
      final t = Theme.of(context);
      return Theme(
        data: snap.data == null ? t : t.copyWith(colorScheme: snap.data),
        child: child,
      );
    },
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
        : 16.0;
    return pad + (width != null && width > 1120 ? (width - 1120) / 2 : 0);
  }

  static EdgeInsets list(BuildContext context, {double top = 16}) {
    final side = gutter(context);
    return EdgeInsets.fromLTRB(side, top, side, side + bottom(context));
  }

  @override
  bool updateShouldNotify(PageInsets oldWidget) => oldWidget.dock != dock;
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
