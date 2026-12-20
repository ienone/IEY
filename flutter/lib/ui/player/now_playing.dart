import 'dart:math' as math;
import 'dart:ui' show lerpDouble;

import 'package:flutter/gestures.dart' show DragStartBehavior;
import 'package:flutter/physics.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/action_button.dart';
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/motion.dart';
import '../design/theme.dart';
import 'stage.dart';
import 'transport.dart';

/// The dock and stage are two endpoints of one surface, as in Player.kt.
/// The underlying page owns neither the animation nor the playing track.
class NowPlaying extends StatefulWidget {
  const NowPlaying({
    super.key,
    required this.child,
    required this.player,
    required this.expanded,
    required this.onExpansion,
    required this.leftInset,
    required this.sidebarLyrics,
  });
  final Widget child;
  final Player player;
  final bool expanded, sidebarLyrics;
  final ValueChanged<bool> onExpansion;
  final double leftInset;
  static double dockHeight(BuildContext context) =>
      74 + math.max(0.0, MediaQuery.textScalerOf(context).scale(36) - 36);
  @override
  State<NowPlaying> createState() => _NowPlayingState();
}

class _NowPlayingState extends State<NowPlaying> with TickerProviderStateMixin {
  late final progress = AnimationController(
    vsync: this,
    value: widget.expanded ? 1 : 0,
  );
  final previous = WidgetStatesController(), next = WidgetStatesController();
  late final pressure = AnimationController.unbounded(vsync: this);
  bool reduced = false, dragging = false;
  double pressureTarget = 0;
  void syncPressure() {
    final target = previous.value.contains(WidgetState.pressed)
        ? 1.0
        : next.value.contains(WidgetState.pressed)
        ? -1.0
        : 0.0;
    if (target == pressureTarget) return;
    pressureTarget = target;
    if (reduced || !widget.expanded || pressure.value == target) {
      pressure.value = reduced || !widget.expanded ? 0 : target;
    } else {
      pressure.animateWith(
        SpringSimulation(
          Springs.expressiveFastSpatial,
          pressure.value,
          target,
          pressure.velocity,
          snapToEnd: true,
        ),
      );
    }
  }

  double? endPoint;
  @override
  void initState() {
    super.initState();
    previous.listenForMotion(context, syncPressure);
    next.listenForMotion(context, syncPressure);
    // A bounded surface stops at the first contact, before spring rebound
    // can remount the hidden workspace or speech controls.
    progress.addListener(() {
      if (progress.isAnimating && progress.value == endPoint) {
        progress.stop(canceled: false);
      }
    });
  }

