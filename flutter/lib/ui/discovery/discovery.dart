import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/player.dart';
import '../design/glyph.dart';
import '../design/shelf.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../library/track_row.dart';
import '../library/track_scroll.dart';
import '../shell/page_deck.dart';
import '../shell/workspace.dart';
import 'charts.dart';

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
        w.go('discover', '歌单广场', PlaylistCategory(category));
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
                return const ChartSkeleton(tabs: true);
              }
              if (charts.isEmpty) return const Notice('暂无榜单');
              return DiscoveryCharts(feed, charts);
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
          ShelfTitle(
            '推荐新歌',
            () => w.go(w.session.id == null ? 'daily' : 'new', '推荐新歌'),
            trailing: w.session.id == null ? const _NewReleasesButton() : null,
          ),
        ],
      ),
    );
  }
}

class _NewReleasesButton extends StatelessWidget {
  const _NewReleasesButton();

  @override
  Widget build(BuildContext context) => TextButton.icon(
    onPressed: () =>
        Workspace.of(context).go('releases', '新歌速递', ReleaseRegion(0)),
    icon: const Icon(Glyph.forward),
    iconAlignment: IconAlignment.end,
    label: const Text('新歌速递'),
  );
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
          const _NewReleasesButton(),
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
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scale = layoutTextScale(context);
    final inset = PageInsets.list(
      context,
      top: MediaQuery.sizeOf(context).width < 600 ? 12 : 16,
    );
    final preview = widget.preview;
    final source = Workspace.of(context).session.id == null
        ? const PlaySource('daily', '推荐新歌')
        : const PlaySource('new', '推荐新歌');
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
                                    Expanded(
                                      child: i >= count
                                          ? const SizedBox.shrink()
                                          : _NewSong(
                                              songs,
                                              i,
                                              source,
                                              first: row == 0,
                                              last: row == rows - 1,
                                            ),
                                    ),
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

class _NewSong extends StatelessWidget {
  const _NewSong(
    this.songs,
    this.i,
    this.source, {
    required this.first,
    required this.last,
  });
  final List<Track> songs;
  final int i;
  final PlaySource source;
  final bool first, last;

  @override
  Widget build(BuildContext context) {
    final track = TrackRow(
      songs,
      i,
      source,
      first: first,
      last: last,
      wideAt: double.infinity,
    );
    final id = songs[i].id;
    return i < _SongListState.limit && id != null
        ? SharedArt('new', id, child: track)
        : track;
  }
}
