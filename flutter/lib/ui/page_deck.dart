import 'package:flutter/physics.dart';
import 'package:material_ui/material_ui.dart';

import 'design.dart';
import 'workspace.dart';

/// PageNavigation.kt. Fade through the opaque surface, without compositing
/// two full-window textures. Only keep the old subtree for the 80 ms exit.
class PageDeck extends StatefulWidget {
  const PageDeck({
    super.key,
    required this.visit,
    required this.motion,
    required this.inset,
    required this.child,
  });
  final PageVisit visit;
  final PageMotion motion;
  final Widget child;
  final double inset;
  @override
  State<PageDeck> createState() => _DeckState();
}

class _DeckState extends State<PageDeck> with SingleTickerProviderStateMixin {
  static final travel = SpringSimulation(
    Springs.expressiveFastSpatial,
    0,
    1,
    0,
  );
  static final corners = SpringSimulation(
    Springs.expressiveDefaultSpatial,
    0,
    1,
    0,
  );
  late final clock = AnimationController(vsync: this, value: 1)
    ..addListener(release);
  PageDeck? previous;
  bool reduced = false;
  double get time => (clock.duration?.inMilliseconds ?? 500) * clock.value;
  void release() {
    if (previous != null && time >= 80) setState(() => previous = null);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) {
      previous = null;
      clock.value = 1;
    }
  }

  @override
  void didUpdateWidget(PageDeck old) {
    super.didUpdateWidget(old);
    if (old.visit == widget.visit || reduced) return;
    if (previous?.visit == widget.visit) {
      previous = null;
      clock.value = 1;
      return;
    }
    // A second click before reveal replaces the still-invisible destination.
    if (previous != null) return;
    previous = old;
    clock.duration = Duration(milliseconds: widget.motion.tab ? 240 : 520);
    clock.forward(from: 0);
  }

  @override
  void dispose() {
    clock.dispose();
    super.dispose();
  }

  Widget layer(
    PageDeck page,
    Workspace workspace,
    Color surface, {
    required bool exiting,
  }) {
    final underDock = const {
      'home',
      'mine',
      'daily',
      'dates',
      'past',
      'discovery',
      'new',
      'album',
      'playlist',
      'recent',
      'local',
      'local_history',
      'likes',
    }.contains(page.visit.page.kind);
    final inset = underDock ? page.inset : 0.0;
    return AnimatedBuilder(
      key: ObjectKey(page.visit),
      animation: clock,
      child: IgnorePointer(
        ignoring: exiting,
        child: ExcludeFocus(
          excluding: exiting,
          child: ExcludeSemantics(
            excluding: exiting,
            child: workspace.at(
              page.visit,
              PageStorage(
                bucket: page.visit.storage,
                child: Semantics(
                  container: true,
                  explicitChildNodes: true,
                  child: PageInsets(
                    dock: inset,
                    child: Padding(
                      padding: EdgeInsets.only(bottom: page.inset - inset),
                      child: page.child,
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
      builder: (context, child) {
        final ms = time;
        final motion = widget.motion;
        final done = clock.isCompleted;
        final visible = exiting || ms >= 80;
        final tab = const Cubic(0, 0, .2, 1).transform((ms / 240).clamp(0, 1));
        final position = done
            ? 1.0
            : motion.tab
            ? tab
            : travel.x(ms / 1000);
        final radius = done
            ? 1.0
            : motion.tab
            ? tab
            : corners.x(ms / 1000);
        final x =
            24 *
            (exiting ? motion.exit * position : motion.enter * (1 - position));
        final r = 24 * (exiting ? radius : 1 - radius).clamp(0.0, 1.0);
        final veil = exiting
            ? const Cubic(.4, 0, 1, 1).transform((ms / 80).clamp(0, 1))
            : 1 -
                  const Cubic(
                    0,
                    0,
                    .2,
                    1,
                  ).transform(((ms - 80) / 145).clamp(0, 1));
        return Offstage(
          offstage: !visible,
          child: Transform.translate(
            offset: Offset(x, 0),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(r),
              clipBehavior: r > 0 ? Clip.antiAlias : Clip.none,
              child: Stack(
                fit: StackFit.expand,
                children: [
                  child!,
                  if (inset > 0)
                    Positioned(
                      left: 0,
                      right: 0,
                      bottom: 0,
                      height: inset + 12,
                      child: IgnorePointer(
                        child: DecoratedBox(
                          decoration: BoxDecoration(
                            gradient: LinearGradient(
                              begin: Alignment.topCenter,
                              end: Alignment.bottomCenter,
                              colors: [
                                surface.withValues(alpha: 0),
                                surface.withValues(alpha: .52),
                                surface.withValues(alpha: .9),
                              ],
                            ),
                          ),
                        ),
                      ),
                    ),
                  if (veil > 0)
                    IgnorePointer(
                      child: ColoredBox(color: surface.withValues(alpha: veil)),
                    ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final color = Theme.of(context).colorScheme.surface;
    return Stack(
      fit: StackFit.expand,
      children: [
        if (previous case final page?) layer(page, w, color, exiting: true),
        layer(widget, w, color, exiting: false),
      ],
    );
  }
}
