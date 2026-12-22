import 'dart:async';
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart'
    show compute, listEquals, ValueListenable;
import 'package:material_color_utilities/material_color_utilities.dart' as mcu;
import 'package:material_ui/material_ui.dart';

import '../../core/artwork.dart';
import '../../core/cached_request.dart';
import '../../core/cover_cache.dart';
import '../../core/preferences.dart';
import '../shell/page_deck.dart' show ArtworkPageSurface;
import 'color_mix.dart';
import 'cover_image.dart';
import 'iey_menu.dart' show ieyMenuTheme;
import 'palette.dart';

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
  PaletteStyle style,
  bool contrast,
});
typedef PhotoColors = ({Color seed, Color panel, Color toolbar});
typedef _Colors = ({
  ColorScheme scheme,
  Color accent,
  List<Color> stops,
  PhotoColors photo,
});
Future<ByteData?> _read(Uri uri, CoverCache? disk) async {
  final resolved = ResizeImage(
    coverImage(uri, disk),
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
  final palette = IeyPalette(
    seeds.first,
    settings.style,
    settings.brightness,
    second: seeds.length > 1 ? seeds[1] : null,
    contrast: settings.contrast,
  );
  // ArtistPage.kt / ListenerPage.kt use the actual tonal palettes, including
  // in high-contrast mode where the page surface itself is pure black.
  final roles = palette.roles;
  final panel = Color(roles.primaryPalette.tone(roles.isDark ? 19 : 92));
  final neutral = Color(roles.neutralPalette.tone(roles.isDark ? 10 : 94));
  return (
    accent: Color(seeds.first),
    scheme: palette.scheme,
    stops: palette.stops(third: seeds.length > 2 ? seeds[2] : null),
    photo: (
      seed: Color(roles.primaryPalette.tone(55)),
      panel: panel,
      toolbar: mixColor(neutral, panel, .60),
    ),
  );
}

class _Palettes {
  static final samples = RequestCache<Uri, List<int>>(48);
  static final colors = RequestCache<(Uri, _Settings, String?), _Colors?>(48);
  static Future<List<int>> sample(Uri source, CoverCache? disk) async {
    final public = CoverCache.accepts(source);
    final thumb = public ? source.replace(query: 'param=128y128') : source;
    for (final uri in {thumb, source}) {
      try {
        final data = await _read(uri, disk);
        if (data == null) continue;
        final seeds = await compute(_sample, data);
        if (seeds.isNotEmpty) return seeds;
      } catch (_) {
        continue;
      }
    }
    return const [];
  }

  static Future<List<int>> seedsFor(Uri source, [CoverCache? disk]) {
    return samples.read(
      source,
      () => sample(source, disk),
      keep: (seeds) => seeds.isNotEmpty,
    );
  }

  static Widget themed(
    BuildContext context,
    String? cover, {
    required Widget Function(BuildContext, _Colors?) builder,
    String? fallback,
    bool photo = false,
    bool cachedOnly = false,
  }) {
    final disk = photo ? null : CoverScope.of(context);
    final uri = artworkSource(cover);
    final source = cachedOnly && !samples.contains(uri) ? null : uri;
    final prefs = context.dependOnInheritedWidgetOfExactType<Prefs>()?.notifier;
    final settings = (
      brightness: Theme.of(context).brightness,
      style: prefs?.paletteStyle ?? PaletteStyle.cmf,
      contrast: prefs?[PreferenceFlag.contrast] == true,
    );
    return ArtworkBuilder<_Colors?>(
      source: (source, settings, fallback, disk),
      builder: builder,
      load: () {
        if (source == null) return null;
        var primary = false;
        return colors.read((source, settings, fallback), () async {
          var seeds = await seedsFor(source, disk);
          primary = seeds.isNotEmpty;
          if (seeds.isEmpty && fallback != null && fallback != cover) {
            final alt = artworkSource(fallback);
            if (alt != null) seeds = await seedsFor(alt, disk);
          }
          return seeds.isEmpty ? null : compute(_resolve, (seeds, settings));
        }, keep: (value) => primary && value != null);
      },
    );
  }
}

Widget artworkSamples(
  String? cover,
  Widget Function(BuildContext, List<int>?) builder,
) => ArtworkBuilder<List<int>>(
  source: cover,
  load: () => _seeds(cover),
  builder: builder,
);

Future<List<int>>? _seeds(String? cover) {
  final source = artworkSource(cover);
  return source == null ? null : _Palettes.seedsFor(source);
}

/// artRipple uses the first quantized seed directly, without building a theme.
Future<Color?> artworkInkColor(String url) async {
  final seeds = await _seeds(url);
  return seeds == null || seeds.isEmpty ? null : Color(seeds.first);
}

/// Resolve only the row under the pointer, the active menu or the playing song.
class TrackTone extends StatelessWidget {
  const TrackTone(
    this.url, {
    super.key,
    required this.builder,
    this.cachedOnly = false,
  });

  // PlayerState.artworkPalette reads existing samples and otherwise uses the app palette.
  final bool cachedOnly;
  final String? url;
  final Widget Function(ColorScheme palette, Color accent) builder;
  @override
  Widget build(BuildContext context) {
    final base = Theme.of(context).colorScheme;
    return _Palettes.themed(
      context,
      url,
      cachedOnly: cachedOnly,
      builder: (context, palette) {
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
    required Widget this.child,
    this.surface = false,
    this.fallback,
  }) : photoBuilder = null;

  // An artist page uses the picture as its surface theme. A profile takes
  // only the toolbar and the edge of the photo from it.
  const CoverTheme.photo({
    super.key,
    required this.url,
    required this.photoBuilder,
    this.surface = false,
  }) : child = null,
       fallback = null;

  final String? url;
  final bool surface;
  final String? fallback;
  final Widget? child;
  final Widget Function(BuildContext, PhotoColors?)? photoBuilder;
  @override
  Widget build(BuildContext context) {
    final base = Theme.of(context);
    final reduced = MediaQuery.disableAnimationsOf(context);
    return _Palettes.themed(
      context,
      url ?? fallback,
      fallback: fallback,
      photo: photoBuilder != null,
      builder: (context, colors) {
        final scheme = colors?.scheme;
        final content =
            child ??
            Builder(
              builder: (context) => photoBuilder!(context, colors?.photo),
            );
        if (photoBuilder != null && !surface) return content;
        return AnimatedTheme(
          data: scheme == null
              ? base
              : base.copyWith(
                  colorScheme: scheme,
                  menuTheme: ieyMenuTheme(scheme),
                  textTheme: base.textTheme.apply(
                    bodyColor: scheme.onSurface,
                    displayColor: scheme.onSurface,
                  ),
                  iconTheme: base.iconTheme.copyWith(color: scheme.onSurface),
                ),
          duration: reduced ? Duration.zero : const Duration(milliseconds: 320),
          curve: Curves.easeOutCubic,
          child: surface ? ArtworkPageSurface(child: content) : content,
        );
      },
    );
  }
}

List<Color> _baseStops(BuildContext context) {
  final prefs = Prefs.of(context);
  final preset = prefs.appPalette;
  return IeyPalette(
    prefs.themeSeed,
    prefs.paletteStyle,
    Theme.of(context).brightness,
    second: preset?.second,
  ).stops(third: preset?.third);
}

/// Shell.kt places a single layer behind the rail, toolbar and content. It
/// uses the selected theme even while a different song or artist is showing.
class WorkspaceFlow extends StatelessWidget {
  const WorkspaceFlow({
    super.key,
    required this.enabled,
    required this.moving,
    required this.child,
  });
  final bool enabled, moving;
  final Widget child;

  @override
  Widget build(BuildContext context) => Stack(
    fit: StackFit.expand,
    children: [
      if (enabled)
        IgnorePointer(
          child: RepaintBoundary(
            child: _Mesh(stops: _baseStops(context), playing: moving),
          ),
        ),
      child,
    ],
  );
}

/// PlayerState.playbackPalette uses the selected theme until the cover has
/// actually been sampled. PureTheme uses a solid surface.
class ArtworkSurface extends StatelessWidget {
  const ArtworkSurface({super.key, required this.url, required this.playing});
  final String? url;
  final bool playing;

  @override
  Widget build(BuildContext context) {
    final surface = Theme.of(context).colorScheme.surface;
    if (Prefs.of(context).ambient == AmbientMode.off) {
      return ColoredBox(color: surface);
    }
    return _Palettes.themed(
      context,
      url,
      builder: (context, colors) {
        return ColoredBox(
          color: surface,
          child: RepaintBoundary(
            child: _Mesh(
              stops: colors?.stops ?? _baseStops(context),
              playing: playing,
            ),
          ),
        );
      },
    );
  }
}

/// Ambient.kt. Only the mesh repaints between palette transitions.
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
    if (!listEquals(old.stops, widget.stops)) {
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
  return [for (int i = 0; i < 4; i++) mixColor(start[i], end[i], f)];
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
