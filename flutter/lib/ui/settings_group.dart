import 'package:material_ui/material_ui.dart';

import 'iey_menu.dart';

import '../core/preferences.dart';
import 'iey_ink.dart';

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
                  if (i > 0)
                    Divider(
                      height: 1,
                      indent: 16,
                      endIndent: 16,
                      color: c.outlineVariant.withValues(alpha: .48),
                    ),
                  row,
                ],
              ],
            ),
          )
        else
          for (final (i, row) in rows.indexed) ...[
            if (i > 0) const SizedBox(height: 2),
            Material(
              color: c.surfaceContainerHigh,
              borderRadius: rows.length == 1
                  ? BorderRadius.circular(20)
                  : BorderRadius.vertical(
                      top: Radius.circular(i == 0 ? 16 : 4),
                      bottom: Radius.circular(i == rows.length - 1 ? 16 : 4),
                    ),
              clipBehavior: Clip.antiAlias,
              child: row,
            ),
          ],
      ],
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
    return IeyInk(
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
        constraints: BoxConstraints(minHeight: detail == null ? 56 : 64),
        child: IconTheme.merge(
          data: IconThemeData(color: c.onSurfaceVariant, size: 22),
          child: Row(
            spacing: 12,
            children: [
              if (icon != null) Icon(icon),
              Expanded(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(label, style: t.textTheme.bodyLarge),
                    if (detail != null)
                      Text(
                        detail!,
                        style: t.textTheme.bodyMedium?.copyWith(
                          color: c.onSurfaceVariant,
                        ),
                      ),
                  ],
                ),
              ),
              if (trailing != null)
                DefaultTextStyle(
                  style: t.textTheme.bodyMedium!.copyWith(
                    color: c.onSurfaceVariant,
                  ),
                  child: trailing!,
                ),
            ],
          ),
        ),
      ),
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
  Widget build(BuildContext context) => MergeSemantics(
    child: SettingsRow(
      label,
      detail: detail,
      onTap: () => change(!value),
      trailing: ExcludeFocus(
        child: IgnorePointer(
          child: Switch(
            value: value,
            onChanged: change,
            materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
          ),
        ),
      ),
    ),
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
              const Icon(Icons.keyboard_arrow_down_rounded, size: 20),
            ],
          ),
        ),
      );
    },
  );
}

extension SettingControls on Preferences {
  SettingSwitch toggle(
    String key,
    String title,
    bool fallback, {
    String? detail,
  }) => SettingSwitch(
    title,
    get(key) ?? fallback,
    (v) => set(key, v),
    detail: detail,
  );
  SettingMenu<T> choices<T extends Object>(
    String key,
    String label,
    Map<T, String> items, {
    T? fallback,
    String? detail,
  }) => SettingMenu<T>(
    label,
    items,
    get(key) ?? fallback ?? items.keys.first,
    (v) => set(key, v),
    detail: detail,
  );
}
