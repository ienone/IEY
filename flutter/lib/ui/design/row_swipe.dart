import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/gestures.dart';
import 'package:flutter/physics.dart';
import 'package:flutter/semantics.dart' show CustomSemanticsAction;
import 'package:material_ui/material_ui.dart';

import 'color_mix.dart';
import 'motion.dart';

enum _Action {
  remove('从队列移除'),
  next('下一首播放'),
  hide('隐藏'),
  read('标为已读');

  const _Action(this.label);
  final String label;
}

const _idle = Duration(milliseconds: 170);

/// A trackpad scroll can start in one row and continue across several others.
/// Only the first row owns the horizontal gesture, including its momentum.
class RowWheelAxis {
  Duration? _last;
  Object? _owner;

  void route(PointerScrollEvent event, Object id, VoidCallback move) {
    final now = event.timeStamp, delta = event.scrollDelta;
    final last = _last;
    if (last == null || now < last || now - last > _idle) {
      _owner = delta.dx.abs() > delta.dy.abs() * 1.35 ? id : null;
    }
    _last = now;
    if (_owner == id) {
      GestureBinding.instance.pointerSignalResolver.register(
        event,
        (_) => move(),
      );
    } else if (_owner != null) {
      GestureBinding.instance.pointerSignalResolver.register(event, (_) {});
    }
  }
}

class RowSwipe extends StatefulWidget {
  const RowSwipe({
    super.key,
    required this.axis,
    required this.corners,
    this.message = false,
    required this.onStart,
    required this.onEnd,
    required this.child,
  });
  final RowWheelAxis axis;
  final VoidCallback onStart;
  final VoidCallback? onEnd;
  final bool message;
  final BorderRadius corners;
  final Widget child;

  @override
  State<RowSwipe> createState() => _RowSwipeState();
}

class _RowSwipeState extends State<RowSwipe>
    with SingleTickerProviderStateMixin {
  static final _settle = SpringDescription.withDampingRatio(
    mass: 1,
    stiffness: 610,
    ratio: 1,
  );
  static final _reveal = SpringDescription.withDampingRatio(
    mass: 1,
    stiffness: 220,
    ratio: .88,
  );
  final id = Object();
  late final motion = AnimationController.unbounded(vsync: this);
  Timer? wheel;
  bool dragging = false;
  bool get armed => motion.value.abs() >= .40;
  _Action get start => widget.message ? _Action.hide : _Action.remove;
  _Action get end => widget.message ? _Action.read : _Action.next;
  double get direction =>
      Directionality.of(context) == TextDirection.rtl ? -1 : 1;

  void drag(double dx) {
    motion.value = (motion.value + direction * dx / context.size!.width).clamp(
      -1.0,
      widget.onEnd == null ? 0.0 : 1.0,
    );
  }

  Future<void> finish({bool cancel = false}) async {
    dragging = false;
    if (motion.value == 0) return;
    final action = cancel || !armed
        ? null
        : motion.value < 0
        ? start
        : end;
    // A read conversation stays put. Keep the outgoing row just inside the clip
    // so the macOS accessibility node survives until its list removes it.
    final target = action == null || action == _Action.read
        ? 0.0
        : motion.value.sign * .99;
    if (!MediaQuery.disableAnimationsOf(context)) {
      try {
        await motion
            .animateWith(
              SpringSimulation(
                _settle,
                motion.value,
                target,
                0,
                snapToEnd: true,
              ),
            )
            .orCancel;
      } on TickerCanceled {
        return;
      }
    }
    if (!mounted) return;
    motion.value = 0;
    if (action == null) return;
    if (action == start) {
      widget.onStart();
    } else {
      widget.onEnd?.call();
    }
  }

  @override
  void dispose() {
    wheel?.cancel();
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context), sign = direction;
    return Listener(
      onPointerSignal: (event) {
        if (event is! PointerScrollEvent || dragging) return;
        widget.axis.route(event, id, () {
          drag(-event.scrollDelta.dx);
          wheel?.cancel();
          wheel = Timer(_idle, finish);
        });
      },
      child: GestureDetector(
        dragStartBehavior: DragStartBehavior.down,
        onHorizontalDragStart: (_) {
          wheel?.cancel();
          dragging = true;
          motion.stop();
        },
        onHorizontalDragUpdate: (event) => drag(event.delta.dx),
        onHorizontalDragCancel: () {
          if (dragging) finish(cancel: true);
        },
        onHorizontalDragEnd: (_) => finish(),
        child: Semantics(
          container: true,
          explicitChildNodes: true,
          customSemanticsActions: {
            CustomSemanticsAction(label: start.label): widget.onStart,
            CustomSemanticsAction(label: end.label): ?widget.onEnd,
          },
          child: AnimatedBuilder(
            animation: motion,
            child: widget.child,
            builder: (context, child) {
              final offset = motion.value;
              return ClipRRect(
                borderRadius: widget.corners,
                clipBehavior: offset == 0 ? Clip.none : Clip.antiAlias,
                child: SpringProgress(
                  active: armed,
                  spring: _reveal,
                  child: FractionalTranslation(
                    translation: Offset(sign * offset, 0),
                    child: child,
                  ),
                  builder: (_, progress, row) => CustomPaint(
                    painter: offset == 0
                        ? null
                        : _SwipePill(
                            action: offset < 0 ? start : end,
                            offset: offset * sign,
                            colors: colors,
                            tint: progress,
                            direction: sign,
                            reduced: reduced,
                          ),
                    child: row,
                  ),
                ),
              );
            },
          ),
        ),
      ),
    );
  }
}

