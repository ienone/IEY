import 'package:flutter/physics.dart';
import 'package:flutter/scheduler.dart' show SchedulerPhase;
import 'package:material_ui/material_ui.dart';

/// One reversible Material motion value. Changing the target mid-flight keeps
/// the current position and velocity, including when the window is resized.
class SpringProgress extends SpringValue {
  const SpringProgress({
    super.key,
    required bool active,
    required super.builder,
    super.child,
    super.spring,
    bool rebound = false,
  }) : super(target: active ? 1 : 0, bounded: !rebound);
}

/// Physical transforms (press, tilt, squeeze) keep the short spring rebound.
/// Progress values used as opacities or to show routes stop at the first edge.
class SpringValue extends StatefulWidget {
  const SpringValue({
    super.key,
    required this.target,
    required this.builder,
    this.child,
    this.spring = Springs.expressiveDefaultSpatial,
    this.bounded = false,
  });

  final double target;
  final bool bounded;
  final SpringDescription spring;
  final Widget? child;
  final Widget Function(BuildContext, double, Widget?) builder;

  @override
  State<SpringValue> createState() => _SpringState();
}

class _SpringState extends State<SpringValue>
    with SingleTickerProviderStateMixin {
  late final value = widget.bounded
      ? (AnimationController(vsync: this, value: widget.target)
          ..addListener(_tick))
      : AnimationController.unbounded(vsync: this, value: widget.target);
  bool reduced = false;

  void _tick() {
    if (value.isAnimating && value.value == widget.target) {
      value.stop(canceled: false);
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) value.value = widget.target;
  }

  @override
  void didUpdateWidget(SpringValue old) {
    super.didUpdateWidget(old);
    if (old.target == widget.target) return;
    if (reduced || value.value == widget.target && !value.isAnimating) {
      value.value = widget.target;
    } else {
      value.animateWith(
        SpringSimulation(
          widget.spring,
          value.value,
          widget.target,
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
  static final fastEffects = MotionCurve(Springs.expressiveFastEffects, 175);
  static final effects = MotionCurve(Springs.expressiveDefaultEffects, 240);
  @override
  double transformInternal(double t) =>
      _spring.x(duration.inMilliseconds * t / 1000);
}

/// A zero-duration AnimatedSize can request layout during its own layout pass
/// when the child changes height. Reduced motion needs no size controller.
class ExpandingContent extends StatelessWidget {
  const ExpandingContent({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) => MediaQuery.disableAnimationsOf(context)
      ? child
      : AnimatedSize(
          duration: MotionCurve.spatial.duration,
          curve: MotionCurve.spatial,
          alignment: Alignment.topCenter,
          child: child,
        );
}

/// A Material child can publish disabled or selected during its own build.
/// Only defer those notifications. Pointer feedback should start immediately.
extension ControlMotion on WidgetStatesController {
  void listenForMotion(BuildContext owner, VoidCallback updateParent) {
    addListener(() {
      final binding = WidgetsBinding.instance;
      if (binding.schedulerPhase == SchedulerPhase.persistentCallbacks) {
        binding.addPostFrameCallback((_) {
          if (owner.mounted) updateParent();
        });
      } else if (owner.mounted) {
        updateParent();
      }
    });
  }
}
