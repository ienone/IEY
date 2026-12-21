import 'dart:math' as math;

import 'package:flutter/gestures.dart';
import 'package:flutter/physics.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'artwork_theme.dart' show artworkInkColor;
import 'ripple.dart';

/// The effect can occupy a smaller area than the pointer / accessibility target.
enum InkRegion { surface, menu, inline }

// Pointer downs arrive from the innermost target out. A nested control, even
// when disabled, owns this part of the enclosing card or song row.
final _handled = Expando<bool>();
bool _claim(PointerDownEvent event) {
  final original = event.original ?? event;
  if (_handled[original] == true) return false;
  _handled[original] = true;
  return true;
}

bool _leftTarget(PointerMoveEvent event, Offset start, Size size) {
  final touch = event.kind == PointerDeviceKind.touch;
  final bounds = (Offset.zero & size).inflate(touch ? kTouchSlop : 0);
  return !bounds.contains(event.localPosition) ||
      (touch &&
          (event.position - start).distanceSquared > kTouchSlop * kTouchSlop);
}

/// Keep Material's gestures, focus traversal and menu handling. InkWell uses
/// overlayColor for both the full pressed highlight and the expanding splash.
/// Paint a single indication instead, at the size of the actual button.
ButtonStyle ieyButtonFeedback({required bool reduced}) => ButtonStyle(
  overlayColor: const WidgetStatePropertyAll(Colors.transparent),
  splashFactory: NoSplash.splashFactory,
  backgroundBuilder: _buttonLayer,
  animationDuration: reduced ? Duration.zero : null,
);

Widget _buttonLayer(
  BuildContext context,
  Set<WidgetState> states,
  Widget? child,
) => _ButtonLayer(
  enabled: !states.contains(WidgetState.disabled),
  pressed: states.contains(WidgetState.pressed),
  hovered: states.contains(WidgetState.hovered),
  focused: states.contains(WidgetState.focused),
  child: child!,
);

class _ButtonLayer extends StatefulWidget {
  const _ButtonLayer({
    required this.enabled,
    required this.pressed,
    required this.hovered,
    required this.focused,
    required this.child,
  });

  final bool enabled, pressed, hovered, focused;
  final Widget child;

  @override
  State<_ButtonLayer> createState() => _ButtonLayerState();
}

class _ButtonLayerState extends State<_ButtonLayer>
    with TickerProviderStateMixin {
  final motion = _Indication();
  int? pointer;
  Offset start = Offset.zero;
  bool reduced = false;

  void down(PointerDownEvent event) {
    if (event.buttons != kPrimaryButton || pointer != null) return;
    if (!_claim(event) || !widget.enabled) return;
    // Material can defer tap-down until scrolling has been ruled out.
    pointer = event.pointer;
    start = event.position;
    motion.press(this, event.localPosition, reduced);
  }

  void move(PointerMoveEvent event) {
    if (pointer == event.pointer &&
        motion.pressed &&
        _leftTarget(event, start, context.size!)) {
      motion.release();
    }
  }

  void up(PointerEvent event) {
    if (event.pointer != pointer) return;
    pointer = null;
    motion.release();
  }

  void sync() {
    if (!widget.enabled) {
      pointer = null;
      motion.clear();
      return;
    }
    motion.highlight(
      this,
      hovered: widget.hovered,
      focused: widget.focused,
      reduced: reduced,
    );
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) motion.snap();
    sync();
  }

  @override
  void didUpdateWidget(_ButtonLayer old) {
    super.didUpdateWidget(old);
    sync();
    if (!widget.enabled || old.pressed == widget.pressed) return;
    if (!widget.pressed) {
      // A drag won the gesture, or a keyboard press ended.
      motion.release();
    } else if (pointer == null) {
      motion.press(this, null, reduced);
    }
  }

  @override
  void dispose() {
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    // ButtonStyle.backgroundBuilder lives inside the resolved Material.
    // This picks up local cover colours, tonal variants and connected shapes.
    final material = context.findAncestorWidgetOfExactType<Material>()!;
    final color =
        DefaultTextStyle.of(context).style.color ??
        Theme.of(context).colorScheme.onSurface;
    Widget paint(BuildContext context, ShapeBorder? shape, Widget? child) =>
        CustomPaint(
          painter: _InkLayer(
            motion,
            InkRegion.surface,
            EdgeInsets.zero,
            BorderRadius.zero,
            shape,
            Directionality.of(context),
            color,
            color,
          ),
          child: child,
        );
    // Material.shape is the target, not the outline currently on screen.
    // Filled and tonal buttons morph from a stadium to rounded corners.
    // Match Material's tween on both press and interrupted release so the
    // state layer never flashes outside the capsule. Transparent surfaces
    // switch shape directly; clipped buttons already follow the native path.
    final clipped = material.clipBehavior != Clip.none;
    final animate =
        !clipped &&
        !reduced &&
        material.type != MaterialType.transparency &&
        material.animationDuration != Duration.zero;
    return Listener(
      behavior: HitTestBehavior.opaque,
      onPointerDown: down,
      onPointerMove: move,
      onPointerUp: up,
      onPointerCancel: up,
      child: animate
          ? TweenAnimationBuilder<ShapeBorder?>(
              duration: material.animationDuration,
              curve: Curves.fastOutSlowIn,
              tween: ShapeBorderTween(end: material.shape),
              builder: paint,
              child: widget.child,
            )
          : paint(context, clipped ? null : material.shape, widget.child),
    );
  }
}

