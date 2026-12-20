import 'package:material_ui/material_ui.dart';

MenuThemeData ieyMenuTheme(ColorScheme colors) => MenuThemeData(
  style: MenuStyle(
    visualDensity: VisualDensity.standard,
    backgroundColor: WidgetStatePropertyAll(colors.surfaceContainerHighest),
    elevation: const WidgetStatePropertyAll(8),
    surfaceTintColor: const WidgetStatePropertyAll(Colors.transparent),
    shape: const WidgetStatePropertyAll(
      RoundedRectangleBorder(
        borderRadius: BorderRadius.all(Radius.circular(16)),
      ),
    ),
  ),
);

/// Desktop DropdownMenu owns the dismissal click. Passing it through can
/// start a track or toggle a heart underneath the disappearing popup.
class IeyMenuAnchor extends StatefulWidget {
  const IeyMenuAnchor({
    super.key,
    required this.builder,
    required this.menuChildren,
    this.controller,
    this.style,
    this.alignmentOffset = Offset.zero,
  });

  final MenuAnchorChildBuilder builder;
  final List<Widget> menuChildren;
  final IeyMenuController? controller;
  final MenuStyle? style;
  final Offset alignmentOffset;

  @override
  State<IeyMenuAnchor> createState() => _MenuAnchorState();
}

class IeyMenuController extends MenuController {
  final _barrier = OverlayPortalController();

  @override
  void open({Offset? position}) {
    // Put the pointer barrier below the native menu in the same overlay.
    // Consuming the tap alone doesn't stop raw hover or down feedback.
    if (!isOpen) _barrier.show();
    super.open(position: position);
  }
}

class _MenuAnchorState extends State<IeyMenuAnchor> {
  late final _local = IeyMenuController();

  @override
  Widget build(BuildContext context) {
    final menu = widget.controller ?? _local;
    return OverlayPortal(
      controller: menu._barrier,
      overlayChildBuilder: (_) => const Positioned.fill(
        child: MouseRegion(hitTestBehavior: HitTestBehavior.opaque),
      ),
      // The barrier, the menu and the trigger's Tooltip each publish an
      // overlay traversal parent. Merging them detaches the other overlays
      // from the macOS accessibility tree.
      child: Semantics(
        container: true,
        explicitChildNodes: true,
        child: MenuAnchor(
          controller: menu,
          style: widget.style,
          alignmentOffset: widget.alignmentOffset,
          animated: !MediaQuery.disableAnimationsOf(context),
          consumeOutsideTap: true,
          onClose: menu._barrier.hide,
          menuChildren: widget.menuChildren,
          builder: (context, menu, child) => Semantics(
            container: true,
            explicitChildNodes: true,
            child: widget.builder(context, menu, child),
          ),
        ),
      ),
    );
  }
}

/// The selectable rows used by the Compose date, ordering and play-mode menus.
/// Leave focus traversal, keyboard selection and dismissal to MenuAnchor.
class ChoiceMenuItem extends StatelessWidget {
  const ChoiceMenuItem({
    super.key,
    required this.selected,
    required this.label,
    required this.onPressed,
    this.leading,
    this.closeOnActivate = true,
  });

  final bool selected, closeOnActivate;
  final String label;
  final Widget? leading;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    return Semantics(
      selected: selected,
      inMutuallyExclusiveGroup: true,
      child: MenuItemButton(
        onPressed: onPressed,
        closeOnActivate: closeOnActivate,
        style: MenuItemButton.styleFrom(
          foregroundColor: selected ? c.onTertiaryContainer : c.onSurface,
          overlayColor: Colors.transparent,
          backgroundColor: selected ? c.tertiaryContainer : Colors.transparent,
          iconColor: selected ? c.onTertiaryContainer : c.onSurfaceVariant,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(selected ? 12 : 4),
          ),
        ),
        leadingIcon: SizedBox.square(
          dimension: 20,
          child: selected ? const Icon(Icons.check_rounded, size: 20) : leading,
        ),
        child: Text(label),
      ),
    );
  }
}
