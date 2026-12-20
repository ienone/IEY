import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:material_ui/material_ui.dart';

import '../../core/lyrics.dart';
import '../../core/player.dart';

// Interpolate only the active cue, bounded by the next engine sample.
// A seek, pause or application deactivation supersedes the pending frame.
class TimedLyric extends StatefulWidget {
  const TimedLyric({
    super.key,
    required this.cue,
    required this.player,
    required this.offset,
    required this.style,
    required this.align,
    required this.accent,
    required this.scale,
  });
  final LyricCue cue;
  final Player player;
  final int offset;
  final TextStyle style;
  final TextAlign align;
  final Color accent;
  final double scale;
  @override
  State<TimedLyric> createState() => _TimedLyricState();
}

class _TimedLyricState extends State<TimedLyric>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  late final time = AnimationController.unbounded(vsync: this);
  bool smooth = false;
  late int end;
  void sync() {
    final start = widget.player.clock.value.position + widget.offset;
    time.value = start.toDouble();
    if (!smooth ||
        !widget.player.playing ||
        start >= end ||
        WidgetsBinding.instance.lifecycleState != AppLifecycleState.resumed) {
      return;
    }
    final duration = math.min(250, end - start);
    time.animateTo(
      (start + duration).toDouble(),
      duration: Duration(milliseconds: duration),
    );
  }

  void reset() {
    final cue = widget.cue;
    end = cue.gap != null
        ? cue.start + cue.duration
        : cue.words.map((w) => (w[0] as int) + (w[1] as int)).reduce(math.max);
  }

  @override
  void initState() {
    super.initState();
    reset();
    WidgetsBinding.instance.addObserver(this);
    widget.player.clock.addListener(sync);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    smooth =
        !MediaQuery.disableAnimationsOf(context) &&
        TickerMode.valuesOf(context).enabled;
    sync();
  }

  @override
  void didUpdateWidget(TimedLyric old) {
    super.didUpdateWidget(old);
    if (widget.cue != old.cue) reset();
    sync();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) => sync();
  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    widget.player.clock.removeListener(sync);
    time.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final cue = widget.cue;
    if (cue.gap != null) {
      return GapDots(
        cue: cue,
        scale: widget.scale,
        align: widget.align,
        ink: widget.style.color!,
        accent: widget.accent,
        time: time,
      );
    }
    final style = DefaultTextStyle.of(context).style.merge(widget.style);
    final direction = Directionality.of(context);
    final scaler = MediaQuery.textScalerOf(context);
    return RepaintBoundary(
      child: CustomPaint(
        foregroundPainter: _WordPaint(
          cue,
          time,
          widget.accent,
          style,
          widget.align,
          direction,
          scaler,
          !smooth,
        ),
        child: Text(cue.text, textAlign: widget.align, style: style),
      ),
    );
  }
}

class _WordPaint extends CustomPainter {
  _WordPaint(
    this.cue,
    this.time,
    this.accent,
    this.style,
    this.align,
    this.direction,
    this.scaler,
    this.reduced,
  ) : super(repaint: time);
  final LyricCue cue;
  final Animation<double> time;
  final Color accent;
  final TextStyle style;
  final TextAlign align;
  final TextDirection direction;
  final TextScaler scaler;
  final bool reduced;
  TextPainter? paragraph;
  final runs =
      <({int start, int duration, List<ui.TextBox> boxes, double width})>[];
  final mask = Path();

  void measure(double width) {
    paragraph?.dispose();
    final painter = TextPainter(
      text: TextSpan(
        text: cue.text,
        style: style.copyWith(color: accent),
      ),
      textAlign: align,
      textDirection: direction,
      textScaler: scaler,
    )..layout(minWidth: width, maxWidth: width);
    paragraph = painter;
    runs.clear();
    var start = 0;
    for (final word in cue.words) {
      final end = start + (word[2] as String).length;
      final boxes = painter.getBoxesForSelection(
        TextSelection(baseOffset: start, extentOffset: end),
        boxHeightStyle: ui.BoxHeightStyle.max,
      );
      runs.add((
        start: word[0] as int,
        duration: word[1] as int,
        boxes: boxes,
        width: boxes.fold<double>(0, (sum, b) => sum + b.right - b.left),
      ));
      start = end;
    }
  }

  @override
  void paint(Canvas canvas, Size size) {
    if (paragraph?.width != size.width) measure(size.width);
    mask.reset();
    for (final run in runs) {
      final ms = time.value - run.start;
      if (ms < 0) continue;
      var remaining =
          run.width *
          (reduced || run.duration == 0
              ? 1.0
              : math.min(1.0, ms / run.duration));
      for (final box in run.boxes) {
        if (remaining <= 0) break;
        final width = math.min(remaining, box.right - box.left);
        final left = box.direction == TextDirection.rtl
            ? box.right - width
            : box.left;
        mask.addRect(Rect.fromLTRB(left, box.top, left + width, box.bottom));
        remaining -= width;
      }
    }
    canvas.save();
    canvas.clipPath(mask);
    paragraph!.paint(canvas, Offset.zero);
    canvas.restore();
  }

  @override
  bool shouldRepaint(_WordPaint old) => true;

  @override
  void removeListener(VoidCallback listener) {
    super.removeListener(listener);
    paragraph?.dispose();
    paragraph = null;
  }
}

class GapDots extends StatelessWidget {
  const GapDots({
    super.key,
    required this.cue,
    required this.scale,
    required this.ink,
    required this.align,
    required this.accent,
    this.time,
  });
  final LyricCue cue;
  final double scale;
  final Color ink, accent;
  final TextAlign align;
  final Animation<double>? time;
  @override
  Widget build(BuildContext context) => Semantics(
    label: cue.gap,
    child: RepaintBoundary(
      child: CustomPaint(
        size: Size(double.infinity, 24 * scale),
        painter: _Dots(this),
      ),
    ),
  );
}

class _Dots extends CustomPainter {
  _Dots(this.dots) : super(repaint: dots.time);
  final GapDots dots;
  @override
  void paint(Canvas canvas, Size size) {
    final radius = 4 * dots.scale;
    final step = radius * 3.5;
    final middle = switch (dots.align) {
      TextAlign.left => step + radius,
      TextAlign.right => size.width - step - radius,
      _ => size.width / 2,
    };
    final elapsed = dots.time == null
        ? -1.0
        : (dots.time!.value - dots.cue.start) / dots.cue.duration;
    final pen = Paint();
    for (int i = 0; i < 3; i++) {
      final light = elapsed < 0
          ? 0.0
          : (1 + (elapsed * 3 - i) * 3).clamp(0.0, 1.0);
      pen.color = Color.lerp(dots.ink, dots.accent, light)!;
      canvas.drawCircle(
        Offset(middle + (i - 1) * step, size.height / 2),
        radius,
        pen,
      );
    }
  }

  @override
  bool shouldRepaint(_Dots old) => true;
}