/// Play the first click immediately. The next click of a desktop double-click
/// can land on a different row when the queue advances under the pointer.
class MouseClickSequence {
  PointerDownEvent? _last;

  bool accept(PointerDownEvent down) {
    final previous = _last;
    _last = null;
    if (down.kind != PointerDeviceKind.mouse) return true;
    if (previous != null &&
        previous.device == down.device &&
        down.timeStamp - previous.timeStamp <= kDoubleTapTimeout &&
        (down.position - previous.position).distance <= kDoubleTapTouchSlop) {
      return false;
    }
    _last = down;
    return true;
  }
}

class IeyInk extends StatefulWidget {
  const IeyInk({
    super.key,
    required this.child,
    required this.onTap,
    this.onLongPress,
    this.mouseClicks,
    this.onSecondaryTap,
    this.onSecondaryTapUp,
    this.onHighlightChanged,
    this.onHover,
    this.onFocusChange,
    this.focusNode,
    this.borderRadius = BorderRadius.zero,
    this.customBorder,
    this.accent,
    this.region = InkRegion.surface,
    this.artwork = false,
    this.segmented = false,
    this.artworkUrl,
    this.showHover = true,
    this.centered = false,
    this.inset = EdgeInsets.zero,
  });

  final Widget child;
  final MouseClickSequence? mouseClicks;
  final VoidCallback? onTap, onLongPress, onSecondaryTap;
  final GestureTapUpCallback? onSecondaryTapUp;
  final ValueChanged<bool>? onHover, onFocusChange, onHighlightChanged;
  final FocusNode? focusNode;
  final BorderRadius borderRadius;
  final ShapeBorder? customBorder;
  final Color? accent;
  final InkRegion region;
  final bool artwork, centered, showHover, segmented;
  final String? artworkUrl;
  final EdgeInsets inset;

  @override
  State<IeyInk> createState() => _IeyInkState();
}

// The row and its embedded controls share the album ripple, even when
// the actual pointer down belongs to a nested button.
class _RowAccent extends InheritedWidget {
  const _RowAccent(this.color, {required super.child});
  final Color color;
  @override
  bool updateShouldNotify(_RowAccent oldWidget) => oldWidget.color != color;
}

class _IeyInkState extends State<IeyInk> with TickerProviderStateMixin {
  final _motion = _Indication();
  bool hovered = false, focused = false, reduced = false;
  bool cancelled = false;
  PointerDownEvent? pointer;
  LogicalKeyboardKey? heldKey;
  Offset start = Offset.zero;
  String? requestedCover;
  Color? coverInk;

  Future<void> _requestCover() async {
    final url = widget.artworkUrl;
    if (widget.accent != null || url == null || url == requestedCover) return;
    requestedCover = url;
    final ink = await artworkInkColor(url);
    if (mounted && requestedCover == url && ink != coverInk) {
      setState(() => coverInk = ink);
    }
  }

  bool get enabled => widget.onTap != null || widget.onLongPress != null;

  void _down(PointerDownEvent event) {
    if (event.buttons != kPrimaryButton || pointer != null || heldKey != null) {
      return;
    }
    if (!_claim(event)) {
      // Even a disabled child owns this part of the row. If a parent
      // recognizer wins, it must not interpret the tap as a semantics action.
      pointer = event;
      cancelled = true;
      return;
    }
    if (!enabled) return;
    pointer = event;
    start = event.position;
    cancelled = false;
    _begin(event.localPosition);
  }

