import 'dart:math' as math;
import 'dart:ui' show lerpDouble;

import 'package:material_ui/material_ui.dart';

import '../design/color_mix.dart';
import '../design/moving_label.dart';
import '../design/scrolling_bars.dart';
import '../design/theme.dart';
import '../shell/page_deck.dart';

LinearGradient collectionBrush(ColorScheme colors) => LinearGradient(
  colors: [
    colors.secondaryContainer,
    mixColor(colors.surfaceContainer, colors.secondaryContainer, .38),
    colors.surfaceContainer,
  ],
);

class CollectionHero extends StatelessWidget {
  const CollectionHero({
    super.key,
    required this.art,
    required this.details,
    required this.actions,
  });
  final Widget art, details;
  final Widget Function(double) actions;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final scale = math.max(
        1,
        MediaQuery.textScalerOf(context).scale(14) / 14,
      );
      final narrow = box.maxWidth < 580 * scale,
          split = box.maxWidth >= 820 * scale;
      final inset = narrow ? 14.0 : 22.0;
      final actionWidth = math.min(
        400.0,
        box.maxWidth * (split ? 0.38 : 1.0) - (split ? 0 : 2 * inset),
      );
      return Container(
        margin: const EdgeInsets.only(bottom: 16),
        padding: EdgeInsets.all(inset),
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(28),
          gradient: collectionBrush(Theme.of(context).colorScheme),
        ),
        child: Column(
          spacing: 14,
          children: [
            Row(
              spacing: narrow ? 14 : 24,
              children: [
                art,
                Expanded(
                  child: Column(
                    spacing: 14,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      details,
                      if (!narrow && !split)
                        LayoutBuilder(
                          builder: (_, box) => actions(box.maxWidth),
                        ),
                    ],
                  ),
                ),
                if (split)
                  ConstrainedBox(
                    constraints: BoxConstraints(maxWidth: actionWidth),
                    child: actions(actionWidth),
                  ),
              ],
            ),
            if (narrow)
              Center(
                child: ConstrainedBox(
                  constraints: BoxConstraints(maxWidth: actionWidth),
                  child: actions(actionWidth),
                ),
              ),
          ],
        ),
      );
    },
  );
}

/// ScrollingBars.kt: one image travels from the full-size slot to the toolbar.
/// Paint both the image and the title from the measured slots on each scroll;
/// there is no second artwork decode, scroll animation, or per-tick list build.
class CollectionFrame extends StatefulWidget {
  const CollectionFrame({
    super.key,
    required this.controller,
    required this.title,
    required this.cover,
    required this.content,
    this.subtitle = '',
    this.count,
    this.banner,
    this.playlistId,
    this.albumId,
    this.filter,
    this.emblem,
    this.dock = true,
    this.overlay = false,
    this.barColor,
    this.collapsedAction,
    this.actions = const [],
  });
  final ScrollController controller;
  final String title, subtitle;
  final String? cover, count;
  final HeaderProgress? banner;
  final int? playlistId, albumId;
  final Widget? filter, emblem, collapsedAction;
  final bool dock, overlay;
  final Color? barColor;
  final List<Widget> actions;
  final Widget Function(GlobalKey slot, double gutter) content;
  @override
  State<CollectionFrame> createState() => _FrameState();
}

class _FrameState extends State<CollectionFrame> {
  final target = GlobalKey();
  late HeaderProgress dock = _progress();
  final scrolling = ValueNotifier(false);

  HeaderProgress _progress() => widget.filter == null
      ? DockProgress(widget.controller, overlay: widget.overlay)
      : HeaderProgress(widget.controller);

