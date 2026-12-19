import 'dart:math' as math;
import 'dart:ui' show lerpDouble;

import 'package:flutter/rendering.dart' show OverflowBoxFit;
import 'package:material_ui/material_ui.dart';

import '../core/browse.dart';
import '../core/native.dart';
import '../core/preferences.dart';
import 'moving_label.dart';
import 'design.dart';
import 'workspace.dart';
import 'motion.dart';

const railHeader = 62.0;
const outerEdge = 14.0;
const contentRadius = 36.0;
const _collapsed = 84.0;
const _expanded = 224.0;

bool canOpenRail(BuildContext context, double workspace) =>
    workspace - _expanded - outerEdge - 2 * 32 >=
    720 * math.max(1.0, MediaQuery.textScalerOf(context).scale(14) / 14);

/// The rail, page and player must all use the very same inset on each frame.
class RailViewport extends StatelessWidget {
  const RailViewport({
    super.key,
    required this.wide,
    required this.navigation,
    required this.roots,
    required this.feed,
    required this.child,
    required this.builder,
  });
  final bool wide;
  final MusicNavigation navigation;
  final List<Destination> roots;
  final DiscoverFeed feed;
  final Widget child;
  final Widget Function(double inset, Widget row) builder;

  @override
  Widget build(BuildContext context) {
    final open = wide && Prefs.of(context).get('compactRail') != true;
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
                    roots: roots,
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
    required this.roots,
    required this.guest,
    required this.lists,
  });
  final bool wide, open, guest;
  final double progress;
  final MusicNavigation nav;
  final List<Destination> roots;
  final List<Json> lists;

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final p = Prefs.of(context);
    final theme = Theme.of(context), c = theme.colorScheme;
    final selected = w.page.kind;
    final folder = nav.playlistOwner;
    final showLists = progress >= .5;
    final listId = showLists && folder?.kind == 'playlist'
        ? folder?.args['id']
        : null;
    final onList =
        selected != 'settings' &&
        folder != null &&
        (!showLists || listId != null && lists.any((e) => e['id'] == listId));
    final scale = math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
    final scrollAll =
        MediaQuery.sizeOf(context).height - railHeader < 560 * scale;
    final reduced = MediaQuery.disableAnimationsOf(context);
    Widget link(
      String text,
      IconData icon,
      IconData filled,
      bool active,
      VoidCallback choose,
    ) => _RailLink(text, icon, filled, active, choose, progress);
    Widget items() => Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        for (final (i, icon) in const [
          (Icons.home_outlined, Icons.home_rounded),
          (Icons.explore_outlined, Icons.explore_rounded),
          (Icons.person_outline_rounded, Icons.person_rounded),
        ].indexed)
          link(
            roots[i].title,
            icon.$1,
            icon.$2,
            !onList && selected != 'settings' && nav.owner == roots[i].kind,
            () => w.visit(roots[i]),
          ),
        if (guest)
          link(
            roots.last.title,
            Icons.queue_music_outlined,
            Icons.queue_music_rounded,
            selected == 'queue',
            () => w.visit(roots.last),
          ),
        if (!showLists)
          Opacity(
            opacity: 1 - 2 * progress,
            child: link(
              '歌单',
              Icons.library_music_outlined,
              Icons.library_music_rounded,
              onList,
              () => guest
                  ? w.go('recommended', '推荐歌单')
                  : w.go('userplaylists', '我的歌单'),
            ),
          )
        else
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 24, 0, 8),
            child: Opacity(
              opacity: 2 * progress - 1,
              child: Text(
                guest ? '推荐歌单' : '我的歌单',
                maxLines: 1,
                style: theme.textTheme.labelMedium?.copyWith(
                  color: c.onSurfaceVariant,
                ),
              ),
            ),
          ),
      ],
    );
    Widget playlist(Json item) {
      final active = selected != 'settings' && listId == item['id'];
      final radius = BorderRadius.circular(10);
      return ClipRect(
        child: OverflowBox(
          alignment: Alignment.centerLeft,
          minWidth: _expanded - 34,
          maxWidth: _expanded - 34,
          fit: OverflowBoxFit.deferToChild,
          child: Opacity(
            opacity: 2 * progress - 1,
            child: Material(
              animationDuration: reduced
                  ? Duration.zero
                  : const Duration(milliseconds: 180),
              borderRadius: radius,
              color: active
                  ? Color.alphaBlend(
                      c.primary.withValues(alpha: .12),
                      c.surfaceContainerLow,
                    )
                  : Colors.transparent,
              child: InkWell(
                borderRadius: radius,
                onTap: () => w.go('playlist', item['title'], {
                  'id': item['id'],
                  'item': item,
                }),
                child: Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 12,
                    vertical: 5,
                  ),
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
                          style: theme.textTheme.labelLarge?.copyWith(
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      );
    }

    return ClipRect(
      child: Padding(
        padding: EdgeInsets.fromLTRB(
          14,
          railHeader,
          14 + 6 * progress,
          outerEdge,
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SpringProgress(
              active: wide,
              spring: Springs.expressiveFastSpatial,
              child: Padding(
                padding: const EdgeInsets.only(left: 4, bottom: 6),
                child: Align(
                  alignment: Alignment.centerLeft,
                  child: SizedBox.square(
                    dimension: 48,
                    child: IconButton(
                      tooltip: open ? '收起导航' : '展开导航',
                      onPressed: () => p.set('compactRail', open),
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
            if (!scrollAll) items(),
            Expanded(
              child: ListView.builder(
                key: PageStorageKey((
                  'rail',
                  w.session.id,
                  scrollAll,
                  showLists,
                )),
                primary: false,
                padding: EdgeInsets.zero,
                itemCount: (scrollAll ? 1 : 0) + (showLists ? lists.length : 0),
                itemBuilder: (_, i) => scrollAll && i == 0
                    ? items()
                    : playlist(lists[i - (scrollAll ? 1 : 0)]),
              ),
            ),
            const SizedBox(height: 8),
            link(
              '设置',
              Icons.settings_outlined,
              Icons.settings_rounded,
              selected == 'settings',
              () => w.go('settings', '设置'),
            ),
          ],
        ),
      ),
    );
  }
}

class _RailLink extends StatelessWidget {
  const _RailLink(
    this.label,
    this.icon,
    this.filled,
    this.active,
    this.onTap,
    this.progress,
  );
  final String label;
  final IconData icon, filled;
  final bool active;
  final VoidCallback onTap;
  final double progress;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final color = active ? c.onSecondaryContainer : c.onSurfaceVariant;
    final line = TextStyle.lerp(
      t.textTheme.labelMedium,
      t.textTheme.labelLarge,
      progress,
    )!.copyWith(color: color, fontWeight: FontWeight.w600);
    final lineHeight =
        MediaQuery.textScalerOf(context).scale(line.fontSize!) *
        (line.height ?? 1.4);
    final height = lerpDouble(
      math.max(60.0, lineHeight + 38),
      math.max(56.0, lineHeight + 16),
      progress,
    )!;
    // Shell.kt moves the caption clear of the icon before lifting it.
    final across = math.min(1.0, progress * 2),
        lift = math.max(0.0, progress * 2 - 1);
    final radius = BorderRadius.circular(28);
    final duration = MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 165);
    return Semantics(
      selected: active,
      inMutuallyExclusiveGroup: true,
      child: Material(
        color: active ? c.secondaryContainer : Colors.transparent,
        animationDuration: duration,
        borderRadius: radius,
        child: InkWell(
          onTap: onTap,
          borderRadius: radius,
          child: SizedBox(
            height: height,
            child: Stack(
              children: [
                Positioned(
                  left: 16,
                  top: lerpDouble(6, (height - 24) / 2, lift),
                  width: 24,
                  height: 24,
                  child: AnimatedSwitcher(
                    duration: duration,
                    child: Icon(
                      active ? filled : icon,
                      key: ValueKey(active),
                      size: 24,
                      color: color,
                    ),
                  ),
                ),
                Positioned(
                  left: lerpDouble(28, 52, across),
                  top: lerpDouble(32, height / 2, lift),
                  child: FractionalTranslation(
                    translation: Offset((across - 1) * .5, -lift * .5),
                    child: Text(label, style: line, maxLines: 1),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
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
    final c = Theme.of(context).colorScheme;
    Widget key(bool previous, VoidCallback? action) => SizedBox.square(
      dimension: 48,
      child: IconButton.filledTonal(
        tooltip: previous ? '返回' : '前进',
        onPressed: action,
        style: IconButton.styleFrom(
          fixedSize: const Size.square(48),
          iconSize: 22,
          backgroundColor: c.secondaryContainer,
          foregroundColor: c.onSecondaryContainer,
          disabledBackgroundColor: c.surfaceContainerHigh,
          disabledForegroundColor: c.onSurface.withValues(alpha: .38),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.horizontal(
              left: Radius.circular(previous ? 24 : 8),
              right: Radius.circular(previous ? 8 : 24),
            ),
          ),
        ),
        icon: Icon(
          previous ? Icons.chevron_left_rounded : Icons.chevron_right_rounded,
        ),
      ),
    );
    return Row(
      mainAxisSize: MainAxisSize.min,
      spacing: 2,
      children: [key(true, back), key(false, forward)],
    );
  }
}
