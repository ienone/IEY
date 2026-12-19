import 'package:flutter/physics.dart';
import 'package:material_ui/material_ui.dart';

/// One reversible Material motion value. Changing the target mid-flight keeps
/// the current position and velocity, including when the window is resized.
class SpringProgress extends StatefulWidget {
  const SpringProgress({
    super.key,
    required this.active,
    required this.builder,
    this.child,
    this.spring = Springs.expressiveDefaultSpatial,
  });

  final bool active;
  final SpringDescription spring;
  final Widget? child;
  final Widget Function(BuildContext, double, Widget?) builder;

  @override
  State<SpringProgress> createState() => _SpringProgressState();
}

class _SpringProgressState extends State<SpringProgress>
    with SingleTickerProviderStateMixin {
  double get target => widget.active ? 1 : 0;
  late final AnimationController value =
      AnimationController(vsync: this, value: target)..addListener(() {
        if (value.isAnimating && value.value == target) {
          value.stop(canceled: false);
        }
      });
  bool reduced = false;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) value.value = target;
  }

  @override
  void didUpdateWidget(SpringProgress old) {
    super.didUpdateWidget(old);
    if (old.active == widget.active) return;
    if (reduced || value.value == target) {
      value.value = target;
    } else {
      value.animateWith(
        SpringSimulation(
          widget.spring,
          value.value,
          target,
          value.velocity,
          snapToEnd: true,
        ),
      );
    }
  }

  @override
  void dispose() {
    value.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AnimatedBuilder(
    animation: value,
    child: widget.child,
    builder: (context, child) => widget.builder(context, value.value, child),
  );
}

/// Normalized Material spring for APIs such as ScrollController.animateTo
/// which accept a curve and duration instead of a simulation.
class MotionCurve extends Curve {
  MotionCurve(SpringDescription spring, int milliseconds)
    : _spring = SpringSimulation(spring, 0, 1, 0),
      duration = Duration(milliseconds: milliseconds);
  final SpringSimulation _spring;
  final Duration duration;
  static final fast = MotionCurve(Springs.expressiveFastSpatial, 360);
  static final spatial = MotionCurve(Springs.expressiveDefaultSpatial, 520);
  static final slow = MotionCurve(Springs.expressiveSlowSpatial, 640);
  static final effects = MotionCurve(Springs.expressiveDefaultEffects, 240);
  @override
  double transformInternal(double t) =>
      _spring.x(duration.inMilliseconds * t / 1000);
}
