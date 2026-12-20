import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

/// Only the menu's state layer is inset. Its pointer target stays full width.
class MenuFeedbackShape extends RoundedRectangleBorder {
  const MenuFeedbackShape({
    super.side,
    super.borderRadius = const BorderRadius.all(Radius.circular(12)),
  });

  static const inset = EdgeInsets.symmetric(horizontal: 6, vertical: 2);

  @override
  MenuFeedbackShape copyWith({
    BorderSide? side,
    BorderRadiusGeometry? borderRadius,
  }) => MenuFeedbackShape(
    side: side ?? this.side,
    borderRadius: borderRadius ?? this.borderRadius,
  );

  @override
  Path getOuterPath(Rect rect, {TextDirection? textDirection}) =>
      super.getOuterPath(inset.deflateRect(rect), textDirection: textDirection);
}

/// The desktop Material3 RippleAnimation runs its expansion to completion,
/// even for a very short tap. It waits at full size while the pointer is down.
class PressWave {
  PressWave(TickerProvider vsync, this.origin)
    : progress = AnimationController(
        vsync: vsync,
        duration: const Duration(milliseconds: 375),
        animationBehavior: AnimationBehavior.preserve,
      )..animateTo(_expanded);

  static const _expanded = 225 / 375;
  static const _appeared = 75 / 375;
  final AnimationController progress;
  final Offset? origin;
  bool released = false;

  void release() {
    if (released) return;
    released = true;
    progress.forward();
  }

  void paint(Canvas canvas, Rect area, Color ink, {double? radius}) {
    final t = progress.value;
    final travel = math.min(1.0, t / _expanded);
    final alpha = released
        ? math.min(1.0, (1 - t) / (1 - _expanded))
        : math.min(1.0, t / _appeared);
    final start = area.longestSide * .3;
    final end =
        radius ??
        area.size.bottomRight(Offset.zero).distance * .5 +
            (origin == null ? 0 : 10);
    canvas.drawCircle(
      Offset.lerp(origin ?? area.center, area.center, travel)!,
      start + (end - start) * Curves.fastOutSlowIn.transform(travel),
      Paint()..color = ink.withValues(alpha: .1 * alpha),
    );
  }

  void dispose() => progress.dispose();
}

/// Material components that own their pointer gestures use the same wave
/// as IEY's foreground controls. The Material still supplies the clip.
class IeyRippleFactory extends InteractiveInkFeatureFactory {
  const IeyRippleFactory();

  @override
  InteractiveInkFeature create({
    required MaterialInkController controller,
    required RenderBox referenceBox,
    required Offset position,
    required Color color,
    required TextDirection textDirection,
    bool containedInkWell = false,
    RectCallback? rectCallback,
    BorderRadius? borderRadius,
    ShapeBorder? customBorder,
    double? radius,
    VoidCallback? onRemoved,
  }) => _MaterialRipple(
    controller: controller,
    referenceBox: referenceBox,
    origin: containedInkWell ? position : null,
    color: color,
    direction: textDirection,
    bounds: containedInkWell ? rectCallback : null,
    border: borderRadius,
    customBorder: customBorder,
    radius: radius,
    onRemoved: onRemoved,
  );
}

class _MaterialRipple extends InteractiveInkFeature {
  _MaterialRipple({
    required MaterialInkController controller,
    required super.referenceBox,
    required super.color,
    required Offset? origin,
    required this.direction,
    required this.bounds,
    required this.border,
    required this.radius,
    super.customBorder,
    super.onRemoved,
  }) : wave = PressWave(controller.vsync, origin),
       super(controller: controller) {
    wave.progress
      ..addListener(controller.markNeedsPaint)
      ..addStatusListener((status) {
        if (status == AnimationStatus.completed && wave.progress.value == 1) {
          dispose();
        }
      });
    controller.addInkFeature(this);
  }

  final PressWave wave;
  final RectCallback? bounds;
  final TextDirection direction;
  final BorderRadius? border;
  final double? radius;

  @override
  void confirm() => wave.release();
  @override
  void cancel() => wave.release();
  @override
  void dispose() {
    wave.dispose();
    super.dispose();
  }

  @override
  void paintFeature(Canvas canvas, Matrix4 transform) {
    if (color == Colors.transparent) return;
    final rect = bounds?.call() ?? Offset.zero & referenceBox.size;
    canvas.save();
    canvas.transform(transform.storage);
    if (wave.origin != null) {
      if (customBorder != null) {
        canvas.clipPath(
          customBorder!.getOuterPath(rect, textDirection: direction),
        );
      } else if (border != null) {
        canvas.clipRRect(border!.toRRect(rect));
      } else {
        canvas.clipRect(rect);
      }
    }
    wave.paint(canvas, rect, color, radius: radius);
    canvas.restore();
  }
}
