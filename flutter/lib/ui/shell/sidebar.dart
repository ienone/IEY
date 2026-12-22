import 'dart:ui' show lerpDouble;

import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/native.dart';
import '../../core/preferences.dart';
import '../design/action_button.dart';
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import 'drawer_links.dart';
import 'window_header.dart';
import 'workspace.dart';

const outerEdge = 14.0;
const contentRadius = 36.0;
const _collapsed = 84.0;
const _expanded = 224.0;

bool canOpenRail(BuildContext context, double workspace) =>
    workspace - _expanded - outerEdge - 2 * 32 >=
    720 * layoutTextScale(context);

/// The rail, page and player must all use the very same inset on each frame.
class RailViewport extends StatelessWidget {
  const RailViewport({
    super.key,
    required this.wide,
    required this.navigation,
    required this.feed,
    required this.child,
    required this.builder,
  });
  final bool wide;
  final MusicNavigation navigation;
  final DiscoverFeed feed;
  final Widget child;
  final Widget Function(double inset, Widget row) builder;

  @override
  Widget build(BuildContext context) {
    final open = wide && !Prefs.of(context)[PreferenceFlag.compactRail];
    final w = Workspace.of(context);
    final guest = w.session.id == null && w.session.lists.isEmpty;
    final lists = w.session.ordered(Prefs.of(context).pins);
    final ready = guest && wide ? feed.recommended() : null;
    return SpringProgress(
      active: open,
      spring: Springs.expressiveDefaultEffects,
      child: child,
      builder: (context, progress, content) {
        final width = lerpDouble(_collapsed, _expanded, progress)!;
        return builder(
          width,
          Row(
            children: [
              SizedBox(
                width: width,
                child: FutureBuilder(
                  future: ready,
                  builder: (_, snap) => _Sidebar(
                    wide: wide,
                    open: open,
                    progress: progress,
                    nav: navigation,
                    lists: guest ? snap.data ?? const [] : lists,
                    guest: guest,
                  ),
                ),
              ),
              Expanded(child: content!),
            ],
          ),
        );
      },
    );
  }
}

