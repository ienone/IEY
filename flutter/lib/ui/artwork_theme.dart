import 'dart:async';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart' show compute, ValueListenable;
import 'package:material_color_utilities/material_color_utilities.dart' as mcu;
import 'package:material_ui/material_ui.dart';

import '../core/preferences.dart';

const variants = {
  '原调': DynamicSchemeVariant.fidelity,
  '邻近': DynamicSchemeVariant.content,
  '表现': DynamicSchemeVariant.expressive,
  '鲜明': DynamicSchemeVariant.vibrant,
  '柔和': DynamicSchemeVariant.tonalSpot,
  '淡雅': DynamicSchemeVariant.neutral,
  '黑白': DynamicSchemeVariant.monochrome,
  '彩虹': DynamicSchemeVariant.rainbow,
  '果彩': DynamicSchemeVariant.fruitSalad,
};

// ArtworkPalette.kt quantizes 32x32 samples, each averaged from 4x4 pixels.
// Keep this work off the UI thread, especially when opening a row of charts.
Future<List<int>> _sample(ByteData bytes) async {
  final pixels = <int>[];
  for (int y = 0; y < 128; y += 4) {
    for (int x = 0; x < 128; x += 4) {
      var r = 0, g = 0, b = 0, n = 0;
      for (var dy = 0; dy < 4; dy++) {
        for (var dx = 0; dx < 4; dx++) {
          final i = ((y + dy) * 128 + x + dx) * 4;
          if (bytes.getUint8(i + 3) != 255) continue;
          r += bytes.getUint8(i);
          g += bytes.getUint8(i + 1);
          b += bytes.getUint8(i + 2);
          n++;
        }
      }
      if (n == 0) continue;
      int average(int v) => (v + (n ~/ 2)) ~/ n;
      pixels.add(0xff000000 | average(r) << 16 | average(g) << 8 | average(b));
    }
  }
  if (pixels.isEmpty) return [];
  final bins = await mcu.QuantizerCelebi().quantize(pixels, 128);
  return mcu.Score.score(bins.colorToCount, desired: 3);
}

typedef _Settings = ({
  Brightness brightness,
  DynamicSchemeVariant style,
  bool contrast,
});
typedef _Colors = ({ColorScheme scheme, Color accent, List<Color> stops});
Future<ByteData?> _read(Uri uri) async {
  final resolved = ResizeImage(
    NetworkImage(uri.toString()),
    width: 128,
    height: 128,
  ).resolve(ImageConfiguration.empty);
  final frame = Completer<ImageInfo>();
  late final ImageStreamListener listener;
  listener = ImageStreamListener(
    (value, _) {
      resolved.removeListener(listener);
      frame.complete(value);
    },
    onError: (Object error, StackTrace? stack) {
      resolved.removeListener(listener);
      frame.completeError(error, stack);
    },
  );
  resolved.addListener(listener);
  final info = await frame.future;
  try {
    if (info.image.width != 128 || info.image.height != 128) return null;
    return await info.image.toByteData();
  } finally {
    info.dispose();
  }
}

_Colors _resolve((List<int>, _Settings) input) {
  final (seeds, settings) = input;
  final dark = settings.brightness == Brightness.dark;
  final contrast = dark && settings.contrast;
  final scheme = ColorScheme.fromSeed(
    seedColor: Color(seeds.first),
    brightness: settings.brightness,
    dynamicSchemeVariant: settings.style,
    contrastLevel: contrast ? .5 : 0,
  );
  Color tone(Color c, int level) =>
      Color(mcu.TonalPalette.fromHct(mcu.Hct.fromInt(c.toARGB32())).get(level));
  final vivid = settings.style == DynamicSchemeVariant.fidelity;
  return (
    accent: Color(seeds.first),
    scheme: contrast
        ? scheme.copyWith(
            surface: Colors.black,
            surfaceDim: Colors.black,
            surfaceContainerLowest: Colors.black,
            surfaceContainerLow: Colors.black,
          )
        : scheme,
    stops: [
      tone(vivid ? Color(seeds.first) : scheme.primary, dark ? 20 : 92),
      tone(
        vivid && seeds.length > 1 ? Color(seeds[1]) : scheme.tertiary,
        dark ? 19 : 91,
      ),
      tone(
        vivid
            ? Color(seeds.length > 2 ? seeds[2] : seeds.first)
            : scheme.secondary,
        dark ? 12 : 96,
      ),
      tone(scheme.surface, dark ? 5 : 99),
    ],
  );
}