  void _begin(Offset origin) {
    _requestCover();
    final centered = widget.centered || widget.region == InkRegion.inline;
    _motion.press(this, centered ? null : origin, reduced);
    _shape();
    widget.onHighlightChanged?.call(true);
  }

  void _shape() {
    if (widget.segmented) {
      _motion.roundRow(this, _motion.pressed || focused, reduced);
    }
  }

  void _move(PointerMoveEvent event) {
    if (event.pointer != pointer?.pointer || cancelled) return;
    if (_leftTarget(event, start, context.size!)) _cancel();
  }

  void _cancel() {
    if (cancelled || pointer == null) return;
    cancelled = true;
    _end();
  }

  void _end() {
    if (!_motion.pressed) return;
    _motion.release();
    _shape();
    widget.onHighlightChanged?.call(false);
  }

  void _up(PointerEvent event) {
    if (event.pointer != pointer?.pointer) return;
    _end();
    // The gesture recognizer resolves after the raw pointer up. Keep a
    // cancelled press cancelled until the rest of this dispatch completes.
    Future.microtask(() {
      if (pointer?.pointer == event.pointer) {
        pointer = null;
        cancelled = false;
      }
    });
  }

  void _activate() {
    if (cancelled || heldKey != null) return;
    final down = pointer;
    if (down != null && widget.mouseClicks?.accept(down) == false) return;
    if (pointer == null) {
      // A semantics action does not send a pointer event.
      _begin(context.size!.center(Offset.zero));
      _end();
    }
    widget.onTap?.call();
  }

  KeyEventResult _key(FocusNode node, KeyEvent event) {
    if (!node.hasPrimaryFocus || widget.onTap == null || pointer != null) {
      return KeyEventResult.ignored;
    }
    final key = event.logicalKey;
    if (key != LogicalKeyboardKey.enter &&
        key != LogicalKeyboardKey.numpadEnter &&
        key != LogicalKeyboardKey.space) {
      return KeyEventResult.ignored;
    }
    if (event is KeyDownEvent && heldKey == null) {
      final keyboard = HardwareKeyboard.instance;
      if (event.synthesized ||
          keyboard.isControlPressed ||
          keyboard.isAltPressed ||
          keyboard.isMetaPressed ||
          keyboard.isShiftPressed) {
        return KeyEventResult.ignored;
      }
      heldKey = key;
      _begin(context.size!.center(Offset.zero));
    } else if (event is KeyUpEvent && heldKey == key) {
      heldKey = null;
      _end();
      if (!event.synthesized) widget.onTap?.call();
    }
    return KeyEventResult.handled;
  }

  void _focus(bool value) {
    if (!value && heldKey != null) {
      heldKey = null;
      _end();
    }
    focused = value;
    _shape();
    _stateLayer();
    widget.onFocusChange?.call(value);
  }

  void _hover(bool value) {
    if (value) _requestCover();
    hovered = value;
    _stateLayer();
    widget.onHover?.call(value);
  }

