import 'package:material_ui/material_ui.dart';

/// Material primary tabs, shared by search and detail pages. Keep the
/// indicator in sync when a "view all" button changes the section.
class FacetTabs<T> extends StatefulWidget {
  const FacetTabs(
    this.labels,
    this.active,
    this.choose, {
    super.key,
    this.fill = false,
    this.labelStyle,
    this.colors,
    this.labelPadding,
  });
  final bool fill;
  final TextStyle? labelStyle;
  final ColorScheme? colors;
  final double? labelPadding;
  final Map<T, String> labels;
  final T active;
  final ValueChanged<T> choose;
  @override
  State<FacetTabs<T>> createState() => _TabsState<T>();
}

class _TabsState<T> extends State<FacetTabs<T>> with TickerProviderStateMixin {
  TabController? controller;
  bool reduced = false;
  void configure() {
    final keys = widget.labels.keys.toList();
    final index = keys.indexOf(widget.active);
    if (controller == null || controller!.length != keys.length) {
      controller?.dispose();
      controller = TabController(
        length: keys.length,
        initialIndex: index,
        vsync: this,
        animationDuration: reduced
            ? Duration.zero
            : const Duration(milliseconds: 250),
      );
    } else if (index != controller!.index) {
      controller!.animateTo(index);
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (reduced != MediaQuery.disableAnimationsOf(context)) {
      reduced = !reduced;
      controller?.dispose();
      controller = null;
    }
    configure();
  }

  @override
  void didUpdateWidget(FacetTabs<T> old) {
    super.didUpdateWidget(old);
    configure();
  }

  @override
  void dispose() {
    controller?.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final fill =
          widget.fill &&
          box.maxWidth >=
              58 *
                  widget.labels.length *
                  MediaQuery.textScalerOf(context).scale(14) /
                  14;
      final theme = Theme.of(context);
      final colors = widget.colors ?? theme.colorScheme;
      final style = widget.labelStyle ?? theme.textTheme.titleSmall!;
      return TabBar(
        controller: controller,
        isScrollable: !fill,
        tabAlignment: fill ? TabAlignment.fill : TabAlignment.start,
        dividerHeight: 0,
        dividerColor: Colors.transparent,
        labelColor: colors.onSurface,
        unselectedLabelColor: colors.onSurfaceVariant,
        indicatorColor: colors.primary,
        labelStyle: style.copyWith(fontWeight: FontWeight.w600),
        unselectedLabelStyle: style.copyWith(fontWeight: FontWeight.w400),
        labelPadding: EdgeInsets.symmetric(
          horizontal: widget.labelPadding ?? (fill ? 6 : 18),
        ),
        onTap: (i) => widget.choose(widget.labels.keys.elementAt(i)),
        tabs: [for (final label in widget.labels.values) Tab(text: label)],
      );
    },
  );
}
