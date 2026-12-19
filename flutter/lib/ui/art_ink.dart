import 'package:material_ui/material_ui.dart';

/// InkWell's built-in hover is underneath opaque images. Hover.kt paints over
/// the whole tile, including its art, while its menu and heart stay clickable.
class ArtInk extends StatefulWidget {
  const ArtInk({
    super.key,
    required this.child,
    required this.onTap,
    this.onLongPress,
    this.onSecondaryTapUp,
    this.onHighlightChanged,
    this.onHover,
    this.onFocusChange,
    this.focusNode,
    this.borderRadius = BorderRadius.zero,
    this.accent,
  });
  final Widget child;
  final VoidCallback? onTap, onLongPress;
  final GestureTapUpCallback? onSecondaryTapUp;
  final ValueChanged<bool>? onHover, onFocusChange, onHighlightChanged;
  final FocusNode? focusNode;
  final BorderRadius borderRadius;
  final Color? accent;

  @override
  State<ArtInk> createState() => _ArtInkState();
}

class _ArtInkState extends State<ArtInk> with SingleTickerProviderStateMixin {
  AnimationController? opacity;
  bool inside = false;
  bool get enabled => widget.onTap != null || widget.onLongPress != null;
  void hover(bool value) {
    if (inside == value) return;
    widget.onHover?.call(value);
    setState(() => inside = value);
    final controller = opacity ??= AnimationController(vsync: this);
    if (MediaQuery.disableAnimationsOf(context)) {
      controller.value = value ? 1 : 0;
    } else {
      controller.animateTo(
        value ? 1 : 0,
        duration: Duration(milliseconds: value ? 85 : 55),
        curve: Curves.fastOutSlowIn,
      );
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (MediaQuery.disableAnimationsOf(context) &&
        opacity?.isAnimating == true) {
      opacity!.value = inside ? 1 : 0;
    }
  }

  @override
  void dispose() {
    opacity?.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    return CustomPaint(
      foregroundPainter: enabled && opacity != null
          ? _Highlight(opacity!, c.onSurface, widget.borderRadius)
          : null,
      child: InkWell(
        focusNode: widget.focusNode,
        onHover: hover,
        onHighlightChanged: widget.onHighlightChanged,
        onFocusChange: widget.onFocusChange,
        onTap: widget.onTap,
        onSecondaryTapUp: widget.onSecondaryTapUp,
        onLongPress: widget.onLongPress,
        hoverColor: Colors.transparent,
        splashColor: (widget.accent ?? c.primary).withValues(alpha: .12),
        borderRadius: widget.borderRadius,
        child: widget.child,
      ),
    );
  }
}

class _Highlight extends CustomPainter {
  _Highlight(this.strength, this.ink, this.corners) : super(repaint: strength);
  final Animation<double> strength;
  final Color ink;
  final BorderRadius corners;

  @override
  void paint(Canvas canvas, Size size) {
    if (strength.value <= 0) return;
    canvas.drawRRect(
      corners.toRRect(Offset.zero & size),
      Paint()..color = ink.withValues(alpha: .08 * strength.value),
    );
  }

  @override
  bool shouldRepaint(_Highlight old) =>
      old.strength != strength || old.corners != corners || old.ink != ink;
}