  void _stateLayer() {
    _motion.highlight(
      this,
      hovered: hovered && widget.showHover,
      focused: focused,
      reduced: reduced,
      art: widget.artwork,
    );
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) _motion.snap();
  }

  @override
  void didUpdateWidget(IeyInk old) {
    super.didUpdateWidget(old);
    if (old.segmented != widget.segmented) {
      _motion.roundRow(
        this,
        widget.segmented && (_motion.pressed || focused),
        true,
      );
    }
    if (widget.artworkUrl != old.artworkUrl) {
      requestedCover = null;
      coverInk = null;
      if (hovered) _requestCover();
    }
    if (!enabled && (old.onTap != null || old.onLongPress != null)) {
      _motion.clear();
      hovered = focused = cancelled = false;
      pointer = null;
      heldKey = null;
    }
  }

  @override
  void dispose() {
    _motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final ink =
        widget.accent ??
        coverInk ??
        context.dependOnInheritedWidgetOfExactType<_RowAccent>()?.color ??
        (widget.artwork ? scheme.primary : scheme.onSurface);
    // Only Pages.kt's SegmentedListItem supplies a LocalRippleConfiguration
    // to nested controls. Other artwork accents belong to the row itself.
    Widget content = widget.segmented
        ? _RowAccent(ink, child: widget.child)
        : widget.child;
    if (widget.region == InkRegion.inline) {
      content = ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 32),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 8),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [Flexible(child: content)],
          ),
        ),
      );
    }
    content = CustomPaint(
      foregroundPainter: _InkLayer(
        _motion,
        widget.region,
        widget.inset,
        widget.borderRadius,
        widget.customBorder,
        Directionality.of(context),
        ink,
        widget.artwork ? scheme.onSurface : ink,
      ),
      child: content,
    );
    if (widget.region == InkRegion.inline) {
      content = ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 48),
        child: Align(
          alignment: AlignmentDirectional.centerStart,
          widthFactor: 1,
          heightFactor: 1,
          child: content,
        ),
      );
    }
    // The foreground painter owns all state layers. Keeping a second,
    // transparent InkWell here would also animate a Material underneath it.
    return Focus(
      focusNode: widget.focusNode,
      canRequestFocus: enabled,
      onFocusChange: _focus,
      onKeyEvent: _key,
      child: MouseRegion(
        onEnter: enabled ? (_) => _hover(true) : null,
        onExit: enabled ? (_) => _hover(false) : null,
        child: Listener(
          onPointerDown: _down,
          onPointerMove: _move,
          onPointerUp: _up,
          onPointerCancel: _up,
          child: GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: widget.onTap == null ? null : _activate,
            onTapCancel: enabled && widget.onLongPress == null ? _cancel : null,
            onSecondaryTap: widget.onSecondaryTap,
            onSecondaryTapUp: widget.onSecondaryTapUp,
            onLongPress: widget.onLongPress == null
                ? null
                : () {
                    if (!cancelled) widget.onLongPress!();
                  },
            child: content,
          ),
        ),
      ),
    );
  }
}

class _Indication extends ChangeNotifier {
  final waves = <PressWave>[];
  AnimationController? _state;
  AnimationController? _row;
  double _rowTarget = 0;
  double get rounding => _row?.value ?? 0;
  bool hoverLayer = false;
  double target = 0;
  double get alpha => _state?.value ?? 0;
  bool pressed = false;

  // Pages.kt clips the row and its neutral art hover to the group outline.
  // The SegmentedListItem inside it rounds only its own indication.
  void roundRow(TickerProvider vsync, bool active, bool reduced) {
    final end = active ? 1.0 : 0.0;
    if (_rowTarget == end) return;
    _rowTarget = end;
    final row = _row ??= AnimationController.unbounded(vsync: vsync)
      ..addListener(notifyListeners);
    if (reduced) {
      row.value = end;
    } else {
      row.animateWith(
        SpringSimulation(
          Springs.expressiveFastSpatial,
          row.value,
          end,
          row.velocity,
          snapToEnd: true,
        ),
      );
    }
  }

  void highlight(
    TickerProvider vsync, {
    required bool hovered,
    required bool focused,
    required bool reduced,
    bool art = false,
  }) {
    final focus =
        !hovered &&
        focused &&
        FocusManager.instance.highlightMode == FocusHighlightMode.traditional;
    final value = hovered
        ? .08
        : focus
        ? .1
        : 0.0;
    if (value == target) return;
    if (value != 0) hoverLayer = hovered;
    target = value;
    final state = _state ??= AnimationController(vsync: vsync)
      ..addListener(notifyListeners);
    final time = art && !focus
        ? (value == 0 ? 55 : 85)
        : focus
        ? 45
        : 15;
    state.animateTo(
      value,
      duration: reduced ? Duration.zero : Duration(milliseconds: time),
      curve: art && !focus ? Curves.fastOutSlowIn : Curves.linear,
    );
  }

  void press(TickerProvider vsync, Offset? origin, bool reduced) {
    if (pressed) release();
    pressed = true;
    if (!reduced) {
      final wave = PressWave(vsync, origin);
      waves.add(wave);
      wave.progress
        ..addListener(notifyListeners)
        ..addStatusListener((_) {
          if (wave.progress.value == 1) {
            waves.remove(wave);
            wave.dispose();
            notifyListeners();
          }
        });
    }
    notifyListeners();
  }

  void release() {
    if (!pressed) return;
    pressed = false;
    if (waves.isNotEmpty) waves.last.release();
    notifyListeners();
  }

  void snap() {
    _state?.value = target;
    _row?.value = _rowTarget;
    for (final wave in waves) {
      wave.dispose();
    }
    waves.clear();
    notifyListeners();
  }

  void clear() {
    pressed = false;
    target = 0;
    _rowTarget = 0;
    snap();
  }

