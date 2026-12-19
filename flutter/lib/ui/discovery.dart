import 'dart:math' as math;

import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:flutter/semantics.dart' show CustomSemanticsAction;
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/browse.dart';
import '../core/player.dart';
import 'actions.dart';
import 'design.dart';
import 'moving_label.dart';
import 'motion.dart';
import 'page_deck.dart';
import 'song_cover.dart';
import 'track_row.dart';
import 'track_scroll.dart';
import 'shelf.dart';
import 'workspace.dart';

class Discovery extends StatefulWidget {
  const Discovery(this.feed, {super.key});
  final DiscoverFeed feed;
  @override
  State<Discovery> createState() => _DiscoverState();
}

class _DiscoverState extends State<Discovery> {
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final theme = Theme.of(context);
    final feed = widget.feed;
    void browse([String category = '全部']) =>
        w.go('discover', '歌单广场', {'category': category});
    return _SongList(
      feed,
      preview: true,
      header: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text('发现', style: theme.textTheme.headlineLarge),
          const SizedBox(height: 16),
          Semantics(
            header: true,
            child: Text(
              '官方排行榜',
              style: theme.textTheme.headlineSmall?.copyWith(
                fontWeight: FontWeight.bold,
              ),
            ),
          ),
          const SizedBox(height: 8),
          FutureBuilder(
            future: feed.charts(),
            builder: (context, snap) {
              if (snap.hasError) {
                return Notice(
                  '榜单加载失败',
                  action: '重试',
                  onTap: () => setState(() => feed.charts(refresh: true)),
                );
              }
              final charts = snap.data;
              if (charts == null) {
                return const _ChartSkeleton(tabs: true);
              }
              if (charts.isEmpty) return const Notice('暂无榜单');
              return _Charts(feed, charts);
            },
          ),
          const SizedBox(height: 16),
          ShelfTitle('歌单广场', browse),
          FutureBuilder(
            future: feed.categories(),
            builder: (context, snap) {
              if (snap.hasError) {
                return Notice(
                  '分类加载失败',
                  action: '重试',
                  onTap: () => setState(() => feed.categories(refresh: true)),
                );
              }
              if (!snap.hasData) return const SizedBox(height: 48);
              final tags = snap.data!;
              final choices = [
                ...tags.where((e) => e['hot'] == true),
                ...tags.where((e) => e['hot'] != true),
              ];
              return Wrap(
                spacing: 8,
                runSpacing: 4,
                children: [
                  for (final tag in choices.take(8))
                    ActionChip(
                      label: Text(tag['name']),
                      onPressed: () => browse(tag['name']),
                    ),
                ],
              );
            },
          ),
          const SizedBox(height: 16),
          ShelfTitle('推荐新歌', () => w.go('new', '推荐新歌')),
        ],
      ),
    );
  }
}

class NewSongs extends StatelessWidget {
  const NewSongs(this.feed, {super.key});
  final DiscoverFeed feed;
  @override
  Widget build(BuildContext context) => _SongList(
    feed,
    preview: false,
    header: Padding(
      padding: const EdgeInsets.only(bottom: 13),
      child: Row(
        children: [
          Expanded(
            child: Text(
              '推荐新歌',
              style: Theme.of(context).textTheme.headlineLarge,
            ),
          ),
          TextButton.icon(
            onPressed: () =>
                Workspace.of(context).go('releases', '新歌速递', {'region': 0}),
            icon: const Icon(Icons.arrow_forward_rounded),
            iconAlignment: IconAlignment.end,
            label: const Text('新歌速递'),
          ),
        ],
      ),
    ),
  );
}

/// Keep all tracks in the queue, but only lay out the visible two-column
/// rows. The first four rows travel intact from Discover and back.
class _SongList extends StatefulWidget {
  const _SongList(this.feed, {required this.preview, required this.header});
  final DiscoverFeed feed;
  final Widget header;
  final bool preview;

  @override
  State<_SongList> createState() => _SongListState();
}

