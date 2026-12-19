import 'dart:math' as math;
import 'dart:ui' show lerpDouble;

import 'package:material_ui/material_ui.dart';

import 'design.dart';
import 'page_deck.dart';
import 'moving_label.dart';

LinearGradient collectionBrush(ColorScheme colors) => LinearGradient(
  colors: [
    colors.secondaryContainer,
    Color.lerp(colors.surfaceContainer, colors.secondaryContainer, .38)!,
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
  final String? cover;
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
  final origin = GlobalKey(), target = GlobalKey();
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
            bounds: origin,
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
        return Stack(
          fit: StackFit.expand,
          children: [
            Padding(
              padding: EdgeInsets.only(top: widget.overlay ? 0 : height),
              child: widget.content(origin, gutter),
            ),
            Positioned(
              left: 0,
              right: 0,
              top: 0,
              height: height,
              child: IgnorePointer(
                ignoring: widget.overlay,
                child: ListenableBuilder(
                  listenable: widget.controller,
                  builder: (_, child) {
                    final controller = widget.controller;
                    final p =
                        widget.dock && filter == null && controller.hasClients
                        ? (controller.offset / (widget.overlay ? 50 : 160))
                              .clamp(0.0, 1.0)
                        : 0.0;
                    return ColoredBox(
                      color: Color.lerp(
                        Colors.transparent,
                        widget.barColor ??
                            Color.lerp(
                              colors.surfaceContainer,
                              colors.secondaryContainer,
                              .48,
                            ),
                        p,
                      )!,
                      child: child,
                    );
                  },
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
                                      origin,
                                      target,
                                      widget.controller,
                                      reduced,
                                    ),
                                    children: [
                                      widget.emblem ?? shared,
                                      Column(
                                        mainAxisAlignment:
                                            MainAxisAlignment.center,
                                        crossAxisAlignment:
                                            CrossAxisAlignment.stretch,
                                        children: [
                                          MovingLabel(
                                            widget.title,
                                            style: theme.textTheme.titleMedium,
                                            hoverOnly: true,
                                          ),
                                          if (widget.subtitle.isNotEmpty &&
                                              MediaQuery.textScalerOf(context)
                                                      .scale(14) <
                                                  17)
                                            MovingLabel(
                                              widget.subtitle,
                                              style: theme.textTheme.bodySmall,
                                              hoverOnly: true,
                                            ),
                                        ],
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            if (widget.collapsedAction case final action?)
                              ListenableBuilder(
                                listenable: widget.controller,
                                child: action,
                                builder: (_, child) {
                                  final controller = widget.controller;
                                  final p = controller.hasClients
                                      ? (controller.offset / 170).clamp(
                                          0.0,
                                          1.0,
                                        )
                                      : 0.0;
                                  final reveal = Curves.easeInOut.transform(
                                    ((p - .78) / .2).clamp(0, 1),
                                  );
                                  if (reveal == 0) {
                                    return const SizedBox.shrink();
                                  }
                                  return Opacity(
                                    opacity: reduced ? 1 : reveal,
                                    child: child,
                                  );
                                },
                              ),
                            ...widget.actions,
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
  _DockedArt(this.origin, this.target, this.scroll, this.reduced)
    : super(repaint: scroll);
  final GlobalKey origin, target;
  final ScrollController scroll;
  final bool reduced;

  @override
  BoxConstraints getConstraintsForChild(int i, BoxConstraints constraints) =>
      i == 0
      ? const BoxConstraints.tightFor(width: 164, height: 164)
      : BoxConstraints.tightFor(
          width: math.max(0, constraints.maxWidth - 52),
          height: 56,
        );
  @override
  void paintChildren(FlowPaintingContext context) {
    final art = origin.currentContext?.findRenderObject() as RenderBox?;
    final bar = target.currentContext?.findRenderObject() as RenderBox?;
    if (art == null || bar == null || !art.hasSize || art.size.isEmpty) return;
    final topLeft =
        art.localToGlobal(Offset.zero) - bar.localToGlobal(Offset.zero);
    final crossing = math.min(
      11 + 34 * 1.35,
      topLeft.dy + (scroll.hasClients ? scroll.offset : 0.0),
    );
    final side = art.size.width;
    final p = ((crossing - topLeft.dy) / side).clamp(0.0, 1.0);
    final docked = reduced ? (p == 1 ? 1.0 : 0.0) : p;
    final x = topLeft.dx * (1 - docked);
    final y = docked == 0 ? topLeft.dy : lerpDouble(crossing, 11, docked)!;
    final scale = lerpDouble(side, 34, docked)! / 164;
    final reveal = ((docked - .22) / .68).clamp(0.0, 1.0);
    if (reveal > 0) {
      final inset = (topLeft.dx + side - 34) * (1 - docked);
      context.paintChild(
        1,
        transform: Matrix4.translationValues(44 + inset, 10 * (1 - reveal), 0),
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
  bool shouldRepaint(_DockedArt old) => true;
}