class _Sidebar extends StatelessWidget {
  const _Sidebar({
    required this.wide,
    required this.open,
    required this.progress,
    required this.nav,
    required this.guest,
    required this.lists,
  });
  final bool wide, open, guest;
  final double progress;
  final MusicNavigation nav;
  final List<Json> lists;

  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final c = Theme.of(context).colorScheme;
    // Swap label layouts while faded out, so an interrupted resize never
    // paints the vertical and horizontal captions on top of each other.
    final drawer = progress >= .5;
    final width = drawer ? _expanded : _collapsed;
    return Padding(
      padding: const EdgeInsets.only(
        top: WindowHeader.height,
        bottom: outerEdge,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SpringProgress(
            active: wide,
            spring: Springs.expressiveFastSpatial,
            child: Padding(
              padding: const EdgeInsets.only(left: 18, bottom: 6),
              child: Align(
                alignment: Alignment.centerLeft,
                child: SizedBox.square(
                  dimension: 48,
                  child: QuietIconButton(
                    tooltip: open ? '收起导航' : '展开导航',
                    onPressed: () => p[PreferenceFlag.compactRail] = open,
                    icon: CustomPaint(
                      size: const Size.square(20),
                      painter: _SidebarGlyph(progress, c.onSurfaceVariant),
                    ),
                  ),
                ),
              ),
            ),
            builder: (_, v, child) => ClipRect(
              child: Align(
                alignment: Alignment.topLeft,
                heightFactor: v,
                child: IgnorePointer(
                  ignoring: !wide,
                  child: Opacity(opacity: v, child: child),
                ),
              ),
            ),
          ),
          Expanded(
            child: ClipRect(
              child: OverflowBox(
                alignment: Alignment.centerLeft,
                minWidth: width,
                maxWidth: width,
                child: Opacity(
                  opacity: Curves.easeOut.transform((2 * progress - 1).abs()),
                  child: _SidebarLinks(
                    nav,
                    lists,
                    guest: guest,
                    drawer: drawer,
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _SidebarLinks extends StatelessWidget {
  const _SidebarLinks(
    this.nav,
    this.lists, {
    required this.guest,
    required this.drawer,
  });
  final MusicNavigation nav;
  final List<Json> lists;
  final bool guest, drawer;

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final roots = nav.roots;
    final selected = w.page.kind;
    final folder = nav.playlistOwner;
    final listId = selected != 'settings' && folder?.kind == 'playlist'
        ? folder?.id
        : null;
    final destinations = [
      for (final (i, icon) in const [
        (Glyph.homeOutline, Glyph.home),
        (Glyph.discoverOutline, Glyph.discover),
        (Glyph.profileOutline, Glyph.profile),
      ].indexed)
        _Target(roots[i].title, icon.$1, icon.$2, () => w.visit(roots[i])),
      if (guest)
        _Target(
          roots.last.title,
          Glyph.queue,
          Glyph.queue,
          () => w.visit(roots.last),
        ),
    ];
    final settings = _Target(
      '设置',
      Glyph.settingsOutline,
      Glyph.settings,
      () => w.go('settings', '设置'),
    );
    final root = selected == 'settings'
        ? -1
        : roots.indexWhere(
            (r) =>
                r.kind == (guest && selected == 'queue' ? 'queue' : nav.owner),
          );
    final rootIndex = root >= 0 && root < destinations.length ? root : null;

    if (!drawer) {
      final links = [
        ...destinations,
        _Target(
          '歌单',
          Glyph.playlistOutline,
          Glyph.playlist,
          () => guest
              ? w.go('recommended', '推荐歌单')
              : w.go('userplaylists', '我的歌单'),
        ),
      ];
      final current = selected != 'settings' && folder != null
          ? links.length - 1
          : rootIndex;
      return _Rail(
        links,
        current,
        footer: IntrinsicHeight(
          child: _Rail([settings], selected == 'settings' ? 0 : null),
        ),
      );
    }

    final theme = Theme.of(context), c = theme.colorScheme;
    final scale = layoutTextScale(context);
    final scrollAll =
        MediaQuery.sizeOf(context).height - WindowHeader.height < 560 * scale;
    final selectedList = listId != null && lists.any((e) => e['id'] == listId);
    final header = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _Menu(destinations, selectedList ? null : rootIndex),
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 24, 0, 8),
          child: Text(
            guest ? '推荐歌单' : '我的歌单',
            maxLines: 1,
            style: theme.textTheme.labelMedium?.copyWith(
              color: c.onSurfaceVariant,
            ),
          ),
        ),
      ],
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(14, 0, 20, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (!scrollAll) header,
          Expanded(
            child: ListView.builder(
              key: PageStorageKey(('rail', w.session.id, scrollAll)),
              primary: false,
              padding: EdgeInsets.zero,
              itemCount: (scrollAll ? 1 : 0) + lists.length,
              itemBuilder: (_, i) => scrollAll && i == 0
                  ? header
                  : _PlaylistLink(lists[i - (scrollAll ? 1 : 0)], listId),
            ),
          ),
          const SizedBox(height: 8),
          _Menu([settings], selected == 'settings' ? 0 : null),
        ],
      ),
    );
  }
}

class _Rail extends StatelessWidget {
  const _Rail(this.items, this.index, {this.footer});
  final List<_Target> items;
  final int? index;
  final Widget? footer;
  @override
  Widget build(BuildContext context) => NavigationRail(
    key: MediaQuery.disableAnimationsOf(context) ? ValueKey(index) : null,
    minWidth: _collapsed,
    backgroundColor: Colors.transparent,
    labelType: NavigationRailLabelType.all,
    useIndicator: true,
    indicatorShape: const StadiumBorder(),
    groupAlignment: -1,
    selectedIndex: index,
    onDestinationSelected: (i) => items[i].open(),
    destinations: [
      for (final item in items)
        NavigationRailDestination(
          icon: Icon(item.icon),
          selectedIcon: Icon(item.filled),
          label: Text(item.label, maxLines: 1),
        ),
    ],
    scrollable: footer != null,
    trailingAtBottom: true,
    trailing: footer,
  );
}

class _Menu extends StatelessWidget {
  const _Menu(this.items, this.index);
  final List<_Target> items;
  final int? index;
  @override
  Widget build(BuildContext context) => DrawerLinks(
    selected: index,
    onSelect: (i) => items[i].open(),
    destinations: [
      for (final item in items)
        NavigationDrawerDestination(
          icon: Icon(item.icon),
          selectedIcon: Icon(item.filled),
          label: Text(item.label),
        ),
    ],
  );
}

class _PlaylistLink extends StatelessWidget {
  const _PlaylistLink(this.item, this.listId);
  final Json item;
  final int? listId;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final theme = Theme.of(context), c = theme.colorScheme;
    final active = listId == item['id'];
    final radius = BorderRadius.circular(10);
    return Material(
      animationDuration: Duration.zero,
      borderRadius: radius,
      color: active
          ? selectionSurface(c.surfaceContainerLow, c.primary)
          : Colors.transparent,
      child: IeyInk(
        artwork: true,
        artworkUrl: item['cover'],
        borderRadius: radius,
        onTap: () =>
            w.go('playlist', item['title'], MediaRef(item['id'], item: item)),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
          constraints: const BoxConstraints(minHeight: 48),
          child: Row(
            spacing: 8,
            children: [
              Artwork(
                item['cover'],
                size: 32,
                radius: 6,
                playlistId: item['id'],
              ),
              Expanded(
                child: MovingLabel(
                  item['title'],
                  maxLines: 2,
                  hoverOnly: true,
                  style: theme.textTheme.labelLarge,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _Target {
  const _Target(this.label, this.icon, this.filled, this.open);
  final String label;
  final IconData icon, filled;
  final VoidCallback open;
}

class _SidebarGlyph extends CustomPainter {
  const _SidebarGlyph(this.progress, this.ink);
  final double progress;
  final Color ink;
  @override
  void paint(Canvas canvas, Size size) {
    final pen = Paint()
      ..color = ink
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.6;
    canvas.drawRRect(
      RRect.fromRectAndRadius(
        const Rect.fromLTWH(1, 2.5, 18, 15),
        const Radius.circular(3),
      ),
      pen,
    );
    canvas.drawLine(const Offset(7, 3), const Offset(7, 17), pen);
    final tip = Offset(14.5 - 3 * progress, 10), end = 11.5 + 3 * progress;
    pen.strokeCap = StrokeCap.round;
    canvas.drawLine(tip, Offset(end, 7), pen);
    canvas.drawLine(tip, Offset(end, 13), pen);
  }

  @override
  bool shouldRepaint(_SidebarGlyph old) =>
      progress != old.progress || ink != old.ink;
}

class HistoryControls extends StatelessWidget {
  const HistoryControls({super.key, this.back, this.forward});
  final VoidCallback? back, forward;
  @override
  Widget build(BuildContext context) {
    return Row(
      mainAxisSize: MainAxisSize.min,
      spacing: 2,
      children: [
        _HistoryButton(previous: true, action: back),
        _HistoryButton(previous: false, action: forward),
      ],
    );
  }
}

class _HistoryButton extends StatelessWidget {
  const _HistoryButton({required this.previous, required this.action});
  final bool previous;
  final VoidCallback? action;

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    return SizedBox.square(
      dimension: 48,
      child: ActionButton(
        tooltip: previous ? '返回' : '前进',
        onPressed: action,
        fill: c.secondaryContainer,
        disabledFill: c.surfaceContainerHigh,
        corners: BorderRadius.horizontal(
          left: Radius.circular(previous ? 24 : 8),
          right: Radius.circular(previous ? 8 : 24),
        ),
        icon: Transform.flip(
          flipX: !previous,
          child: const Icon(Glyph.back, size: 22),
        ),
      ),
    );
  }
}