class _SongListState extends State<_SongList> {
  final scroll = TrackScroll();
  static const limit = 8;
  static const source = PlaySource('new', '推荐新歌');
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scale = math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
    final inset = PageInsets.list(
      context,
      top: MediaQuery.sizeOf(context).width < 600 ? 12 : 16,
    );
    final preview = widget.preview;
    return Align(
      alignment: Alignment.topCenter,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1120),
        child: LayoutBuilder(
          builder: (context, box) {
            final columns = box.maxWidth - inset.horizontal >= 640 * scale
                ? 2
                : 1;
            return CustomScrollView(
              controller: scroll,
              key: PageStorageKey(preview ? 'discover' : 'new'),
              slivers: [
                SliverPadding(
                  padding: inset,
                  sliver: SliverMainAxisGroup(
                    slivers: [
                      SliverToBoxAdapter(child: widget.header),
                      FutureBuilder(
                        future: widget.feed.songs(),
                        builder: (context, snap) {
                          if (snap.hasError) {
                            return SliverToBoxAdapter(
                              child: Notice(
                                '新歌加载失败',
                                action: '重试',
                                onTap: () => setState(
                                  () => widget.feed.songs(refresh: true),
                                ),
                              ),
                            );
                          }
                          final songs = snap.data;
                          if (songs == null) {
                            return const SliverToBoxAdapter(
                              child: LoadingTracks('正在加载推荐新歌'),
                            );
                          }
                          if (songs.isEmpty) {
                            return const SliverToBoxAdapter(
                              child: Notice('暂无新歌'),
                            );
                          }
                          if (!preview) {
                            scroll.locate(
                              Workspace.of(context).entry,
                              songs,
                              columns: columns,
                            );
                          }
                          final count = preview
                              ? math.min(limit, songs.length)
                              : songs.length;
                          final rows = (count + columns - 1) ~/ columns;
                          Widget tile(int i, int row) {
                            if (i >= count) return const SizedBox.shrink();
                            final track = TrackRow(
                              songs,
                              i,
                              source,
                              first: row == 0,
                              last: row == rows - 1,
                              wideAt: double.infinity,
                            );
                            final id = songs[i].id;
                            return i < limit && id != null
                                ? SharedArt('new', id, child: track)
                                : track;
                          }

                          return SliverList.builder(
                            key: scroll.rowsKey,
                            itemCount: rows,
                            itemBuilder: (_, row) => Padding(
                              padding: const EdgeInsets.only(bottom: 1),
                              child: Row(
                                spacing: 12,
                                children: [
                                  for (
                                    int i = row * columns;
                                    i < (row + 1) * columns;
                                    i++
                                  )
                                    Expanded(child: tile(i, row)),
                                ],
                              ),
                            ),
                          );
                        },
                      ),
                    ],
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}

class _Selection {
  int? id;
}

class _Charts extends StatefulWidget {
  const _Charts(this.feed, this.charts);
  final DiscoverFeed feed;
  final List<Chart> charts;
  @override
  State<_Charts> createState() => _ChartState();
}

class _ChartState extends State<_Charts> {
  int? hovered, focused;
  bool? touch;
  void pointer(int? id, bool isTouch) {
    if (touch != isTouch || hovered != id) {
      setState(() {
        touch = isTouch;
        hovered = id;
      });
    }
  }

  late final selected = context
      .getInheritedWidgetOfExactType<Workspace>()!
      .entry!
      .remember(_Selection.new);
  void open(Chart c) => Workspace.of(context).go('playlist', c.title, {
    'id': c.id,
    'item': {'id': c.id, 'title': c.title, 'cover': c.cover},
  });
  @override
  Widget build(BuildContext context) {
    final charts = widget.charts;
    final compact = MediaQuery.sizeOf(context).width < 600;
    final active =
        charts.where((c) => c.id == selected.id).firstOrNull ?? charts.first;
    final duration = MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 180);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 8,
      children: [
        LayoutBuilder(
          builder: (context, box) {
            final small = box.maxWidth < 520;
            return MouseRegion(
              onExit: (_) => pointer(null, false),
              child: Listener(
                onPointerDown: (p) {
                  if (p.kind == PointerDeviceKind.touch) pointer(null, true);
                },
                child: SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  key: const PageStorageKey('chart-tabs'),
                  child: Row(
                    spacing: 4,
                    children: [
                      for (final chart in charts)
                        CoverTheme(
                          key: ValueKey(chart.id),
                          url: chart.cover,
                          child: Builder(
                            builder: (context) {
                              final colors = Theme.of(context).colorScheme;
                              final current = chart.id == active.id;
                              final reveal =
                                  chart.id ==
                                  (hovered ??
                                      ((touch ?? compact)
                                          ? active.id
                                          : focused));
                              final ink = current
                                  ? colors.onTertiary
                                  : reveal
                                  ? colors.onTertiaryContainer
                                  : colors.onSurfaceVariant;
                              return MouseRegion(
                                onHover: (_) => pointer(chart.id, false),
                                child: Focus(
                                  onKeyEvent: (_, _) {
                                    pointer(null, false);
                                    return KeyEventResult.ignored;
                                  },
                                  canRequestFocus: false,
                                  onFocusChange: (v) => setState(() {
                                    if (v) {
                                      focused = chart.id;
                                      if (FocusManager.instance.highlightMode ==
                                          FocusHighlightMode.traditional) {
                                        touch = false;
                                      }
                                    } else if (focused == chart.id) {
                                      focused = null;
                                    }
                                  }),
                                  child: AnimatedContainer(
                                    duration: duration,
                                    clipBehavior: Clip.antiAlias,
                                    decoration: BoxDecoration(
                                      color: current
                                          ? colors.tertiary
                                          : reveal
                                          ? colors.tertiaryContainer
                                          : Colors.transparent,
                                      borderRadius: BorderRadius.circular(
                                        current ? 12 : 18,
                                      ),
                                    ),
                                    child: Material(
                                      type: MaterialType.transparency,
                                      child: Row(
                                        children: [
                                          Semantics(
                                            selected: current,
                                            button: true,
                                            customSemanticsActions: {
                                              CustomSemanticsAction(
                                                label: '打开${chart.title}',
                                              ): () =>
                                                  open(chart),
                                            },
                                            child: InkWell(
                                              onTap: () => setState(
                                                () => selected.id = chart.id,
                                              ),
                                              child: Container(
                                                constraints:
                                                    const BoxConstraints(
                                                      minHeight: 48,
                                                    ),
                                                padding: EdgeInsets.only(
                                                  left: 12,
                                                  right: small ? 6 : 12,
                                                ),
                                                child: Row(
                                                  spacing: small ? 4 : 8,
                                                  children: [
                                                    if (box.maxWidth >= 330)
                                                      Artwork(
                                                        chart.cover,
                                                        size: small ? 20 : 28,
                                                        radius: 6,
                                                        playlistId: chart.id,
                                                      ),
                                                    Text(
                                                      chart.title,
                                                      style: Theme.of(context)
                                                          .textTheme
                                                          .labelLarge
                                                          ?.copyWith(
                                                            color: ink,
                                                          ),
                                                    ),
                                                  ],
                                                ),
                                              ),
                                            ),
                                          ),
                                          SpringProgress(
                                            active: reveal,
                                            spring:
                                                Springs.expressiveFastSpatial,
                                            child: SizedBox(
                                              width: compact ? 48 : 36,
                                              height: 48,
                                              child: IconButton(
                                                tooltip: '打开${chart.title}',
                                                onPressed: reveal
                                                    ? () => open(chart)
                                                    : null,
                                                icon: Icon(
                                                  Icons.chevron_right_rounded,
                                                  color: ink,
                                                  size: 18,
                                                ),
                                              ),
                                            ),
                                            builder: (_, t, arrow) => ClipRect(
                                              child: Align(
                                                widthFactor: t,
                                                alignment: Alignment.centerLeft,
                                                child: Opacity(
                                                  opacity: t,
                                                  child: arrow,
                                                ),
                                              ),
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                  ),
                                ),
                              );
                            },
                          ),
                        ),
                    ],
                  ),
                ),
              ),
            );
          },
        ),
        AnimatedSwitcher(
          duration: duration,
          child: FutureBuilder(
            key: ValueKey(active.id),
            future: widget.feed.preview(active.id),
            builder: (_, snap) {
              if (snap.hasError) {
                return Notice(
                  '榜单曲目加载失败',
                  action: '重试',
                  onTap: () => setState(
                    () => widget.feed.preview(active.id, refresh: true),
                  ),
                );
              }
              final data = snap.data;
              if (data == null) {
                return const _ChartSkeleton();
              }
              if (data.rows.isEmpty) return const Notice('暂无上榜歌曲');
              return CoverTheme(
                url: active.cover,
                child: _Podium(active, data),
              );
            },
          ),
        ),
      ],
    );
  }
}

class _Podium extends StatelessWidget {
  const _Podium(this.chart, this.data);
  final Chart chart;
  final PlaylistSample data;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context), colors = theme.colorScheme;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    final player = Workspace.of(context).player;
    final rows = data.rows;
    final source = PlaySource('playlist', chart.title, {'id': chart.id});
    bool current(int i) => player.currentRow(source, rows, i);
    bool playing(int i) => current(i) && player.playing && player.owns(source);
    void select(int i) =>
        player.fromSource(source, rows, at: i, remaining: data.remaining);
    Widget song(int i, Widget child) => SongMenuRegion(
      song: rows[i],
      index: i,
      onTap: () => select(i),
      child: child,
    );
    Widget cover(int i, double side, {bool compact = false}) => SizedBox.square(
      dimension: side,
      child: Stack(
        alignment: Alignment.bottomRight,
        children: [
          Align(
            alignment: Alignment.topLeft,
            child: SongCover(
              rows[i].cover,
              size: i == 0 ? side : side - 4,
              current: current(i),
              playing: playing(i),
            ),
          ),
          if (compact)
            Positioned(
              left: 0,
              bottom: 0,
              child: Badge(
                backgroundColor: colors.primaryContainer,
                textColor: colors.onPrimaryContainer,
                label: Text('${i + 1}'),
              ),
            ),
          if (current(i)) TrackSignal(playing: player.playing),
        ],
      ),
    );
    final lead = LayoutBuilder(
      builder: (context, box) {
        final width = box.maxWidth / scale;
        final small = width < 420;
        final size = _leadSize(width);
        final first = rows.first;
        return Material(
          color: colors.primaryContainer,
          clipBehavior: Clip.antiAlias,
          borderRadius: _leadShape,
          child: song(
            0,
            Padding(
              padding: EdgeInsets.fromLTRB(10, 12, small ? 14 : 20, 12),
              child: Row(
                spacing: small ? 12 : 20,
                children: [
                  SizedBox.square(
                    dimension: size,
                    child: Stack(
                      children: [
                        Positioned(left: 8, top: 0, child: cover(0, size - 8)),
                        Positioned(
                          bottom: 0,
                          left: 0,
                          child: Material(
                            shape: MaterialShapeBorder(
                              shape: MaterialShapes.softBurst,
                            ),
                            color: colors.tertiary,
                            child: SizedBox.square(
                              dimension:
                                  (small ? 44 : 58) * math.min(1.5, scale),
                              child: Center(
                                child: Text(
                                  '01',
                                  style: theme.textTheme.titleLarge?.copyWith(
                                    fontWeight: FontWeight.w900,
                                    color: colors.onTertiary,
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                  Expanded(
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      crossAxisAlignment: CrossAxisAlignment.start,
                      spacing: 4,
                      children: [
                        MovingLabel(
                          first.title,
                          hoverOnly: true,
                          maxLines: 3,
                          style:
                              (small
                                      ? theme.textTheme.headlineSmall
                                      : theme.textTheme.displaySmall)
                                  ?.copyWith(color: colors.onPrimaryContainer),
                        ),
                        MovingLabel(
                          first.artist,
                          hoverOnly: true,
                          maxLines: 2,
                          style: theme.textTheme.bodyMedium?.copyWith(
                            color: colors.onPrimaryContainer.withValues(
                              alpha: .84,
                            ),
                          ),
                        ),
                        SizedBox(height: small ? 2 : 6),
                        Wrap(
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            IconButton.filled(
                              tooltip: playing(0) ? '暂停榜首歌曲' : '播放榜首歌曲',
                              onPressed: () => select(0),
                              icon: Icon(
                                playing(0)
                                    ? Icons.pause_rounded
                                    : Icons.play_arrow_rounded,
                              ),
                            ),
                            Heart(first, withCount: true),
                            SongActions(song: first, index: 0),
                          ],
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
        );
      },
    );
    if (rows.length == 1) return lead;
    return _ChartLayout(
      lead: lead,
      runners: (wide, small) => Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (int i = 1; i < rows.length; i++) ...[
            if (i > 1)
              Divider(
                height: 1,
                color: colors.outlineVariant.withValues(alpha: .5),
              ),
            song(
              i,
              Padding(
                padding: EdgeInsets.symmetric(
                  horizontal: 8,
                  vertical: wide ? 12 : 2,
                ),
                child: Row(
                  spacing: 12,
                  children: [
                    if (!small)
                      Text(
                        '0${i + 1}',
                        style: theme.textTheme.headlineSmall?.copyWith(
                          fontWeight: FontWeight.w300,
                          color: colors.primary,
                        ),
                      ),
                    cover(i, wide ? 54 : 42, compact: small),
                    Expanded(
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          MovingLabel(
                            rows[i].title,
                            maxLines: 2,
                            hoverOnly: true,
                            style: theme.textTheme.titleMedium,
                          ),
                          MovingLabel(
                            rows[i].artist,
                            hoverOnly: true,
                            style: theme.textTheme.bodySmall,
                          ),
                        ],
                      ),
                    ),
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Heart(rows[i], withCount: !small),
                        SongActions(song: rows[i], index: i),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

const _leadShape = BorderRadius.only(
  topLeft: Radius.circular(24),
  topRight: Radius.circular(42),
  bottomLeft: Radius.circular(24),
  bottomRight: Radius.circular(24),
);
double _leadSize(double width) =>
    (width * (width < 420 ? .36 : .43)).clamp(84.0, 212.0);

class _ChartLayout extends StatelessWidget {
  const _ChartLayout({required this.lead, required this.runners});
  final Widget lead;
  final Widget Function(bool wide, bool compact) runners;
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final width =
          box.maxWidth /
          math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
      if (width >= 720) {
        return Row(
          spacing: 24,
          children: [
            Expanded(flex: 122, child: lead),
            Expanded(flex: 100, child: runners(true, false)),
          ],
        );
      }
      return Column(spacing: 6, children: [lead, runners(false, width < 310)]);
    },
  );
}

class _ChartSkeleton extends StatelessWidget {
  const _ChartSkeleton({this.tabs = false});
  final bool tabs;
  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    final color = c.surfaceContainerHighest,
        bar = c.onSurface.withValues(alpha: .09);
    Widget block(double? width, double height, double radius, {Color? fill}) =>
        Container(
          width: width,
          height: height,
          decoration: BoxDecoration(
            color: fill ?? color,
            borderRadius: BorderRadius.circular(radius),
          ),
        );
    return Semantics(
      label: '正在加载官方排行榜',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 8,
        children: [
          if (tabs)
            SizedBox(
              height: 48,
              child: LayoutBuilder(
                builder: (context, box) {
                  final width = math.min(86.0, (box.maxWidth - 18) / 4);
                  return Row(
                    spacing: 6,
                    children: [
                      for (int i = 0; i < 4; i++) block(width, 34, 12),
                    ],
                  );
                },
              ),
            ),
          _ChartLayout(
            lead: LayoutBuilder(
              builder: (context, box) {
                final art = _leadSize(
                  box.maxWidth /
                      math.max(
                        1,
                        MediaQuery.textScalerOf(context).scale(14) / 14,
                      ),
                );
                return Container(
                  padding: const EdgeInsets.fromLTRB(10, 12, 10, 12),
                  decoration: BoxDecoration(
                    color: color,
                    borderRadius: _leadShape,
                  ),
                  child: Row(
                    spacing: 14,
                    children: [
                      block(art, art, 22, fill: bar),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          spacing: 8,
                          children: [
                            FractionallySizedBox(
                              widthFactor: .8,
                              child: block(null, 16, 8, fill: bar),
                            ),
                            FractionallySizedBox(
                              widthFactor: .5,
                              child: block(null, 9, 5, fill: bar),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                );
              },
            ),
            runners: (wide, small) => Column(
              spacing: 4,
              children: [
                for (int i = 0; i < 2; i++)
                  Container(
                    height: wide ? 78 : 48,
                    padding: const EdgeInsets.symmetric(horizontal: 8),
                    child: Row(
                      spacing: 12,
                      children: [
                        if (!small) block(22, 14, 7),
                        block(wide ? 54 : 42, wide ? 54 : 42, 8),
                        Expanded(
                          child: FractionallySizedBox(
                            widthFactor: i == 0 ? .52 : .68,
                            alignment: Alignment.centerLeft,
                            child: block(null, 12, 6),
                          ),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
