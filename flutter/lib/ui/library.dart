import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/player.dart';
import 'design.dart';

class Charts extends StatefulWidget {
  const Charts({
    super.key,
    required this.future,
    required this.retry,
    required this.open,
  });
  final Future<List<Chart>> future;
  final VoidCallback retry;
  final ValueChanged<Chart> open;
  @override
  State<Charts> createState() => _ChartsState();
}

class _ChartsState extends State<Charts> {
  final scroll = ScrollController();
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  void move(int direction) {
    final pos = scroll.position;
    final target = (pos.pixels + direction * pos.viewportDimension * .8).clamp(
      0.0,
      pos.maxScrollExtent,
    );
    if (MediaQuery.disableAnimationsOf(context)) {
      scroll.jumpTo(target);
      return;
    }
    scroll.animateTo(
      target,
      duration: const Duration(milliseconds: 280),
      curve: Curves.easeOutCubic,
    );
  }

  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: widget.future,
    builder: (context, snapshot) {
      if (snapshot.hasError) {
        return Notice('榜单加载失败', action: '重试', onTap: widget.retry);
      }
      final rows = snapshot.data;
      if (rows == null) return const SizedBox(height: 210, child: Busy());
      if (rows.isEmpty) return const SizedBox.shrink();
      final theme = Theme.of(context);
      return Column(
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  '热门榜单',
                  style: theme.textTheme.titleLarge?.copyWith(
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ),
              IconButton(
                tooltip: '向左浏览',
                onPressed: () => move(-1),
                icon: const Icon(Icons.chevron_left_rounded),
              ),
              IconButton(
                tooltip: '向右浏览',
                onPressed: () => move(1),
                icon: const Icon(Icons.chevron_right_rounded),
              ),
            ],
          ),
          const SizedBox(height: 10),
          LayoutBuilder(
            builder: (context, box) {
              final size = (box.maxWidth / 5.5).clamp(130.0, 182.0);
              return SizedBox(
                height: size + 12,
                child: ListView.separated(
                  key: const PageStorageKey('charts'),
                  controller: scroll,
                  scrollDirection: Axis.horizontal,
                  itemCount: rows.length,
                  separatorBuilder: (_, _) => const SizedBox(width: 12),
                  itemBuilder: (context, i) {
                    final row = rows[i];
                    return Align(
                      alignment: Alignment.topCenter,
                      child: Tooltip(
                        message: row.title,
                        child: Stack(
                          children: [
                            Artwork(row.cover, size: size, radius: 22),
                            Positioned.fill(
                              child: Material(
                                color: Colors.transparent,
                                child: InkWell(
                                  borderRadius: BorderRadius.circular(22),
                                  onTap: () => widget.open(row),
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                    );
                  },
                ),
              );
            },
          ),
          const SizedBox(height: 14),
        ],
      );
    },
  );
}

class Library extends StatelessWidget {
  const Library({
    super.key,
    required this.title,
    required this.songs,
    required this.player,
    required this.retry,
    this.header,
  });
  final String title;
  final Future<List<Track>> songs;
  final Player player;
  final VoidCallback retry;
  final Widget? header;

  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: songs,
    builder: (context, snapshot) {
      final rows = snapshot.data ?? const <Track>[];
      return TrackList(
        title: title,
        rows: rows,
        player: player,
        header: header,
        empty: snapshot.hasError
            ? Notice('歌曲加载失败', action: '重试', onTap: retry)
            : snapshot.connectionState == ConnectionState.waiting
            ? const Busy()
            : const Notice('没有找到歌曲'),
      );
    },
  );
}

class TrackList extends StatelessWidget {
  const TrackList({
    super.key,
    required this.title,
    required this.rows,
    required this.player,
    required this.empty,
    this.header,
  });
  final String title;
  final List<Track> rows;
  final Player player;
  final Widget empty;
  final Widget? header;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final full =
        MediaQuery.sizeOf(context).width > 900 &&
        MediaQuery.textScalerOf(context).scale(14) < 19;
    final padding = full ? 24.0 : 14.0;
    return CustomScrollView(
      key: PageStorageKey(title),
      slivers: [
        SliverPadding(
          padding: EdgeInsets.fromLTRB(padding, 18, padding, 12),
          sliver: SliverToBoxAdapter(
            child: Column(
              children: [
                ?header,
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: theme.textTheme.titleLarge?.copyWith(
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                    ),
                    if (rows.isNotEmpty)
                      FilledButton.icon(
                        onPressed: () => player.select(rows, 0),
                        icon: const Icon(Icons.play_arrow_rounded),
                        label: const Text('播放全部'),
                      ),
                  ],
                ),
              ],
            ),
          ),
        ),
        if (rows.isEmpty)
          SliverFillRemaining(hasScrollBody: false, child: empty)
        else
          SliverPadding(
            padding: EdgeInsets.fromLTRB(padding, 0, padding, 18),
            sliver: SliverList.separated(
              itemCount: rows.length,
              separatorBuilder: (_, _) => const SizedBox(height: 3),
              itemBuilder: (context, i) {
                final song = rows[i];
                final active = identical(rows, player.queue)
                    ? i == player.index
                    : song.id != null && player.track?.id == song.id;
                return Material(
                  color: active
                      ? colors.secondaryContainer
                      : colors.surfaceContainerLow,
                  borderRadius: BorderRadius.vertical(
                    top: Radius.circular(i == 0 ? 22 : 5),
                    bottom: Radius.circular(i == rows.length - 1 ? 22 : 5),
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: InkWell(
                    onTap: () => player.select(rows, i),
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(12, 9, 18, 9),
                      child: Row(
                        children: [
                          Artwork(song.cover, size: 46),
                          const SizedBox(width: 14),
                          Expanded(
                            flex: 5,
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  song.title,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: theme.textTheme.titleMedium?.copyWith(
                                    color: active
                                        ? colors.onSecondaryContainer
                                        : null,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                Text(
                                  song.artist,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: theme.textTheme.bodyMedium?.copyWith(
                                    color: colors.onSurfaceVariant,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          if (full)
                            Expanded(
                              flex: 3,
                              child: Padding(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 14,
                                ),
                                child: Text(
                                  song.album,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: theme.textTheme.bodyMedium?.copyWith(
                                    color: colors.onSurfaceVariant,
                                  ),
                                ),
                              ),
                            ),
                          if (active)
                            Icon(
                              player.playing
                                  ? Icons.equalizer_rounded
                                  : Icons.music_note_rounded,
                              color: colors.primary,
                            ),
                          const SizedBox(width: 10),
                          if (song.duration != 0)
                            Text(
                              timeLabel(song.duration),
                              style: theme.textTheme.labelLarge,
                            ),
                        ],
                      ),
                    ),
                  ),
                );
              },
            ),
          ),
      ],
    );
  }
}