  @override
  void dispose() {
    for (final wave in waves) {
      wave.dispose();
    }
    _state?.dispose();
    _row?.dispose();
    super.dispose();
  }
}

class _InkLayer extends CustomPainter {
  _InkLayer(
    this.motion,
    this.region,
    this.inset,
    this.corners,
    this.shape,
    this.direction,
    this.ink,
    this.highlight,
  ) : super(repaint: motion);
  final _Indication motion;
  final InkRegion region;
  final EdgeInsets inset;
  final BorderRadius corners;
  final ShapeBorder? shape;
  final TextDirection direction;
  final Color ink, highlight;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty ||
        (motion.waves.isEmpty && !motion.pressed && motion.alpha == 0)) {
      return;
    }
    final bounds = inset.deflateRect(Offset.zero & size);
    if (bounds.isEmpty) return;
    var area = bounds;
    canvas.save();
    switch (region) {
      case InkRegion.surface:
        if (shape != null) {
          canvas.clipPath(
            shape!.getOuterPath(bounds, textDirection: direction),
          );
        } else if (corners != BorderRadius.zero) {
          canvas.clipRRect(corners.toRRect(bounds));
        } else {
          canvas.clipRect(bounds);
        }
      case InkRegion.menu:
        canvas.clipPath(
          const MenuFeedbackShape().getOuterPath(
            bounds,
            textDirection: direction,
          ),
        );
      case InkRegion.inline:
        canvas.clipRRect(
          RRect.fromRectAndRadius(area, Radius.circular(size.height / 2)),
        );
    }
    void paintHighlight() {
      canvas.drawRect(
        area,
        Paint()..color = highlight.withValues(alpha: motion.alpha),
      );
    }

    if (motion.hoverLayer && motion.alpha != 0) paintHighlight();
    if (motion.rounding > 0) {
      final radius = BorderRadius.lerp(
        corners,
        BorderRadius.circular(16),
        motion.rounding,
      )!;
      canvas.clipRRect(radius.toRRect(bounds));
    }
    if (!motion.hoverLayer && motion.alpha != 0) paintHighlight();
    if (motion.pressed && motion.waves.isEmpty) {
      canvas.drawRect(area, Paint()..color = ink.withValues(alpha: .1));
    }
    for (final wave in motion.waves) {
      wave.paint(canvas, area, ink);
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_InkLayer old) =>
      old.motion != motion ||
      old.corners != corners ||
      old.shape != shape ||
      old.direction != direction ||
      old.region != region ||
      old.inset != inset ||
      old.ink != ink ||
      old.highlight != highlight;
}

/// Keep the full hit target. Only the centred 36dp circle is highlighted.
class QuietIconButton extends StatelessWidget {
  const QuietIconButton({
    super.key,
    required this.onPressed,
    required this.icon,
    required this.tooltip,
    this.size = 48,
    this.iconSize = 24,
    this.foreground,
    this.selectedColor,
    this.isSelected,
    this.selectedIcon,
  });

  final VoidCallback? onPressed;
  final Widget icon;
  final String tooltip;
  final double size, iconSize;
  final Color? foreground, selectedColor;
  final bool? isSelected;
  final Widget? selectedIcon;

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    final active = isSelected == true;
    final color = onPressed == null
        ? c.onSurface.withValues(alpha: .38)
        : foreground ?? (active ? c.primary : c.onSurface);
    // Keep the state layer smaller than the accessible pointer target.
    final side = math.min(36.0, size);
    return SizedBox.square(
      dimension: size,
      child: Center(
        child: Tooltip(
          message: tooltip,
          excludeFromSemantics: true,
          child: IconButton(
            onPressed: onPressed,
            isSelected: isSelected,
            selectedIcon: selectedIcon == null
                ? null
                : Semantics(label: tooltip, child: selectedIcon),
            iconSize: iconSize,
            style: IconButton.styleFrom(
              backgroundColor: selectedColor ?? Colors.transparent,
              foregroundColor: color,
              disabledForegroundColor: c.onSurface.withValues(alpha: .38),
              fixedSize: Size.square(side),
              minimumSize: Size.square(side),
              padding: EdgeInsets.zero,
              visualDensity: VisualDensity.standard,
              tapTargetSize: MaterialTapTargetSize.padded,
              shape: const CircleBorder(),
            ),
            icon: Semantics(label: tooltip, child: icon),
          ),
        ),
      ),
    );
  }
}
