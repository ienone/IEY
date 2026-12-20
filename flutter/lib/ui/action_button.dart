import 'package:material_ui/material_ui.dart';

import 'iey_ink.dart';
import 'motion.dart';

/// Desktop Action in Controls.kt. The quiet variant has its own smaller
/// indication; a filled button changes the outline of its entire surface.
class ActionButton extends StatefulWidget {
  const ActionButton({
    super.key,
    required this.tooltip,
    required this.icon,
    required this.onPressed,
    this.size = 48,
    this.ink,
    this.fill,
    this.corners,
    this.onPressChange,
    this.radio = false,
    this.selected = false,
    this.disabledFill,
  });
  final String tooltip;
  final Widget icon;
  final VoidCallback? onPressed;
  final double size;
  final Color? ink, fill, disabledFill;
  final BorderRadius? corners;
  final ValueChanged<bool>? onPressChange;
  final bool radio, selected;

  @override
  State<ActionButton> createState() => _ActionState();
}

class _ActionState extends State<ActionButton> {
  bool pressed = false;

  void press(bool value) {
    if (pressed == value) return;
    setState(() => pressed = value);
    widget.onPressChange?.call(value);
  }

  @override
  void didUpdateWidget(ActionButton old) {
    super.didUpdateWidget(old);
    if (pressed && widget.onPressed == null) {
      pressed = false;
      widget.onPressChange?.call(false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    final radio = widget.radio;
    final checked = widget.selected;
    final enabled = widget.onPressed != null;
    final ink =
        widget.ink ?? (radio && checked ? c.onPrimary : c.onSecondaryContainer);
    final fill =
        widget.fill ??
        (radio
            ? checked
                  ? c.primary
                  : c.onSecondaryContainer.withValues(alpha: .10)
            : c.secondaryContainer.withValues(alpha: .88));
    final from = widget.corners ?? BorderRadius.circular(widget.size / 2);
    final to = BorderRadius.circular(radio ? 14 : 8);
    final surface = SpringProgress(
      active: pressed || checked,
      spring: radio
          ? Springs.expressiveFastSpatial
          : Springs.expressiveDefaultEffects,
      rebound: radio,
      child: IconTheme.merge(
        data: IconThemeData(
          size: radio ? 24 : widget.size * .48,
          color: enabled
              ? ink
              : (radio ? c.onSecondaryContainer : c.onSurface).withValues(
                  alpha: .38,
                ),
        ),
        child: widget.icon,
      ),
      builder: (context, amount, icon) {
        final corners = BorderRadius.lerp(from, to, amount)!;
        return IeyInk(
          onTap: widget.onPressed,
          onHighlightChanged: press,
          accent: ink,
          borderRadius: corners,
          child: Container(
            width: widget.size,
            height: widget.size,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              borderRadius: corners,
              color: enabled || radio
                  ? fill
                  : widget.disabledFill ?? c.onSurface.withValues(alpha: .1),
            ),
            child: icon,
          ),
        );
      },
    );
    return Tooltip(
      message: widget.tooltip,
      excludeFromSemantics: true,
      child: Semantics(
        label: widget.tooltip,
        button: true,
        enabled: enabled,
        selected: checked ? true : null,
        child: radio
            ? SpringProgress(
                active: pressed,
                spring: Springs.expressiveFastSpatial,
                rebound: true,
                child: surface,
                builder: (_, amount, button) => Transform.scale(
                  scale: 1 - amount * .10,
                  transformHitTests: false,
                  child: button,
                ),
              )
            : surface,
      ),
    );
  }
}
