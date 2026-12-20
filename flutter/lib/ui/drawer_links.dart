import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

/// A non-modal group of destinations. The surrounding page owns scrolling
/// so a long playlist never pushes the main destinations off screen.
class DrawerLinks extends StatelessWidget {
  const DrawerLinks({
    super.key,
    required this.destinations,
    required this.selected,
    required this.onSelect,
  });
  final List<NavigationDrawerDestination> destinations;
  final int? selected;
  final ValueChanged<int> onSelect;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final height = math.max(
      56.0,
      16 + MediaQuery.textScalerOf(context).scale(20),
    );
    return SizedBox(
      height: height * destinations.length,
      child: DrawerTheme(
        data: const DrawerThemeData(shape: RoundedRectangleBorder()),
        child: NavigationDrawerTheme(
          data: theme.navigationDrawerTheme.copyWith(
            tileHeight: height,
            indicatorSize: Size(double.infinity, height),
          ),
          child: NavigationDrawer(
            key: MediaQuery.disableAnimationsOf(context)
                ? ValueKey(selected)
                : null,
            tilePadding: EdgeInsets.zero,
            backgroundColor: Colors.transparent,
            elevation: 0,
            indicatorShape: const StadiumBorder(),
            selectedIndex: selected,
            onDestinationSelected: onSelect,
            children: destinations,
          ),
        ),
      ),
    );
  }
}
