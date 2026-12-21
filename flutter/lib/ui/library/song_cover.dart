import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/theme.dart';

class SongCover extends StatefulWidget {
  const SongCover(
    this.cover, {
    super.key,
    required this.size,
    this.current = false,
    this.playing = false,
    this.pauseOnTap = true,
    this.preview,
    this.signal = false,
    this.onTap,
    this.label,
  });
  final String? cover;
  final double size;
  final bool current, playing, pauseOnTap, signal;
  final bool? preview;
  final VoidCallback? onTap;
  final String? label;
  @override
  State<SongCover> createState() => _CoverState();
}

class _CoverState extends State<SongCover> {
  static final square = MaterialShapeBorder(shape: MaterialShapes.square);
  static final playing = MaterialShapeBorder(
    shape: MaterialShapes.cookie7Sided,
  );
  bool hover = false;
  @override
  Widget build(BuildContext context) {
    final preview = widget.preview ?? hover;
    return SpringProgress(
      active: widget.current,
      spring: Springs.expressiveFastSpatial,
      child: Stack(
        children: [
          Artwork(widget.cover, size: widget.size, radius: 0),
          if (preview)
            Positioned.fill(
              child: ColoredBox(
                color: Colors.black.withValues(alpha: .55),
                child: Center(
                  child: Icon(
                    widget.playing && widget.pauseOnTap
                        ? Glyph.pause
                        : Glyph.play,
                    color: Colors.white,
                    size: 23,
                  ),
                ),
              ),
            ),
        ],
      ),
      builder: (context, t, artwork) {
        final shape = OutlinedBorder.lerp(square, playing, t)!;
        final child = SizedBox.square(
          dimension: widget.size,
          child: Stack(
            alignment: Alignment.bottomRight,
            children: [
              ClipPath(
                clipper: ShapeBorderClipper(shape: shape),
                child: artwork,
              ),
              if (!preview && widget.current && widget.signal)
                TrackSignal(playing: widget.playing),
            ],
          ),
        );
        if (widget.preview != null && widget.onTap == null) return child;
        return MouseRegion(
          onEnter: (_) => setState(() => hover = true),
          onExit: (_) => setState(() => hover = false),
          child: widget.onTap == null
              ? child
              : Semantics(
                  button: true,
                  label: widget.label,
                  child: IeyInk(
                    onTap: widget.onTap,
                    customBorder: shape,
                    child: child,
                  ),
                ),
        );
      },
    );
  }
}

class TrackSignal extends StatefulWidget {
  const TrackSignal({super.key, required this.playing});
  final bool playing;
  @override
  State<TrackSignal> createState() => _SignalState();
}

class _SignalState extends State<TrackSignal>
    with SingleTickerProviderStateMixin {
  late final phase = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1571),
  );
  @override
  void dispose() {
    phase.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final active =
        widget.playing &&
        !MediaQuery.disableAnimationsOf(context) &&
        TickerMode.valuesOf(context).enabled;
    if (active && !phase.isAnimating) {
      phase.repeat();
    }
    if (!active && phase.isAnimating) {
      phase.stop();
    }
    final c = Theme.of(context).colorScheme;
    return Semantics(
      label: widget.playing ? '正在播放' : '已暂停',
      child: RepaintBoundary(
        child: CustomPaint(
          size: const Size.square(18),
          painter: _SignalBars(phase, widget.playing, c.primary, c.onPrimary),
        ),
      ),
    );
  }
}

class _SignalBars extends CustomPainter {
  _SignalBars(this.phase, this.playing, this.fill, this.ink)
    : super(repaint: phase);
  final Animation<double> phase;
  final bool playing;
  final Color fill, ink;
  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()..color = fill;
    canvas.drawCircle(const Offset(9, 9), 9, paint);
    paint
      ..color = ink
      ..strokeCap = StrokeCap.round
      ..strokeWidth = 2;
    for (int i = 0; i < 4; i++) {
      final half =
          12 *
          (playing
              ? .25 + .15 * math.sin(phase.value * 2 * math.pi + i * 1.8)
              : .07);
      final x = 3 + 12 * (.14 + i * .24);
      canvas.drawLine(Offset(x, 9 - half), Offset(x, 9 + half), paint);
    }
  }

  @override
  bool shouldRepaint(_SignalBars old) =>
      old.playing != playing || fill != old.fill || ink != old.ink;
}
