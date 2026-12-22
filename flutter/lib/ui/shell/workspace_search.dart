import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/catalog_search.dart';
import '../../core/native.dart' show parseInvitation;
import '../../core/preferences.dart';
import '../discovery/search.dart';
import 'navigation.dart';

/// The text field follows history. Each visit retains its own query and pages.
class WorkspaceSearch {
  WorkspaceSearch(
    this.catalog,
    this.prefs, {
    required this.entry,
    required this.start,
    required this.visit,
    required this.together,
  });

  final Catalog catalog;
  final Preferences prefs;
  final PageVisit Function() entry;
  final VoidCallback start;
  final ValueChanged<Destination> visit;
  final ValueChanged<String> together;
  final controller = TextEditingController();
  final focus = FocusNode();
  bool _disposed = false;

  SearchVisit get current {
    final active = entry();
    return active.remember(() => SearchVisit(catalog, active.page.search));
  }

  void sync() {
    final value = entry().page.kind == 'search' ? current.query : '';
    if (controller.text == value) return;
    controller.value = TextEditingValue(
      text: value,
      selection: TextSelection.collapsed(offset: value.length),
    );
  }

  void change(String value) {
    if (entry().page.kind != 'search') start();
    current.search(value);
  }

  void submit(String raw) {
    focus.unfocus();
    final query = raw.trim();
    if (query.isEmpty) return change('');
    final shared = musicLink(query);
    if (shared != null) return visit(shared);
    if (parseInvitation(query) != null) {
      return together(query);
    }
    prefs.remember(query);
    change(query);
    sync();
  }

  void open() {
    if (entry().page.kind != 'search') change('');
    final target = entry();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_disposed || entry() != target) return;
      focus.requestFocus();
      controller.selection = TextSelection(
        baseOffset: 0,
        extentOffset: controller.text.length,
      );
    });
    WidgetsBinding.instance.scheduleFrame();
  }

  void dispose() {
    _disposed = true;
    controller.dispose();
    focus.dispose();
  }
}