/// RowSwipe.kt draws a five-pixel gap and a full-size icon revealed by a pill.
/// The lid, arrow, eyelid and check marks move as the action crosses 40%.
class _SwipePill extends CustomPainter {
  const _SwipePill({
    required this.action,
    required this.offset,
    required this.colors,
    required this.tint,
    required this.direction,
    required this.reduced,
  });
  final _Action action;
  final double offset, tint, direction;
  final ColorScheme colors;
  final bool reduced;
  @override
  void paint(Canvas canvas, Size size) {
    final width = size.width * offset.abs() - 5;
    if (width <= 0) return;
    final (accent, ink) = switch (action) {
      _Action.remove => (colors.error, colors.onError),
      _Action.hide => (colors.tertiary, colors.onTertiary),
      _ => (colors.primary, colors.onPrimary),
    };
    final background = mixColor(accent, colors.surface, .16 * (1 - tint));
    final left = offset > 0 ? 0.0 : size.width - width;
    final pill = RRect.fromRectAndRadius(
      Rect.fromLTWH(left, 0, width, size.height),
      Radius.circular(math.min(size.height, width) / 2),
    );
    canvas.drawRRect(pill, Paint()..color = background);
    canvas.save();
    if (width < size.height) canvas.clipRRect(pill);
    final center = math.max(width, size.height) / 2;
    canvas.translate(
      offset > 0 ? center : size.width - center,
      size.height / 2,
    );
    final lift = reduced ? 0.0 : 4 * tint * (1 - tint);
    final pen = Paint()
      ..style = PaintingStyle.stroke
      ..strokeJoin = StrokeJoin.round
      ..strokeCap = StrokeCap.round
      ..color = ink
      ..strokeWidth = 2;
    void line(
      double x,
      double y,
      double endX,
      double endY, [
      double weight = 2,
    ]) {
      canvas.drawLine(
        Offset(x, y),
        Offset(endX, endY),
        pen..strokeWidth = weight,
      );
    }

    switch (action) {
      case _Action.remove:
        canvas.save();
        canvas.translate(0, 2 * lift);
        canvas.drawRRect(
          RRect.fromRectAndRadius(
            const Rect.fromLTWH(-6, -4, 12, 13),
            const Radius.circular(2),
          ),
          pen,
        );
        line(-2, -1, -2, 5, 1.7);
        line(2, -1, 2, 5, 1.7);
        canvas.restore();
        canvas.translate(0, -7 - 4 * lift);
        canvas.rotate(-16 * lift * math.pi / 180);
        line(-8, 0, 8, 0);
        line(-2.5, -2, 2.5, -2);
      case _Action.next:
        canvas.scale(direction, 1);
        final x = -5 * lift;
        canvas.drawPath(
          Path()
            ..moveTo(x - 7, -7)
            ..lineTo(x + 3, 0)
            ..lineTo(x - 7, 7)
            ..close(),
          pen..strokeWidth = 2.3,
        );
        line(7 + 2 * lift, -7, 7 + 2 * lift, 7, 2.5);
      case _Action.hide:
        final h = 9 - 4 * lift;
        canvas.drawPath(
          Path()
            ..moveTo(-10, 0)
            ..cubicTo(-5, -h, 5, -h, 10, 0)
            ..cubicTo(5, h, -5, h, -10, 0)
            ..close(),
          pen,
        );
        canvas.drawCircle(Offset.zero, 2.8, Paint()..color = ink);
        pen.color = background;
        line(-8, -8, 8, 8, 5.5);
        pen.color = ink;
        line(-8, -8, 8, 8);
      case _Action.read:
        void check(double x) {
          line(x - 4, 1, x, 5, 2.2);
          line(x, 5, x + 9, -5, 2.2);
        }
        check(-6 - lift);
        check(1 + lift);
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_SwipePill old) =>
      old.offset != offset ||
      old.tint != tint ||
      old.action != action ||
      old.colors != colors ||
      old.direction != direction ||
      old.reduced != reduced;
}
