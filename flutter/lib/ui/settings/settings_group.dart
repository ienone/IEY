import 'package:material_ui/material_ui.dart';

import '../../core/preferences.dart';
import '../design/glyph.dart';
import '../design/iey_menu.dart';
import '../design/motion.dart';

/// Profile.kt groups adjacent list items. Resolve the outside corners only
/// after conditional rows (history, auto resume, etc.) have been collected.
class SettingsGroup extends StatelessWidget {
  const SettingsGroup(this.title, this.rows, {super.key, this.joined = false});
  final String title;
  final List<Widget> rows;
  final bool joined;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 20, 12, 8),
          child: Semantics(
            header: true,
            child: Text(
              title,
              style: t.textTheme.titleSmall?.copyWith(
                color: c.onSurfaceVariant,
              ),
            ),
          ),
        ),
        if (joined)
          Material(
            color: c.surfaceContainer,
            borderRadius: BorderRadius.circular(20),
            clipBehavior: Clip.antiAlias,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final (i, row) in rows.indexed) ...[
                  if (i > 0) Divider(height: 2, thickness: 2, color: c.surface),
                  row,
                ],
              ],
            ),
          )
        else
          for (final (i, row) in rows.indexed) ...[
            if (i > 0) const SizedBox(height: 2),
            _SegmentSurface(
              first: i == 0,
              last: i == rows.length - 1,
              child: row,
            ),
          ],
      ],
    );
  }
}

/// Profile.kt's SegmentedSettings uses ListItemDefaults.segmentedShapes.
/// A row rounds independently of its neighbours; a single row retains its
/// larger outline on press. The switch itself conveys checked state.
class _SegmentSurface extends StatefulWidget {
  const _SegmentSurface({
    required this.first,
    required this.last,
    required this.child,
  });
  final bool first, last;
  final Widget child;
  @override
  State<_SegmentSurface> createState() => _SegmentState();
}

class _SegmentState extends State<_SegmentSurface> {
  final states = WidgetStatesController();

  @override
  void initState() {
    super.initState();
    states.listenForMotion(context, () => setState(() {}));
  }

  @override
  void dispose() {
    states.dispose();
    super.dispose();
  }

  BorderRadius corners(Set<WidgetState> active) {
    final pressed = active.contains(WidgetState.pressed);
    final focused = active.contains(WidgetState.focused);
    final hovered = active.contains(WidgetState.hovered);
    final single = widget.first && widget.last;
    if (pressed) return BorderRadius.circular(single ? 20 : 16);
    // For checked switches Profile.kt sets selectedShape to the resting shape.
    final checked =
        widget.child is SettingSwitch && (widget.child as SettingSwitch).value;
    if (!checked && focused) return BorderRadius.circular(16);
    if (!checked && hovered) return BorderRadius.circular(12);
    if (single) return BorderRadius.circular(20);
    return BorderRadius.vertical(
      top: Radius.circular(widget.first ? 16 : 4),
      bottom: Radius.circular(widget.last ? 16 : 4),
    );
  }

  @override
  Widget build(BuildContext context) {
    final surface = Theme.of(context).colorScheme.surfaceContainerHigh;
    return TweenAnimationBuilder<BorderRadius?>(
      tween: BorderRadiusTween(end: corners(states.value)),
      duration: MediaQuery.disableAnimationsOf(context)
          ? Duration.zero
          : MotionCurve.fast.duration,
      curve: MotionCurve.fast,
      child: widget.child,
      builder: (context, radius, child) => Material(
        color: surface,
        animationDuration: Duration.zero,
        borderRadius: radius,
        clipBehavior: Clip.antiAlias,
        child: child,
      ),
    );
  }
}

class SettingsRow extends StatelessWidget {
  const SettingsRow(
    this.label, {
    super.key,
    this.detail,
    this.icon,
    this.trailing,
    this.onTap,
  });
  final String label;
  final String? detail;
  final IconData? icon;
  final Widget? trailing;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    return ListTile(
      statesController: context
          .findAncestorStateOfType<_SegmentState>()
          ?.states,
      title: Text(label),
      subtitle: detail == null ? null : Text(detail!),
      titleTextStyle: t.textTheme.bodyLarge,
      subtitleTextStyle: t.textTheme.bodyMedium?.copyWith(
        color: c.onSurfaceVariant,
      ),
      leadingAndTrailingTextStyle: t.textTheme.bodyMedium?.copyWith(
        color: c.onSurfaceVariant,
      ),
      leading: icon == null ? null : Icon(icon, size: 22),
      iconColor: c.onSurfaceVariant,
      minLeadingWidth: 22,
      horizontalTitleGap: 12,
      minTileHeight: detail == null ? 56 : 64,
      minVerticalPadding: 8,
      contentPadding: const EdgeInsets.symmetric(horizontal: 16),
      onTap: onTap,
      trailing: trailing,
    );
  }
}

class SettingSwitch extends StatelessWidget {
  const SettingSwitch(
    this.label,
    this.value,
    this.change, {
    super.key,
    this.detail,
  });
  final String label;
  final String? detail;
  final bool value;
  final ValueChanged<bool> change;
  @override
  Widget build(BuildContext context) => SwitchListTile(
    statesController: context.findAncestorStateOfType<_SegmentState>()?.states,
    value: value,
    onChanged: change,
    title: Text(label),
    subtitle: detail == null ? null : Text(detail!),
    minTileHeight: detail == null ? 56 : 64,
    minVerticalPadding: 8,
    contentPadding: const EdgeInsets.symmetric(horizontal: 16),
    materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
  );
}

class SettingMenu<T> extends StatelessWidget {
  const SettingMenu(
    this.label,
    this.items,
    this.selected,
    this.choose, {
    super.key,
    this.detail,
  });
  final String label;
  final String? detail;
  final Map<T, String> items;
  final T selected;
  final ValueChanged<T> choose;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final narrow = box.maxWidth < MediaQuery.textScalerOf(context).scale(256);
      final value = items[selected] ?? items.values.first;
      return IeyMenuAnchor(
        alignmentOffset: const Offset(0, 2),
        style: const MenuStyle(alignment: Alignment.bottomRight),
        menuChildren: [
          for (final option in items.entries)
            MenuItemButton(
              onPressed: () => choose(option.key),
              trailingIcon: option.key == selected
                  ? const Icon(Icons.check_rounded, size: 20)
                  : const SizedBox(width: 20),
              child: Text(option.value),
            ),
        ],
        builder: (_, menu, _) => SettingsRow(
          label,
          detail: narrow ? [?detail, value].join('\n') : detail,
          onTap: () => menu.isOpen ? menu.close() : menu.open(),
          trailing: Row(
            mainAxisSize: MainAxisSize.min,
            spacing: 8,
            children: [
              if (!narrow) Text(value),
              const Icon(Glyph.down, size: 20),
            ],
          ),
        ),
      );
    },
  );
}

extension SettingControls on Preferences {
  SettingSwitch toggle(PreferenceFlag flag, String title, {String? detail}) =>
      SettingSwitch(title, this[flag], (value) => this[flag] = value, detail: detail);
  SettingMenu<bool> flagChoice(PreferenceFlag flag, String title, Map<bool, String> items) =>
      SettingMenu(title, items, this[flag], (value) => this[flag] = value);
  SettingMenu<T> choices<T extends Object>(
    String key,
    String label,
    Map<T, String> items, {
    T? fallback,
    String? detail,
  }) => SettingMenu<T>(
    label,
    items,
    items.keys.where((value) => get(key) == value).firstOrNull ??
        fallback ??
        items.keys.first,
    (v) => set(key, v),
    detail: detail,
  );
}
