import 'package:material_ui/material_ui.dart';

/// Material primary tabs, shared by search and detail pages. Keep the
/// indicator in sync when a "view all" button changes the section.
class FacetTabs<T> extends StatefulWidget {
  const FacetTabs(this.labels, this.active, this.choose, {super.key});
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
  Widget build(BuildContext context) => TabBar(
    controller: controller,
    isScrollable: true,
    tabAlignment: TabAlignment.start,
    dividerHeight: 0,
    dividerColor: Colors.transparent,
    labelPadding: const EdgeInsets.symmetric(horizontal: 16),
    onTap: (i) => widget.choose(widget.labels.keys.elementAt(i)),
    tabs: [for (final label in widget.labels.values) Tab(text: label)],
  );
}