  bool? focusLyrics;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) pressure.value = 0;
    if (reduced && !dragging) progress.value = widget.expanded ? 1 : 0;
  }

  @override
  void didUpdateWidget(NowPlaying old) {
    super.didUpdateWidget(old);
    if (widget.player.track == null) {
      dragging = false;
      progress.value = 0;
      focusLyrics = null;
    } else if (old.expanded != widget.expanded && !dragging) {
      settle(widget.expanded, progress.velocity);
    }
  }

  void settle(bool open, double velocity) {
    dragging = false;
    final end = open ? 1.0 : 0.0;
    endPoint = end;
    if (!open) {
      focusLyrics = null;
      pressure.value = 0;
    }
    if (reduced || progress.value == end) {
      progress.value = end;
    } else {
      progress.animateWith(
        SpringSimulation(
          Springs.expressiveSlowSpatial,
          progress.value,
          end,
          velocity,
          snapToEnd: true,
        ),
      );
    }
  }

  void release(double velocity) {
    if (!dragging) return;
    final open = velocity > .5 || velocity >= -.5 && progress.value > .5;
    if (open == widget.expanded) {
      settle(open, velocity);
    } else {
      dragging = false;
      widget.onExpansion(open);
    }
  }

  @override
  void dispose() {
    previous.dispose();
    next.dispose();
    pressure.dispose();
    progress.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final player = widget.player;
    final song = player.track;
    final prefs = Prefs.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final size = box.biggest;
        final canvasWidth = size.width - widget.leftInset - 14;
        final width = math.min(1024.0, canvasWidth - 24);
        final height = NowPlaying.dockHeight(context);
        final dock = Rect.fromLTWH(
          widget.leftInset + (canvasWidth - width) / 2,
          size.height - 26 - height,
          width,
          height,
        );
        final roomy =
            width - 95 >=
            760 * math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);

        final stage = StageLayout(context, size, widget.sidebarLyrics);
        final focus =
            stage.canFocus &&
            (focusLyrics ?? prefs.get('openOnLyrics') == true);
        final backdrop = AnimatedBuilder(
          animation: progress,
          child: Semantics(
            container: true,
            explicitChildNodes: true,
            child: widget.child,
          ),
          builder: (context, child) {
            final hidden = progress.value >= 1;
            return TickerMode(
              enabled: !hidden,
              child: Offstage(
                offstage: hidden,
                child: ExcludeFocus(
                  excluding: progress.value > 0,
                  child: IgnorePointer(
                    ignoring: progress.value > 0,
                    child: child,
                  ),
                ),
              ),
            );
          },
        );
        return Stack(
          fit: StackFit.expand,
          children: [
            backdrop,
            if (song != null)
              CoverTheme(
                url: prefs.get('ambient') == 0 ? null : song.cover,
                child: Builder(
                  builder: (context) {
                    final colors = Theme.of(context).colorScheme;
                    final surface = ArtworkSurface(
                      playing: player.playing,
                      url: song.cover,
                    );
                    final bar = PlayerBar(player: player, roomy: roomy);
                    final controls = Stage(
                      layout: stage,
                      focusLyrics: focus,
                      transport: _SkipButtons(
                        player: player,
                        playing: player.playing,
                        pressure: pressure,
                        previous: previous,
                        next: next,
                      ),
                      onCover: () => setState(() => focusLyrics = false),
                      close: () => widget.onExpansion(false),
                    );
                    final toggle = PlaybackToggle(
                      playing: player.playing,
                      busy: player.busy,
                      retry: player.error != null,
                      toggle: player.toggle,
                    );
                    return AnimatedBuilder(
                      animation: progress,
                      builder: (context, _) {
                        return flight(
                          colors: colors,
                          size: size,
                          dock: dock,
                          roomy: roomy,
                          stage: stage,
                          focus: focus,
                          surface: surface,
                          bar: bar,
                          controls: controls,
                          toggle: toggle,
                        );
                      },
                    );
                  },
                ),
              ),
          ],
        );
      },
    );
  }

  Widget flight({
    required ColorScheme colors,
    required Size size,
    required Rect dock,
    required bool roomy,
    required StageLayout stage,
    required bool focus,
    required Widget surface,
    required Widget bar,
    required Widget controls,
    required Widget toggle,
  }) {
    final player = widget.player;
    final travel = math.max(1.0, dock.top);
    final width = dock.width;
    final height = dock.height;
    final p = progress.value;
    final frame = Rect.lerp(dock, Offset.zero & size, p)!;
    final sleeve = Rect.lerp(
      Rect.fromLTWH(dock.left + 19, dock.center.dy - 26, 52, 52),
      stage.art,
      p,
    )!;
    final dockKey = Rect.fromLTWH(
      dock.right - PlayerBar.afterPlay(roomy) - 48,
      dock.center.dy - 24,
      48,
      48,
    );
    final key = Rect.lerp(dockKey, stage.play, p)!;
    double fade(double start, double length) =>
        Curves.easeInOut.transform(((p - start) / length).clamp(0.0, 1.0));
    final show = fade(.4, .42);
    final hide = 1 - fade(.08, .2);
    final isOpen = p == 1;
    final showLyrics = focus && isOpen;
    final radius = BorderRadius.circular(32 * (1 - p));
    final base = mixColor(
      colors.surfaceContainerHigh,
      colors.surfaceContainerHighest,
      p,
    );

    final layers = Semantics(
      container: true,
      explicitChildNodes: true,
      child: ExcludeSemantics(
        excluding: p != 0 && !isOpen,
        child: Stack(
          clipBehavior: Clip.none,
          children: [
            // The artwork surface is opaque. Fade the solid dock color over
            // it without compositing the entire moving mesh into another layer.
            if (p > 0) Positioned.fill(child: surface),
            if (p > 0 && !isOpen)
              Positioned.fill(
                child: IgnorePointer(
                  child: ColoredBox(color: base.withValues(alpha: 1 - p)),
                ),
              ),
            if (hide > 0)
              Positioned(
                key: const ValueKey('dock'),
                left: 0,
                top: sleeve.center.dy - frame.top - height / 2,
                width: width,
                height: height,
                child: IgnorePointer(
                  ignoring: p != 0,
                  child: Opacity(
                    opacity: hide,
                    child: Semantics(
                      container: true,
                      explicitChildNodes: true,
                      child: bar,
                    ),
                  ),
                ),
              ),
            if (p > .28)
              Positioned(
                key: const ValueKey('stage'),
                left: 0,
                top: 0,
                width: size.width,
                height: size.height,
                child: IgnorePointer(
                  ignoring: !isOpen,
                  child: Opacity(
                    opacity: show,
                    child: Transform.scale(
                      scale: math.min(
                        frame.width / size.width,
                        frame.height / size.height,
                      ),
                      alignment: Alignment.topLeft,
                      child: Semantics(
                        container: true,
                        explicitChildNodes: true,
                        child: controls,
                      ),
                    ),
                  ),
                ),
              ),
            Positioned.fromRect(
              key: const ValueKey('sleeve'),
              rect: sleeve.shift(-frame.topLeft),
              child: IgnorePointer(
                ignoring: showLyrics || p > 0 && !isOpen,
                child: SpringProgress(
                  active: focus,
                  builder: (context, t, child) =>
                      Opacity(opacity: 1 - t * show, child: child),
                  child: _Sleeve(
                    player: player,
                    progress: p,
                    targetSize: stage.art.width,
                    onTap: p == 0
                        ? () => widget.onExpansion(true)
                        : isOpen && stage.canFocus
                        ? () => setState(() => focusLyrics = true)
                        : null,
                    swipe:
                        isOpen &&
                        !widget.sidebarLyrics &&
                        !focus &&
                        player.roomSelect == null,
                  ),
                ),
              ),
            ),
            Positioned.fromRect(
              key: const ValueKey('transport'),
              rect: key.shift(-frame.topLeft),
              child: IgnorePointer(
                ignoring: p > 0 && !isOpen,
                child: AnimatedBuilder(
                  animation: pressure,
                  builder: (context, child) {
                    final push = pressure.value * p;
                    return Transform.translate(
                      offset: Offset(push * 5.6, 0),
                      child: Transform.scale(
                        scaleX: 1 - .14 * push.abs(),
                        child: child,
                      ),
                    );
                  },
                  child: FittedBox(
                    child: SizedBox.square(dimension: 48, child: toggle),
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
    return Positioned.fromRect(
      rect: frame,
      child: GestureDetector(
        dragStartBehavior: DragStartBehavior.down,
        excludeFromSemantics: true,
        behavior: HitTestBehavior.opaque,
        onTap: isOpen ? null : () => widget.onExpansion(!widget.expanded),
        onVerticalDragStart: (_) {
          progress.stop();
          dragging = true;
        },
        onVerticalDragUpdate: (e) => progress.value =
            (progress.value - e.delta.dy / travel).clamp(0.0, 1.0),
        onVerticalDragEnd: (e) =>
            release(-e.velocity.pixelsPerSecond.dy / travel),
        onVerticalDragCancel: () => settle(widget.expanded, 0),
        child: Material(
          color: base,
          animationDuration: Duration.zero,
          clipBehavior: Clip.antiAlias,
          borderRadius: radius,
          elevation: 12 * (1 - 4 * p).clamp(0.0, 1.0),

          child: layers,
        ),
      ),
    );
  }
}

class _Sleeve extends StatefulWidget {
  const _Sleeve({
    required this.player,
    required this.progress,
    required this.targetSize,
    required this.onTap,
    required this.swipe,
  });
  final Player player;
  final double progress, targetSize;
  final VoidCallback? onTap;
  final bool swipe;
  @override
  State<_Sleeve> createState() => _SleeveState();
}

class _SleeveState extends State<_Sleeve> with SingleTickerProviderStateMixin {
  late final x = AnimationController.unbounded(vsync: this);
  double start = 0;
  void restore() {
    if (MediaQuery.disableAnimationsOf(context)) {
      x.value = 0;
      return;
    }
    x.animateWith(
      SpringSimulation(
        Springs.expressiveFastSpatial,
        x.value,
        0,
        0,
        snapToEnd: true,
      ),
    );
  }

  @override
  void dispose() {
    x.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.progress;
    final size = widget.targetSize;
    final pixels =
        (size * MediaQuery.devicePixelRatioOf(context) / 128).ceil() * 128;
    final song = widget.player.track!;
    final image = Artwork(
      song.cover,
      size: size,
      radius: lerpDouble(5, 10, p)!,
      decodePixels: pixels,
    );
    final record = _Record(Theme.of(context).colorScheme);
    final content = GestureDetector(
      dragStartBehavior: DragStartBehavior.down,
      behavior: HitTestBehavior.opaque,
      onTap: widget.onTap,
      onHorizontalDragStart: !widget.swipe
          ? null
          : (_) {
              x.stop();
              start = x.value;
            },
      onHorizontalDragUpdate: !widget.swipe
          ? null
          : (e) => x.value += e.delta.dx,
      onHorizontalDragCancel: !widget.swipe ? null : restore,
      onHorizontalDragEnd: !widget.swipe
          ? null
          : (_) {
              final dx = x.value - start;
              if (dx.abs() > size * .14) widget.player.step(dx < 0 ? 1 : -1);
              restore();
            },
      child: AnimatedBuilder(
        animation: x,
        builder: (context, child) =>
            Transform.translate(offset: Offset(x.value, 0), child: child),
        child: SpringProgress(
          active: !widget.player.playing,
          child: RepaintBoundary(child: image),
          builder: (context, paused, child) {
            final ratio = 1 - (.16 + .03 * p) * paused;
            return Stack(
              fit: StackFit.expand,
              children: [
                if (paused > 0)
                  FractionallySizedBox(
                    widthFactor: ratio,
                    heightFactor: ratio,
                    alignment: Alignment.centerRight,
                    child: CustomPaint(painter: record),
                  ),
                FractionallySizedBox(
                  widthFactor: ratio,
                  heightFactor: ratio,
                  alignment: Alignment.centerLeft,
                  child: child,
                ),
              ],
            );
          },
        ),
      ),
    );
    return widget.onTap == null
        ? content
        : Tooltip(message: p == 0 ? '打开播放器' : '点按封面查看歌词', child: content);
  }
}

class _Record extends CustomPainter {
  const _Record(this.colors);
  final ColorScheme colors;
  @override
  void paint(Canvas canvas, Size size) {
    final center = size.center(Offset.zero), radius = size.shortestSide / 2;
    final paint = Paint()..color = const Color(0xff252328);
    canvas.drawCircle(center, radius, paint);
    paint
      ..color = colors.primary.withValues(alpha: .32)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1;
    canvas.drawCircle(center, radius - .5, paint);
    paint.color = colors.primary.withValues(alpha: .24);
    for (int i = 1; i <= 9; i++) {
      canvas.drawCircle(center, radius * (.48 + i * .05), paint);
    }
    paint
      ..color = colors.primaryContainer
      ..style = PaintingStyle.fill;
    canvas.drawCircle(center, radius * .37, paint);
  }

  @override
  bool shouldRepaint(_Record old) => old.colors != colors;
}

// The centre key remains in flight even when the stage is fully open.
// Keep its two neighbours in layout, varying only the paint transforms.
class _SkipButtons extends StatefulWidget {
  const _SkipButtons({
    required this.player,
    required this.playing,
    required this.previous,
    required this.next,
    required this.pressure,
  });
  final Player player;
  final bool playing;
  final WidgetStatesController previous, next;
  final Animation<double> pressure;

  @override
  State<_SkipButtons> createState() => _SkipButtonsState();
}

class _SkipButtonsState extends State<_SkipButtons>
    with SingleTickerProviderStateMixin {
  late final squeeze = AnimationController.unbounded(vsync: this, value: 1);
  bool reduced = false;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) squeeze.value = 1;
  }

  @override
  void didUpdateWidget(_SkipButtons old) {
    super.didUpdateWidget(old);
    if (old.playing != widget.playing && !reduced) {
      squeeze
          .animateTo(
            .9,
            duration: const Duration(milliseconds: 65),
            curve: Curves.easeInOutCubic,
          )
          .then((_) {
            if (mounted) {
              squeeze.animateWith(
                SpringSimulation(
                  SpringDescription.withDampingRatio(
                    mass: 1,
                    stiffness: 550,
                    ratio: .68,
                  ),
                  squeeze.value,
                  1,
                  0,
                  snapToEnd: true,
                ),
              );
            }
          });
    }
  }

  @override
  void dispose() {
    squeeze.dispose();
    super.dispose();
  }

  Widget skip(int direction) {
    final left = direction < 0;
    final inRoom = widget.player.roomSelect != null;
    return ListenableBuilder(
      listenable: Listenable.merge([squeeze, widget.pressure]),
      builder: (context, child) {
        final push = math.max(0.0, -direction * widget.pressure.value);
        return Transform.scale(
          scaleX: 1 + .2 * push,
          alignment: left ? Alignment.centerLeft : Alignment.centerRight,
          child: Transform.scale(
            scaleX: squeeze.value,
            scaleY: 1 + (1 - squeeze.value) * .35,
            child: child,
          ),
        );
      },
      child: ActionButton(
        statesController: left ? widget.previous : widget.next,
        onPressed: inRoom && left ? null : () => widget.player.step(direction),
        tooltip: left
            ? '上一首'
            : inRoom
            ? '请求切歌'
            : '下一首',
        size: 56,
        corners: BorderRadius.horizontal(
          left: Radius.circular(left ? 28 : 8),
          right: Radius.circular(left ? 8 : 28),
        ),
        icon: Icon(left ? Glyph.previous : Glyph.next, size: 28),
      ),
    );
  }

  @override
  Widget build(BuildContext context) => Row(
    mainAxisAlignment: MainAxisAlignment.center,
    children: [skip(-1), const SizedBox(width: 90), skip(1)],
  );
}

/// Shell.kt draws one stationary fade above the page stack, even during
/// navigation. Its tint recedes with the same gesture that expands the player.
class DockShade extends StatelessWidget {
  const DockShade({super.key, required this.reserved});
  final double reserved;

  @override
  Widget build(BuildContext context) {
    final surface = Theme.of(context).colorScheme.surface;
    final expansion = context
        .findAncestorStateOfType<_NowPlayingState>()!
        .progress;
    return Positioned(
      left: 0,
      right: 0,
      bottom: 0,
      height: reserved + 32,
      child: IgnorePointer(
        child: AnimatedBuilder(
          animation: expansion,
          builder: (_, _) {
            final opacity = 1 - expansion.value;
            return DecoratedBox(
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  begin: Alignment.topCenter,
                  end: Alignment.bottomCenter,
                  stops: const [0, .48, 1],
                  colors: [
                    surface.withValues(alpha: 0),
                    surface.withValues(alpha: .55 * opacity),
                    surface.withValues(alpha: .96 * opacity),
                  ],
                ),
              ),
            );
          },
        ),
      ),
    );
  }
}