  @override
  void didUpdateWidget(CollectionFrame oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.controller != oldWidget.controller ||
        widget.overlay != oldWidget.overlay ||
        (widget.filter == null) != (oldWidget.filter == null)) {
      dock.dispose();
      dock = _progress();
      scrolling.value = false;
    }
  }

  @override
  void dispose() {
    dock.dispose();
    scrolling.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context), colors = theme.colorScheme;
    final filter = widget.filter;
    final record = widget.albumId ?? widget.playlistId;
    final art = Artwork(
      widget.cover,
      playlistId: widget.playlistId,
      size: 164,
      radius: 18,
      decodePixels: 640,
    );
    final shared = record == null
        ? art
        : SharedArt(
            widget.albumId == null ? 'playlist' : 'album',
            record,
            bounds: dock.first,
            child: art,
          );
    final reduced = MediaQuery.disableAnimationsOf(context);
    return LayoutBuilder(
      builder: (context, box) {
        final gutter = PageInsets.gutter(context, box.maxWidth);
        final height = filter != null
            ? 68.0
            : !widget.dock && widget.actions.isEmpty
            ? 8.0
            : 56.0;
        final banner = widget.banner;
        final tint =
            widget.barColor ??
            scrollTint(
              colors,
              widget.overlay
                  ? .32
                  : banner != null
                  ? .25
                  : .48,
            );
        final body = widget.content(dock.first, gutter);
        final scale = MediaQuery.textScalerOf(context).scale(14) / 14;
        final count = box.maxWidth >= 420 * scale ? widget.count : null;
        return Stack(
          fit: StackFit.expand,
          children: [
            Padding(
              padding: EdgeInsets.only(top: widget.overlay ? 0 : height),
              child: NotificationListener<ScrollNotification>(
                onNotification: (event) {
                  if (event.depth == 0) {
                    if (event is ScrollStartNotification) {
                      scrolling.value = true;
                    } else if (event is ScrollEndNotification) {
                      scrolling.value = false;
                    }
                  }
                  return false;
                },
                child: dock.track(banner?.track(body) ?? body),
              ),
            ),
            Positioned(
              left: 0,
              right: 0,
              top: 0,
              height: height,
              child: IgnorePointer(
                ignoring: widget.overlay,
                child: ListenableBuilder(
                  listenable: Listenable.merge([dock, banner]),
                  builder: (_, child) {
                    final p = dock.value;
                    final opacity = widget.overlay
                        ? scrollEase(2 * p)
                        : banner?.value ?? p;
                    return ColoredBox(
                      color: tint.withValues(alpha: opacity),
                      child: Padding(
                        padding: EdgeInsets.symmetric(horizontal: gutter),
                        child:
                            filter ??
                            Row(
                              children: [
                                if (!widget.dock)
                                  const Spacer()
                                else
                                  Expanded(
                                    child: IgnorePointer(
                                      child: Flow(
                                        key: target,
                                        clipBehavior: Clip.none,
                                        delegate: _DockedArt(
                                          dock.first,
                                          target,
                                          widget.controller,
                                          reduced,
                                          p,
                                          overlay: widget.overlay,
                                          banner: banner != null,
                                        ),
                                        children: [
                                          widget.emblem ?? shared,
                                          if (p > 0) child!,
                                        ],
                                      ),
                                    ),
                                  ),
                                if (banner != null &&
                                    widget.collapsedAction != null)
                                  ArrivingTitle(
                                    scrollEase((opacity - .78) / .20),
                                    child: widget.collapsedAction!,
                                  ),
                                if (count != null && p > .8)
                                  Padding(
                                    padding: const EdgeInsets.only(right: 10),
                                    child: Text(
                                      count,
                                      style: theme.textTheme.labelLarge
                                          ?.copyWith(
                                            color: colors.onSurfaceVariant,
                                          ),
                                    ),
                                  ),
                                ...widget.actions,
                              ],
                            ),
                      ),
                    );
                  },
                  child: ValueListenableBuilder(
                    valueListenable: scrolling,
                    builder: (_, moving, _) => Column(
                      mainAxisAlignment: MainAxisAlignment.center,
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        MovingLabel(
                          widget.title,
                          style: theme.textTheme.titleMedium,
                          enabled: widget.emblem == null && !moving,
                        ),
                        if (widget.subtitle.isNotEmpty && scale <= 1.15)
                          MovingLabel(
                            widget.subtitle,
                            style: theme.textTheme.bodySmall?.copyWith(
                              color: colors.onSurfaceVariant,
                            ),
                            enabled: !moving,
                          ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
          ],
        );
      },
    );
  }
}

class _DockedArt extends FlowDelegate {
  _DockedArt(
    this.origin,
    this.target,
    this.scroll,
    this.reduced,
    this.progress, {
    required this.overlay,
    required this.banner,
  }) : super(repaint: progress < 1 ? scroll : null);
  final GlobalKey origin, target;
  final ScrollController scroll;
  final bool reduced, overlay, banner;
  final double progress;

  @override
  BoxConstraints getConstraintsForChild(int i, BoxConstraints constraints) =>
      i == 0
      ? const BoxConstraints.tightFor(width: 164, height: 164)
      : BoxConstraints.tightFor(
          width: math.max(0, constraints.maxWidth - (banner ? 44 : 54)),
          height: DockProgress.bar,
        );

  @override
  void paintChildren(FlowPaintingContext context) {
    final art = origin.currentContext?.findRenderObject() as RenderBox?;
    final bar = target.currentContext?.findRenderObject() as RenderBox?;
    if (bar == null || art == null || !art.hasSize || art.size.isEmpty) return;
    final topLeft =
        art.localToGlobal(Offset.zero) - bar.localToGlobal(Offset.zero);
    final side = art.size.width;
    // DockedImage follows the scroll position directly, even with motion
    // reduced. Snapping at 1 lets the source paint above the toolbar.
    final p = progress;
    final x = topLeft.dx * (1 - p);
    final y = p == 0
        ? topLeft.dy
        : lerpDouble(DockProgress.crossing, DockProgress.slotTop, p)!;
    final scale = lerpDouble(side, DockProgress.slot, p)! / 164;
    final reveal = scrollEase(
      overlay
          ? (p - .16) / .72
          : banner
          ? (p - .2) / .8
          : (p - .22) / .68,
    );
    if (reveal > 0) {
      final inset =
          math.max(0.0, topLeft.dx + side - DockProgress.slot) * (1 - p);
      context.paintChild(
        1,
        transform: Matrix4.translationValues(
          DockProgress.slot + (banner ? 6 : 10) + inset,
          reduced ? 0 : 10 * (1 - reveal),
          0,
        ),
        opacity: reveal,
      );
    }
    context.paintChild(
      0,
      transform: Matrix4.translationValues(x, y, 0)
        ..scaleByDouble(scale, scale, 1, 1),
    );
  }

  @override
  bool shouldRepaint(_DockedArt old) =>
      progress != old.progress ||
      reduced != old.reduced ||
      scroll != old.scroll ||
      overlay != old.overlay ||
      banner != old.banner ||
      origin != old.origin;
}