class _Palettes {
  static final samples = <Uri, Future<List<int>>>{};
  static final colors = <(Uri, _Settings, String?), Future<_Colors?>>{};
  static Future<List<int>> sample(Uri source) async {
    final public =
        source.host.endsWith('.music.126.net') &&
        source.path.toLowerCase().endsWith('.jpg') &&
        (!source.hasQuery || RegExp(r'^param=\d+y\d+$').hasMatch(source.query));
    final thumb = public ? source.replace(query: 'param=128y128') : source;
    for (final uri in {thumb, source}) {
      try {
        final data = await _read(uri);
        if (data != null) return await compute(_sample, data);
      } catch (_) {
        continue;
      }
    }
    return const [];
  }

  static Uri? sourceUri(String? cover) {
    final parsed = cover == null ? null : Uri.tryParse(cover);
    if (parsed == null ||
        !parsed.hasAuthority ||
        !['https', 'http'].contains(parsed.scheme)) {
      return null;
    }
    return parsed.replace(scheme: 'https');
  }

  static Future<List<int>> seedsFor(Uri source) {
    if (samples.length >= 48 && !samples.containsKey(source)) {
      samples.remove(samples.keys.first);
    }
    return samples.putIfAbsent(source, () => sample(source));
  }

  static Future<_Colors?>? from(
    BuildContext context,
    String? cover, {
    String? fallback,
  }) {
    final source = sourceUri(cover);
    if (source == null) return null;
    final prefs = context.dependOnInheritedWidgetOfExactType<Prefs>()?.notifier;
    final settings = (
      brightness: Theme.of(context).brightness,
      style: variants[prefs?.get('style')] ?? DynamicSchemeVariant.fidelity,
      contrast: prefs?.get('contrast') == true,
    );
    final key = (source, settings, fallback);
    if (colors.length >= 48 && !colors.containsKey(key)) {
      colors.remove(colors.keys.first);
    }
    return colors.putIfAbsent(key, () async {
      var seeds = await seedsFor(source);
      if (seeds.isEmpty && fallback != null && fallback != cover) {
        final alt = sourceUri(fallback);
        if (alt != null) seeds = await seedsFor(alt);
      }
      return seeds.isEmpty ? null : compute(_resolve, (seeds, settings));
    });
  }
}

/// artRipple uses the first quantized seed directly, without building a theme.
Future<Color?> artworkInkColor(String url) async {
  final source = _Palettes.sourceUri(url);
  if (source == null) return null;
  final seeds = await _Palettes.seedsFor(source);
  return seeds.isEmpty ? null : Color(seeds.first);
}

/// Resolve only the row under the pointer, the active menu or the playing song.
class TrackTone extends StatelessWidget {
  const TrackTone(this.url, {super.key, required this.builder});
  final String? url;
  final Widget Function(ColorScheme palette, Color accent) builder;
  @override
  Widget build(BuildContext context) {
    final future = _Palettes.from(context, url);
    final base = Theme.of(context).colorScheme;
    return FutureBuilder(
      future: future,
      builder: (context, snapshot) {
        final palette = future == null ? null : snapshot.data;
        return builder(
          palette?.scheme ?? base,
          palette?.accent ?? base.primary,
        );
      },
    );
  }
}

class CoverTheme extends StatelessWidget {
  const CoverTheme({
    super.key,
    required this.url,
    required this.child,
    this.surface = false,
    this.fallback,
  });
  final String? url;
  final bool surface;
  final String? fallback;
  final Widget child;
  @override
  Widget build(BuildContext context) {
    final future = _Palettes.from(context, url ?? fallback, fallback: fallback);
    final base = Theme.of(context);
    final reduced = MediaQuery.disableAnimationsOf(context);
    return FutureBuilder(
      future: future,
      builder: (context, snapshot) {
        final scheme = future == null ? null : snapshot.data?.scheme;
        return AnimatedTheme(
          data: scheme == null ? base : base.copyWith(colorScheme: scheme),
          duration: reduced ? Duration.zero : const Duration(milliseconds: 320),
          curve: Curves.easeOutCubic,
          child: surface
              ? Material(
                  color: (scheme ?? base.colorScheme).surface,
                  animationDuration: reduced
                      ? Duration.zero
                      : const Duration(milliseconds: 320),
                  child: child,
                )
              : child,
        );
      },
    );
  }
}

