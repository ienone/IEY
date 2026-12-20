import 'package:material_ui/material_ui.dart';

import '../../core/native.dart';
import '../../core/preferences.dart';
import '../account/login_cover.dart';
import '../design/action_button.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../design/theme.dart';
import '../discovery/catalog_tiles.dart';
import '../shell/workspace.dart';
import 'playlist_editor.dart';

class SavedPlaylists extends StatefulWidget {
  const SavedPlaylists({super.key});
  @override
  State<SavedPlaylists> createState() => _SavedState();
}

enum _Order {
  original('默认顺序'),
  count('曲目最多'),
  name('名称顺序');

  const _Order(this.title);
  final String title;
}

class _Filters {
  bool? created;
  _Order order = _Order.original;
  bool editing = false;
  String query = '';
}

class _SavedState extends State<SavedPlaylists> {
  late final filters = context
      .getInheritedWidgetOfExactType<Workspace>()!
      .entry!
      .remember(_Filters.new);
  late final search = TextEditingController(text: filters.query);
  @override
  void dispose() {
    search.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    if (session.id == null) {
      return const GuestCollection('我的歌单');
    }
    final lists = session.ordered(Prefs.of(context).pins);
    bool mine(Json p) => p['owner'] == session.id;
    final count = lists.where(mine).length;
    final needle = filters.query.trim().toLowerCase();
    final results = lists.where((row) {
      if (filters.created != null && mine(row) != filters.created) return false;
      return needle.isEmpty ||
          (row['title'] as String).toLowerCase().contains(needle) ||
          (row['by'] as String? ?? '').toLowerCase().contains(needle);
    }).toList();
    if (filters.order != _Order.original) {
      final positions = {for (final (i, p) in results.indexed) p['id']: i};
      results.sort((a, b) {
        final cmp = filters.order == _Order.count
            ? (b['size'] as int? ?? 0).compareTo(a['size'] ?? 0)
            : (a['title'] as String).toLowerCase().compareTo(
                (b['title'] as String).toLowerCase(),
              );
        return cmp == 0
            ? positions[a['id']]!.compareTo(positions[b['id']]!)
            : cmp;
      });
    }
    final categories = SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      child: Row(
        spacing: 8,
        children: [
          for (final (kind, name, total) in [
            (null, '全部', lists.length),
            (true, '自建', count),
            (false, '收藏', lists.length - count),
          ])
            ChoiceChip(
              showCheckmark: false,
              label: Text('$name  $total'),
              selected: filters.created == kind,
              shape: const StadiumBorder(),
              onSelected: (_) => setState(() => filters.created = kind),
            ),
        ],
      ),
    );
    return PageColumn(
      top: 8,
      child: LayoutBuilder(
        builder: (context, box) {
          final short = box.maxHeight < 280;
          final narrow = short || box.maxWidth < 600;
          final inline =
              short &&
              box.maxWidth >= MediaQuery.textScalerOf(context).scale(600);
          void start() => setState(() => filters.editing = true);
          void finish() => setState(() {
            filters.query = '';
            search.clear();
            filters.editing = false;
          });
          void create() => editList(context, session);
          return Column(
            spacing: short ? 0 : 8,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                spacing: 8,
                children: [
                  Expanded(
                    child: filters.editing
                        ? TextField(
                            controller: search,
                            autofocus: true,
                            decoration: InputDecoration(
                              hintText: '查找歌单或创建者',
                              prefixIcon: const Icon(Glyph.search),
                              suffixIcon: QuietIconButton(
                                tooltip: '结束查找',
                                onPressed: finish,
                                icon: const Icon(Glyph.close),
                              ),
                            ),
                            onChanged: (v) => setState(() => filters.query = v),
                          )
                        : Text(
                            '我的歌单',
                            style: narrow
                                ? Theme.of(context).textTheme.headlineSmall
                                : Theme.of(context).textTheme.headlineLarge,
                          ),
                  ),
                  if (inline && lists.isNotEmpty) categories,
                  if (!filters.editing) ...[
                    if (narrow)
                      IconButton.filled(
                        style: IconButton.styleFrom(
                          fixedSize: const Size.square(48),
                        ),
                        tooltip: '新建歌单',
                        onPressed: create,
                        icon: const Icon(Glyph.add),
                      )
                    else
                      FilledButton.icon(
                        style: FilledButton.styleFrom(
                          minimumSize: const Size(48, 48),
                        ),
                        onPressed: create,
                        icon: const Icon(Glyph.add),
                        label: const Text('新建歌单'),
                      ),
                    if (lists.isNotEmpty)
                      if (narrow)
                        IconButton.filledTonal(
                          style: IconButton.styleFrom(
                            fixedSize: const Size.square(48),
                          ),
                          tooltip: '查找我的歌单',
                          onPressed: start,
                          icon: const Icon(Glyph.search),
                        )
                      else
                        FilledButton.tonalIcon(
                          style: FilledButton.styleFrom(
                            minimumSize: const Size(48, 48),
                          ),
                          onPressed: start,
                          icon: const Icon(Glyph.search),
                          label: const Text('查找歌单'),
                        ),
                  ],
                  if (lists.length > 1)
                    IeyMenuAnchor(
                      menuChildren: [
                        for (final o in _Order.values)
                          ChoiceMenuItem(
                            selected: filters.order == o,
                            label: o.title,
                            onPressed: () => setState(() => filters.order = o),
                          ),
                      ],
                      builder: (context, menu, _) {
                        final hint = '排序方式，${filters.order.title}';
                        final toggle = menu.isOpen ? menu.close : menu.open;
                        final colors = Theme.of(context).colorScheme;
                        if (narrow || filters.editing) {
                          return ActionButton(
                            tooltip: hint,
                            fill: colors.surfaceContainerHighest.withValues(
                              alpha: .84,
                            ),
                            ink: colors.onSurface,
                            onPressed: toggle,
                            icon: const Icon(Glyph.sort),
                          );
                        }
                        return Semantics(
                          label: hint,
                          child: TextButton(
                            style: TextButton.styleFrom(
                              minimumSize: const Size(48, 48),
                            ),
                            onPressed: toggle,
                            child: const Row(
                              mainAxisSize: MainAxisSize.min,
                              spacing: 6,
                              children: [
                                Icon(Glyph.sort, size: 18),
                                Text('排序'),
                              ],
                            ),
                          ),
                        );
                      },
                    ),
                ],
              ),
              if (!inline && lists.isNotEmpty) categories,
              Expanded(
                child: results.isNotEmpty
                    ? CatalogRows(
                        key: PageStorageKey((
                          filters.created,
                          filters.order,
                          needle,
                        )),
                        items: results,
                        kind: 'playlist',
                        short: short,
                        library: true,
                      )
                    : session.syncing
                    ? const Busy()
                    : needle.isNotEmpty
                    ? const Notice('没有找到相关歌单')
                    : Notice(
                        session.syncError ??
                            switch (filters.created) {
                              true => '还没有自建歌单',
                              false => '还没有收藏歌单',
                              null => '还没有歌单',
                            },
                        action: '重试',
                        onTap: session.refresh,
                      ),
              ),
            ],
          );
        },
      ),
    );
  }
}
