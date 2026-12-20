import 'package:flutter/rendering.dart' show RenderAbstractViewport;
import 'package:material_ui/material_ui.dart';

import 'color_mix.dart';

// ScrollingBars.kt uses smoothstep for both the first item's scroll fraction
// and the shorter interval in which the title becomes visible.
double scrollEase(double fraction) {
  final t = fraction.clamp(0.0, 1.0);
  return t * t * (3 - 2 * t);
}

Color scrollTint(ColorScheme colors, [double amount = .25]) =>
    mixColor(colors.surfaceContainer, colors.secondaryContainer, amount);

class ArrivingTitle extends StatelessWidget {
  const ArrivingTitle(this.progress, {super.key, required this.child});
  final double progress;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    if (progress == 0) return const SizedBox.shrink();
    if (progress == 1) return child;
    return Opacity(
      opacity: progress,
      child: Transform.translate(
        offset: Offset(
          0,
          MediaQuery.disableAnimationsOf(context) ? 0 : 10 * (1 - progress),
        ),
        child: child,
      ),
    );
  }
}

/// The first item lives in a SliverToBoxAdapter, so its measured height is
/// available even far down the list. Metrics changes also cover a restored
/// PageStorage offset and a resize while the title is partly visible.
class HeaderProgress extends ValueNotifier<double> {
  HeaderProgress(this.controller, {double distance = 0})
    : _height = distance,
      super(0) {
    controller.addListener(_sync);
  }

  final ScrollController controller;
  final first = GlobalKey();

  double _height;

  void measure(RenderBox box) {
    _height = box.size.height;
  }

  double progress(double offset) =>
      _height == 0 ? 0 : scrollEase(offset / _height);

  void _sync() {
    if (controller.hasClients) value = progress(controller.offset);
  }

  void _onLayout() {
    final box = first.currentContext?.findRenderObject();
    if (box is RenderBox && box.hasSize) measure(box);
    _sync();
  }

  Widget track(Widget child) => NotificationListener<ScrollMetricsNotification>(
    onNotification: (notification) {
      if (notification.depth == 0) _onLayout();
      return false;
    },
    child: child,
  );

  @override
  void dispose() {
    controller.removeListener(_sync);
    super.dispose();
  }
}

/// DockedImage in ScrollingBars.kt. Use viewport coordinates so navigation
/// transforms and the window position do not affect the crossing point.
class DockProgress extends HeaderProgress {
  DockProgress(super.controller, {required this.overlay});
  final bool overlay;
  static const bar = 56.0;
  static const slot = 34.0;
  static const slotTop = (bar - slot) / 2;
  static const crossing = slotTop + slot * 1.35;
  double _top = 0;

  @override
  void measure(RenderBox box) {
    super.measure(box);
    final viewport = RenderAbstractViewport.of(box);
    _top = viewport.getOffsetToReveal(box, 0).offset + (overlay ? 0 : bar);
  }

  @override
  double progress(double offset) {
    if (offset <= 0 || _height == 0) return 0;
    return ((crossing - (_top - offset)) / _height).clamp(0.0, 1.0);
  }
}