class ArtworkSurface extends StatelessWidget {
  const ArtworkSurface({
    super.key,
    required this.url,
    required this.child,
    this.playing = false,
  });
  final String? url;
  final bool playing;
  final Widget child;
  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final future = _Palettes.from(context, url);
    return FutureBuilder(
      future: future,
      builder: (_, snapshot) {
        final palette = future == null ? null : snapshot.data;
        return Stack(
          fit: StackFit.expand,
          children: [
            ColoredBox(color: scheme.surface),
            if (palette != null)
              RepaintBoundary(
                child: _Mesh(stops: palette.stops, playing: playing),
              ),
            child,
          ],
        );
      },
    );
  }
}

/// Ambient.kt. The mesh has its own repaint boundary and wakes only while
/// music is playing. Palette transitions run on the display clock.
class _Mesh extends StatefulWidget {
  const _Mesh({required this.stops, required this.playing});
  final List<Color> stops;
  final bool playing;
  @override
  State<_Mesh> createState() => _MeshState();
}

class _MeshState extends State<_Mesh>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  static final program = ui.FragmentProgram.fromAsset('shaders/ambient.frag');
  ui.FragmentShader? shader;
  final phase = ValueNotifier<double>(.6);
  late final mix = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 500),
    value: 1,
  );
  late List<Color> from = widget.stops;
  Timer? timer;
  bool reduced = false, visible = true, enabled = true;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    program.then((program) {
      if (!mounted) return;
      setState(() => shader = program.fragmentShader());
      sync();
    });
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    visible =
        state == AppLifecycleState.resumed ||
        state == AppLifecycleState.inactive;
    sync();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    enabled = TickerMode.valuesOf(context).enabled;
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) mix.value = 1;
    sync();
  }

  @override
  void didUpdateWidget(_Mesh old) {
    super.didUpdateWidget(old);
    if (old.stops != widget.stops) {
      from = _lerpStops(from, old.stops, mix.value);
      if (reduced) {
        mix.value = 1;
      } else {
        mix.forward(from: 0);
      }
    }
    sync();
  }

  void sync() {
    if (!widget.playing || reduced || !visible || !enabled || shader == null) {
      timer?.cancel();
      timer = null;
    } else {
      timer ??= Timer.periodic(
        const Duration(milliseconds: 90),
        (_) => phase.value += .17 * .09,
      );
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    timer?.cancel();
    mix.dispose();
    phase.dispose();
    shader?.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final brush = shader;
    if (brush == null) return const SizedBox.expand();
    return CustomPaint(
      painter: _MeshPainter(brush, from, widget.stops, mix, phase),
    );
  }
}

List<Color> _lerpStops(List<Color> start, List<Color> end, double t) {
  if (t >= 1) return end;
  final f = Curves.easeInOutCubic.transform(t);
  return [for (int i = 0; i < 4; i++) Color.lerp(start[i], end[i], f)!];
}

class _MeshPainter extends CustomPainter {
  _MeshPainter(this.shader, this.from, this.to, this.mix, this.phase)
    : super(repaint: Listenable.merge([mix, phase]));
  final ui.FragmentShader shader;
  final List<Color> from, to;
  final Animation<double> mix;
  final ValueListenable<double> phase;
  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty) return;
    shader
      ..setFloat(0, size.width)
      ..setFloat(1, size.height)
      ..setFloat(2, phase.value);
    var offset = 3;
    for (final color in _lerpStops(from, to, mix.value)) {
      shader
        ..setFloat(offset++, color.r)
        ..setFloat(offset++, color.g)
        ..setFloat(offset++, color.b);
    }
    canvas.drawRect(Offset.zero & size, Paint()..shader = shader);
  }

  @override
  bool shouldRepaint(_MeshPainter old) =>
      shader != old.shader || to != old.to || from != old.from;
}
