import 'package:material_ui/material_ui.dart';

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
    this.statesController,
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
  final WidgetStatesController? statesController;
  final bool radio, selected;

  @override
  State<ActionButton> createState() => _ActionState();
}

class _ActionState extends State<ActionButton> {
  WidgetStatesController? _local;
  bool pressed = false;

  WidgetStatesController radioStates() {
    final states = WidgetStatesController();
    states.listenForMotion(context, () {
      final next = states.value.contains(WidgetState.pressed);
      if (next != pressed) setState(() => pressed = next);
    });
    return states;
  }

  @override
  void dispose() {
    _local?.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    final radio = widget.radio;
    final checked = widget.selected;
    final ink =
        widget.ink ?? (radio && checked ? c.onPrimary : c.onSecondaryContainer);
    final fill =
        widget.fill ??
        (radio
            ? checked
                  ? c.primary
                  : c.onSecondaryContainer.withValues(alpha: .10)
            : c.secondaryContainer.withValues(alpha: .88));
    final normal = widget.corners ?? BorderRadius.circular(widget.size / 2);
    final controller =
        widget.statesController ?? (radio ? (_local ??= radioStates()) : null);
    final button = Tooltip(
      message: widget.tooltip,
      excludeFromSemantics: true,
      child: IconButton.filledTonal(
        statesController: controller,
        onPressed: widget.onPressed,
        isSelected: checked ? true : null,
        iconSize: radio ? 24 : widget.size * .48,
        style:
            IconButton.styleFrom(
              fixedSize: Size.square(widget.size),
              minimumSize: Size.square(widget.size),
              visualDensity: VisualDensity.standard,
              tapTargetSize: MaterialTapTargetSize.shrinkWrap,
              foregroundColor: ink,
              backgroundColor: fill,
              disabledForegroundColor:
                  (radio ? c.onSecondaryContainer : c.onSurface).withValues(
                    alpha: .38,
                  ),
              disabledBackgroundColor: radio
                  ? fill
                  : widget.disabledFill ?? c.onSurface.withValues(alpha: .1),
              padding: EdgeInsets.zero,
            ).copyWith(
              shape: WidgetStateProperty.resolveWith(
                (states) => RoundedRectangleBorder(
                  borderRadius: checked || states.contains(WidgetState.pressed)
                      ? BorderRadius.circular(radio ? 14 : 8)
                      : normal,
                ),
              ),
            ),
        icon: Semantics(label: widget.tooltip, child: widget.icon),
      ),
    );
    if (!radio) return button;
    return SpringProgress(
      active: pressed,
      spring: Springs.expressiveFastSpatial,
      rebound: true,
      builder: (_, amount, button) => Transform.scale(
        scale: 1 - amount * .10,
        transformHitTests: false,
        child: button,
      ),
      child: button,
    );
  }
}
