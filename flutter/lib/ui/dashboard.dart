import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/preferences.dart';
import 'moving_label.dart';
import 'design.dart';
import 'workspace.dart';

class Sidebar extends StatelessWidget {
  const Sidebar({
    super.key,
    required this.wide,
    required this.owner,
    required this.roots,
    required this.selected,
    required this.visit,
    required this.session,
    required this.settings,
  });
  final bool wide;
  final String owner;
  static double widthOf(BuildContext context, bool wide) =>
      !wide || Prefs.of(context).get('compactRail') == true ? 84 : 224;
  final List<Destination> roots;
  final Destination selected;
  final ValueChanged<Destination> visit;
  final Session session;
  final VoidCallback settings;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final compact = !wide || p.get('compactRail') == true;
    final c = Theme.of(context).colorScheme;
    final pinned = p.pins;
    final lists = {for (final row in session.lists) row['id']: row};
    final ids = {
      ...pinned,
      ...session.lists
          .where((r) => r['owner'] == session.id && r['favorites'] != true)
          .map((r) => r['id'] as int),
    };
    Widget row(
      String label,
      Widget icon,
      bool active,
      VoidCallback go, {
      bool list = false,
    }) => Tooltip(
      message: label,
      child: Material(
        color: active ? c.secondaryContainer : Colors.transparent,
        borderRadius: BorderRadius.circular(list ? 18 : 32),
        child: InkWell(
          borderRadius: BorderRadius.circular(list ? 18 : 32),
          onTap: go,
          child: Container(
            padding: EdgeInsets.symmetric(
              horizontal: compact
                  ? 0
                  : list
                  ? 12
                  : 16,
            ),
            height: list ? 48 : 56,
            child: Row(
              mainAxisAlignment: compact
                  ? MainAxisAlignment.center
                  : MainAxisAlignment.start,
              children: [
                IconTheme(
                  data: IconThemeData(
                    size: 23,
                    color: active ? c.onSecondaryContainer : c.onSurfaceVariant,
                  ),
                  child: icon,
                ),
                if (!compact) ...[
                  SizedBox(width: list ? 9 : 12),
                  Expanded(
                    child: MovingLabel(
                      label,
                      hoverOnly: true,
                      maxLines: list ? 2 : 1,
                      style: TextStyle(
                        fontWeight: FontWeight.w600,
                        fontSize: 14,
                        color: active
                            ? c.onSecondaryContainer
                            : c.onSurfaceVariant,
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
    return SizedBox(
      width: widthOf(context, wide),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 0, 14, 14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SizedBox(height: MediaQuery.sizeOf(context).height > 630 ? 62 : 35),
            if (wide)
              Align(
                alignment: compact ? Alignment.center : Alignment.centerLeft,
                child: IconButton(
                  tooltip: compact ? '展开导航' : '收起导航',
                  onPressed: () => p.set('compactRail', !compact),
                  icon: Icon(
                    compact
                        ? Icons.view_sidebar_outlined
                        : Icons.view_sidebar_rounded,
                  ),
                ),
              ),
            const SizedBox(height: 6),
            for (final (i, icon) in [
              Icons.home_rounded,
              Icons.explore_outlined,
              Icons.person_outline_rounded,
              if (session.id == null) Icons.queue_music_rounded,
            ].indexed)
              row(
                roots[i].title,
                Icon(icon),
                owner == roots[i].kind,
                () => visit(roots[i]),
              ),
            Expanded(
              child: ListView(
                padding: EdgeInsets.zero,
                children: [
                  if (ids.isNotEmpty && !compact)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(12, 22, 0, 10),
                      child: Text(
                        '我的歌单',
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                          color: c.onSurfaceVariant,
                        ),
                      ),
                    ),
                  for (final id in ids)
                    if (lists[id] case final item?)
                      row(
                        item['title'],
                        Artwork(
                          item['cover'],
                          size: 32,
                          radius: 6,
                          playlistId: id,
                        ),
                        selected.kind == 'playlist' &&
                            selected.args['id'] == id,
                        () => visit(
                          Destination('playlist', item['title'], {
                            'id': id,
                            'item': item,
                          }),
                        ),
                        list: true,
                      ),
                ],
              ),
            ),
            row(
              '设置',
              const Icon(Icons.settings_outlined),
              selected.kind == 'settings',
              settings,
            ),
          ],
        ),
      ),
    );
  }
}
