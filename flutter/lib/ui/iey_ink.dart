import 'dart:math' as math;

import 'package:flutter/gestures.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'artwork_theme.dart' show artworkInkColor;
import 'ripple.dart';

/// The effect can occupy a smaller area than the pointer / accessibility target.
/// These correspond to QuietIconButton, IeyMenuItem and InlineAction in Controls.kt.
enum InkRegion { surface, quiet, menu, inline }

class IeyInk extends StatefulWidget {
  const IeyInk({
    super.key,
    required this.child,
    required this.onTap,
    this.onLongPress,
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
    this.artworkUrl,
    this.showHover = true,
    this.centered = false,
    this.inset = EdgeInsets.zero,
  });

  /// A nested Material control has its own recognizer and state layer.
  static void claimPointer(PointerDownEvent event) {
    _IeyInkState._handled[event.original ?? event] = true;
  }

  final Widget child;
  final VoidCallback? onTap, onLongPress, onSecondaryTap;
  final GestureTapUpCallback? onSecondaryTapUp;
  final ValueChanged<bool>? onHover, onFocusChange, onHighlightChanged;
  final FocusNode? focusNode;
  final BorderRadius borderRadius;
  final ShapeBorder? customBorder;
  final Color? accent;
  final InkRegion region;
  final bool artwork, centered, showHover;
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
  // Flutter dispatches the same pointer down from the innermost target out.
  // A heart, cover or overflow button inside a song row owns its own wave.
  static final _handled = Expando<bool>();
  final _motion = _Indication();
  bool hovered = false, focused = false, reduced = false;
  bool cancelled = false;
  int? pointer;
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
    final original = event.original ?? event;
    if (_handled[original] == true) {
      // Even a disabled child owns this part of the row. If a parent
      // recognizer wins, it must not interpret the tap as a semantics action.
      pointer = event.pointer;
      cancelled = true;
      return;
    }
    IeyInk.claimPointer(event);
    if (!enabled) return;
    pointer = event.pointer;
    start = event.position;
    cancelled = false;
    _begin(event.localPosition);
  }

  void _begin(Offset origin) {
    _requestCover();
    final centered =
        widget.centered ||
        widget.region == InkRegion.quiet ||
        widget.region == InkRegion.inline;
    _motion.press(this, centered ? null : origin, reduced);
    widget.onHighlightChanged?.call(true);
  }

  void _move(PointerMoveEvent event) {
    if (event.pointer != pointer || cancelled) return;
    final bounds = Offset.zero & context.size!;
    final padding = event.kind == PointerDeviceKind.touch ? kTouchSlop : 0.0;
    if (!bounds.inflate(padding).contains(event.localPosition) ||
        (event.kind == PointerDeviceKind.touch &&
            (event.position - start).distanceSquared >
                kTouchSlop * kTouchSlop)) {
      _cancel();
    }
  }

  void _cancel() {
    if (cancelled || pointer == null) return;
    cancelled = true;
    _end();
  }

  void _end() {
    if (!_motion.pressed) return;
    _motion.release();
    widget.onHighlightChanged?.call(false);
  }

  void _up(PointerEvent event) {
    if (event.pointer != pointer) return;
    _end();
    // The gesture recognizer resolves after the raw pointer up. Keep a
    // cancelled press cancelled until the rest of this dispatch completes.
    Future.microtask(() {
      if (pointer == event.pointer) {
        pointer = null;
        cancelled = false;
      }
    });
  }

  void _activate() {
    if (cancelled || heldKey != null) return;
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
    final keyboard =
        focused &&
        FocusManager.instance.highlightMode == FocusHighlightMode.traditional;
    _motion.highlight(
      this,
      hovered && widget.showHover
          ? .08
          : keyboard
          ? .1
          : 0,
      reduced: reduced,
      art: widget.artwork,
      focus: !hovered && keyboard,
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
    Widget content = widget.artwork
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
  double target = 0;
  double get alpha => _state?.value ?? 0;
  bool pressed = false;

  void highlight(
    TickerProvider vsync,
    double value, {
    required bool art,
    required bool focus,
    required bool reduced,
  }) {
    if (value == target) return;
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
    for (final wave in waves) {
      wave.dispose();
    }
    waves.clear();
    notifyListeners();
  }

  void clear() {
    pressed = false;
    target = 0;
    snap();
  }

  @override
  void dispose() {
    for (final wave in waves) {
      wave.dispose();
    }
    _state?.dispose();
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
      case InkRegion.quiet:
        area = Rect.fromCircle(
          center: bounds.center,
          radius: math.min(18, size.shortestSide / 2),
        );
        canvas.clipRRect(
          RRect.fromRectAndRadius(area, const Radius.circular(18)),
        );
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
    if (motion.alpha != 0) {
      canvas.drawRect(
        area,
        Paint()..color = highlight.withValues(alpha: motion.alpha),
      );
    }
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
    return Tooltip(
      message: tooltip,
      excludeFromSemantics: true,
      child: Semantics(
        label: tooltip,
        button: true,
        enabled: onPressed != null,
        selected: isSelected,
        child: IeyInk(
          region: InkRegion.quiet,
          onTap: onPressed,
          child: SizedBox.square(
            dimension: size,
            child: Center(
              child: Container(
                width: 36,
                height: 36,
                decoration: selectedColor == null
                    ? null
                    : BoxDecoration(
                        shape: BoxShape.circle,
                        color: selectedColor,
                      ),
                alignment: Alignment.center,
                child: IconTheme.merge(
                  data: IconThemeData(size: iconSize, color: color),
                  child: active ? selectedIcon ?? icon : icon,
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
