import 'dart:math' as math;

import 'package:flutter/semantics.dart' show CustomSemanticsAction;
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/browse.dart';
import '../core/player.dart';
import 'actions.dart';
import 'design.dart';
import 'moving_label.dart';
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
    return ListView(
      key: const PageStorageKey('discover'),
      padding: const EdgeInsets.fromLTRB(26, 16, 26, 28),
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
              return const SizedBox(height: 296, child: Busy());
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
            if (!snap.hasData) return const SizedBox(height: 48, child: Busy());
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
        _NewRows(feed, preview: true),
      ],
    );
  }
}

class NewSongs extends StatelessWidget {
  const NewSongs(this.feed, {super.key});
  final DiscoverFeed feed;
  @override
  Widget build(BuildContext context) => ListView(
    key: const PageStorageKey('new'),
    padding: const EdgeInsets.fromLTRB(26, 16, 26, 24),
    children: [
      Row(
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
      const SizedBox(height: 13),
      _NewRows(feed),
    ],
  );
}

class _NewRows extends StatefulWidget {
  const _NewRows(this.feed, {this.preview = false});
  final DiscoverFeed feed;
  final bool preview;
  @override
  State<_NewRows> createState() => _NewState();
}

class _NewState extends State<_NewRows> {
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: widget.feed.songs(),
    builder: (context, snap) {
      if (snap.hasError) {
        return Notice(
          '新歌加载失败',
          action: '重试',
          onTap: () => setState(() => widget.feed.songs(refresh: true)),
        );
      }
      final rows = snap.data;
      if (rows == null) return const SizedBox(height: 200, child: Busy());
      if (rows.isEmpty) return const Notice('暂无新歌');
      return LayoutBuilder(
        builder: (context, box) {
          final columns =
              box.maxWidth >=
                  640 *
                      math.max(
                        1,
                        MediaQuery.textScalerOf(context).scale(14) / 14,
                      )
              ? 2
              : 1;
          return SongPreview(
            rows,
            'new',
            '推荐新歌',
            columns: columns,
            limit: widget.preview ? 8 : rows.length,
          );
        },
      );
    },
  );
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
              onExit: (_) => setState(() => hovered = null),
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
                            final reveal = chart.id == (hovered ?? focused);
                            final ink = current
                                ? colors.onTertiary
                                : reveal
                                ? colors.onTertiaryContainer
                                : colors.onSurfaceVariant;
                            return MouseRegion(
                              onHover: (_) {
                                if (hovered != chart.id) {
                                  setState(() => hovered = chart.id);
                                }
                              },
                              child: Focus(
                                canRequestFocus: false,
                                onFocusChange: (v) => setState(() {
                                  if (v) {
                                    focused = chart.id;
                                    hovered = null;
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
                                              constraints: const BoxConstraints(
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
                                                        ?.copyWith(color: ink),
                                                  ),
                                                ],
                                              ),
                                            ),
                                          ),
                                        ),
                                        AnimatedSize(
                                          duration: duration,
                                          curve: Curves.easeOutCubic,
                                          alignment: Alignment.centerLeft,
                                          child: reveal
                                              ? SizedBox(
                                                  width: 36,
                                                  height: 48,
                                                  child: IconButton(
                                                    tooltip: '打开${chart.title}',
                                                    onPressed: () =>
                                                        open(chart),
                                                    icon: Icon(
                                                      Icons
                                                          .chevron_right_rounded,
                                                      color: ink,
                                                      size: 21,
                                                    ),
                                                  ),
                                                )
                                              : const SizedBox(
                                                  width: 0,
                                                  height: 48,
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
                return const SizedBox(height: 230, child: Busy());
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
    Widget cover(int i, double side, double radius) => Stack(
      children: [
        Artwork(rows[i].cover, size: side, radius: radius),
        if (current(i))
          Positioned(
            right: 0,
            bottom: 0,
            child: CircleAvatar(
              radius: 13,
              backgroundColor: colors.primary,
              child: Icon(
                playing(i) ? Icons.graphic_eq_rounded : Icons.pause_rounded,
                color: colors.onPrimary,
                size: 17,
              ),
            ),
          ),
      ],
    );
    final lead = LayoutBuilder(
      builder: (context, box) {
        final width = box.maxWidth / scale;
        final small = width < 420;
        final size = (width * (small ? .36 : .43)).clamp(84.0, 212.0);
        final first = rows.first;
        return Material(
          color: colors.primaryContainer,
          clipBehavior: Clip.antiAlias,
          borderRadius: const BorderRadius.only(
            topLeft: Radius.circular(24),
            topRight: Radius.circular(42),
            bottomLeft: Radius.circular(24),
            bottomRight: Radius.circular(24),
          ),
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
                        Positioned(
                          left: 8,
                          top: 0,
                          child: cover(0, size - 8, 22),
                        ),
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
    return LayoutBuilder(
      builder: (context, box) {
        final wide = box.maxWidth >= 720 * scale;
        final small = box.maxWidth < 310 * scale;
        final rest = Column(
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
                      cover(i, wide ? 54 : 42, 10),
                      Expanded(
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            MovingLabel(
                              rows[i].title,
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
                      Icon(
                        playing(i)
                            ? Icons.pause_rounded
                            : Icons.play_arrow_rounded,
                        color: colors.primary,
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ],
        );
        if (rows.length == 1) return lead;
        return wide
            ? Row(
                spacing: 24,
                children: [
                  Expanded(flex: 122, child: lead),
                  Expanded(flex: 100, child: rest),
                ],
              )
            : Column(spacing: 6, children: [lead, rest]);
      },
    );
  }
}
