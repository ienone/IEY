import 'dart:math' as math;

import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/player.dart';
import '../design/motion.dart';
import '../design/slider_feedback.dart';
import '../design/theme.dart';

/// The selection key resets the gesture even for two occurrences of one song.
class PlaybackSeekBar extends StatefulWidget {
  const PlaybackSeekBar({
    required super.key,
    required this.clock,
    required this.playing,
    required this.onSeek,
    this.expanded = false,
    this.showTimes = true,
    this.inlineLayout,
  });
  final ValueListenable<Clock> clock;
  final bool playing, expanded, showTimes;
  final Widget Function(Widget elapsed, Widget track, Widget total)?
  inlineLayout;
  final Future<void> Function(int)? onSeek;
  @override
  State<PlaybackSeekBar> createState() => _SeekState();
}

class _SeekState extends State<PlaybackSeekBar>
    with SingleTickerProviderStateMixin {
  late final phase = AnimationController(
    vsync: this,
    duration: const Duration(microseconds: 3141593),
  );
  double? preview;
  bool cancelled = false;
  static const _inset = 7.0;
  PointerDownEvent? down;
  double? releasedPosition;
  bool dragging = false;
  bool reduce = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduce = MediaQuery.disableAnimationsOf(context);
    syncMotion();
  }

  @override
  void didUpdateWidget(PlaybackSeekBar oldWidget) {
    super.didUpdateWidget(oldWidget);
    syncMotion();
  }

  void syncMotion() {
    final animate = widget.playing && !dragging && !reduce;
    if (animate && !phase.isAnimating) phase.repeat();
    if (!animate && phase.isAnimating) phase.stop();
  }

  void press(PointerDownEvent event) {
    if (event.buttons != kPrimaryButton || down != null) return;
    down = event;
    releasedPosition = null;
    cancelled = false;
  }

  // The slider's delta starts *after* the drag recognizer accepts the
  // gesture. Use the absolute position so a quick first move isn't lost.
  double position(PointerEvent event, double width) {
    final extent = math.max(1.0, width - 2 * _inset);
    final x = ((event.localPosition.dx - _inset) / extent).clamp(0.0, 1.0);
    return (Directionality.of(context) == TextDirection.rtl ? 1 - x : x) *
        widget.clock.value.duration;
  }

  void move(PointerMoveEvent event, double width) {
    final start = down;
    if (start == null || event.pointer != start.pointer) return;
    if (!dragging) {
      final slop = event.kind == PointerDeviceKind.mouse
          ? kPrecisePointerHitSlop
          : kTouchSlop;
      if ((event.localPosition.dx - start.localPosition.dx).abs() <= slop) {
        return;
      }
      dragging = true;
      syncMotion();
    }
    setState(() => preview = position(event, width));
  }

  void release(PointerEvent event, double width) {
    if (event.pointer != down?.pointer) return;
    down = null;
    cancelled = event is PointerCancelEvent;
    if (dragging || cancelled) {
      releasedPosition = cancelled ? null : position(event, width);
      setState(() {
        dragging = false;
        preview = null;
      });
      syncMotion();
    }
  }

  Future<void> commit(double sliderValue) async {
    if (cancelled || !mounted) return;
    final value = releasedPosition ?? sliderValue;
    releasedPosition = null;
    setState(() => preview = value);
    try {
      await widget.onSeek!(value.round());
    } finally {
      if (mounted && preview == value && down == null) {
        setState(() => preview = null);
      }
    }
  }

  @override
  void dispose() {
    down = null;
    phase.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder(
    valueListenable: widget.clock,
    builder: (context, value, _) {
      final active = widget.onSeek != null && value.duration > 0;
      final current = preview?.round() ?? value.position;
      final t = Theme.of(context);
      final style =
          (widget.expanded ? t.textTheme.bodySmall : t.textTheme.labelMedium)
              ?.copyWith(fontFeatures: const [FontFeature.tabularFigures()]);
      final amplitude = widget.expanded
          ? 4.5
          : widget.showTimes
          ? 2.5
          : 2.0;
      // The indicator portal can outlive its accessibility parent when the
      // decoder toggles seekability. Publish one stable, adjustable node
      // for the track and its local overlay, including during a track change.
      int step(int delta) => (current + delta).clamp(0, value.duration);
      final slider = Semantics(
        container: true,
        excludeSemantics: true,
        slider: true,
        enabled: active,
        label: '播放进度',
        value: timeLabel(current),
        increasedValue: active ? timeLabel(step(5000)) : null,
        decreasedValue: active ? timeLabel(step(-5000)) : null,
        onIncrease: active ? () => widget.onSeek!(step(5000)) : null,
        onDecrease: active ? () => widget.onSeek!(step(-5000)) : null,
        child: Overlay.wrap(
          clipBehavior: Clip.none,
          child: RepaintBoundary(
            child: LayoutBuilder(
              builder: (context, bounds) => Listener(
                onPointerDown: active ? press : null,
                onPointerMove: (event) => move(event, bounds.maxWidth),
                onPointerUp: (event) => release(event, bounds.maxWidth),
                onPointerCancel: (event) => release(event, bounds.maxWidth),
                child: SpringProgress(
                  active: widget.playing,
                  builder: (context, playing, slider) => SpringProgress(
                    active: !dragging,
                    spring: Springs.expressiveFastSpatial,
                    builder: (context, wave, slider) => AnimatedBuilder(
                      animation: phase,
                      builder: (context, child) => SliderTheme(
                        data: SliderTheme.of(context).copyWith(
                          trackHeight: widget.showTimes ? 4 : 3,
                          inactiveTrackColor:
                              (widget.expanded
                                      ? t.colorScheme.onSurface
                                      : t.colorScheme.onSurfaceVariant)
                                  .withValues(
                                    alpha: widget.expanded ? .64 : .65,
                                  ),
                          trackShape: _WaveTrack(
                            phase.value,
                            amplitude * playing * wave,
                          ),
                        ),
                        child: child!,
                      ),
                      child: slider,
                    ),
                    child: slider,
                  ),
                  child: SliderFeedback(
                    height: widget.showTimes ? 44 : 26,
                    child: Slider(
                      padding: const EdgeInsets.symmetric(horizontal: _inset),
                      value: current.clamp(0, value.duration).toDouble(),
                      max: value.duration > 0 ? value.duration.toDouble() : 1,
                      onChangeStart: (_) => cancelled = false,
                      // Compose waits for release on a tap. A drag scrubs live.
                      onChanged: active
                          ? (v) {
                              if (down == null) setState(() => preview = v);
                            }
                          : null,
                      onChangeEnd: active ? commit : null,
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      );
      if (!widget.showTimes) return slider;
      final elapsed = Text(timeLabel(current), style: style);
      final total = Text(timeLabel(value.duration), style: style);
      if (widget.inlineLayout case final layout?) {
        return layout(elapsed, slider, total);
      }
      if (widget.expanded) {
        return Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            SizedBox(height: 48, child: slider),
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [elapsed, total],
            ),
          ],
        );
      }
      return Row(
        children: [
          elapsed,
          Expanded(child: slider),
          total,
        ],
      );
    },
  );
}

// Slider owns keyboard and pointer gestures. Only replace this
// track when Material supplies an interactive wavy slider.
class _WaveTrack extends SliderTrackShape with BaseSliderTrackShape {
  const _WaveTrack(this.phase, this.amplitude);
  final double phase;
  final double amplitude;
  @override
  void paint(
    PaintingContext context,
    Offset offset, {
    required RenderBox parentBox,
    required SliderThemeData sliderTheme,
    required Animation<double> enableAnimation,
    required TextDirection textDirection,
    required Offset thumbCenter,
    Offset? secondaryOffset,
    bool isDiscrete = false,
    bool isEnabled = false,
  }) {
    final rect = getPreferredRect(
      parentBox: parentBox,
      offset: offset,
      sliderTheme: sliderTheme,
      isEnabled: isEnabled,
      isDiscrete: isDiscrete,
    );
    final canvas = context.canvas;
    final rtl = textDirection == TextDirection.rtl;
    final progress = rtl
        ? rect.right - thumbCenter.dx
        : thumbCenter.dx - rect.left;
    canvas.save();
    canvas.translate(rtl ? rect.right : rect.left, thumbCenter.dy);
    if (rtl) canvas.scale(-1, 1);
    final paint = Paint()
      ..strokeWidth = rect.height
      ..strokeCap = StrokeCap.round
      ..style = PaintingStyle.stroke;
    paint.color = isEnabled
        ? sliderTheme.inactiveTrackColor!
        : sliderTheme.disabledInactiveTrackColor!;
    final gap = 6 + rect.height / 2;
    if (progress + gap < rect.width) {
      canvas.drawLine(Offset(progress + gap, 0), Offset(rect.width, 0), paint);
    }
    final end = progress - gap;
    if (end > 0) {
      paint.color = isEnabled
          ? sliderTheme.activeTrackColor!
          : sliderTheme.disabledActiveTrackColor!;
      if (amplitude > .01) {
        const frequency = 1 / 3.8;
        const step = math.pi / (2 * frequency);
        double y(double x) =>
            amplitude * math.sin(frequency * x - phase * math.pi * 2);
        double slope(double x) =>
            amplitude *
            frequency *
            math.cos(frequency * x - phase * math.pi * 2);
        final path = Path()..moveTo(0, y(0));
        for (double x = 0; x < end; x += step) {
          final next = math.min(x + step, end);
          final third = (next - x) / 3;
          path.cubicTo(
            x + third,
            y(x) + third * slope(x),
            next - third,
            y(next) - third * slope(next),
            next,
            y(next),
          );
        }
        canvas.drawPath(path, paint);
      } else {
        canvas.drawLine(Offset.zero, Offset(end, 0), paint);
      }
    }
    canvas.restore();
  }
}
