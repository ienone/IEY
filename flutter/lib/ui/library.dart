import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/native.dart';
import '../core/player.dart';
import 'design.dart';
import 'workspace.dart';
import 'actions.dart';
import 'manager.dart';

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
                  '官方排行榜',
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

class TrackList extends StatefulWidget {
  const TrackList({
    super.key,
    required this.title,
    required this.rows,
    required this.player,
    required this.empty,
    this.header,
    this.footer,
    this.labels,
    this.refresh,
    this.remaining = const [],
    this.sourceArgs,
  });
  final String title;
  final List<Track> rows;
  final Player player;
  final Widget empty;
  final Widget? header, footer;
  final List<String>? labels;
  final VoidCallback? refresh;
  final List<int> remaining;
  final Json? sourceArgs;
  @override
  State<TrackList> createState() => _TrackListState();
}

class _TrackListState extends State<TrackList> {
  bool filtering = false, loading = false;
  String query = '', sort = '默认';
  List<Track>? all;
  @override
  void didUpdateWidget(TrackList old) {
    super.didUpdateWidget(old);
    if (!identical(old.rows, widget.rows)) all = null;
  }

  Future<void> filter() async {
    if (filtering) {
      setState(() {
        filtering = false;
        query = '';
        sort = '默认';
      });
      return;
    }
    if (all == null && widget.remaining.isNotEmpty) {
      final before = widget.rows;
      setState(() => loading = true);
      try {
        final loaded = await loadTail(before, widget.remaining);
        if (!mounted || widget.rows != before) return;
        all = loaded;
      } catch (e) {
        if (mounted) message(context, '无法加载完整歌单，请重试');
        return;
      } finally {
        if (mounted) setState(() => loading = false);
      }
    }
    setState(() => filtering = true);
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final large = MediaQuery.textScalerOf(context).scale(14) > 18;
    final full = MediaQuery.sizeOf(context).width > 970 && !large;

    final player = widget.player;
    final title = widget.title;
    final header = widget.header;
    final footer = filtering ? null : widget.footer;
    final labels = widget.labels;
    final refresh = widget.refresh;
    final empty = filtering ? const Notice('没有匹配的歌曲') : widget.empty;
    final base = filtering ? all ?? widget.rows : widget.rows;
    final slots = filtering
        ? [
            for (final (i, t) in base.indexed)
              if ('${t.title} ${t.artist} ${t.album}'.toLowerCase().contains(
                query,
              ))
                i,
          ]
        : null;
    if (slots != null && sort != '默认') {
      Comparable key(Track t) => switch (sort) {
        '歌手' => t.artist,
        '专辑' => t.album,
        '时长' => t.duration,
        _ => t.title,
      };
      slots.sort((i, j) {
        final cmp = key(base[i]).compareTo(key(base[j]));
        return cmp == 0 ? i.compareTo(j) : cmp;
      });
    }
    final rows = slots == null ? base : [for (final i in slots) base[i]];
    final remaining = filtering ? const <int>[] : widget.remaining;
    final padding = full ? 24.0 : 14.0;
    final origin = PlaySource(
      w.page.kind,
      w.page.title,
      Json.of(widget.sourceArgs ?? w.page.args),
      filtering ? '$sort/$query' : '',
    );
    final resume = player.owns(origin);
    final playing = resume && player.playing;
    void choose({int? index, bool shuffle = false}) => player.fromSource(
      origin,
      rows,
      at: index,
      shuffle: shuffle,
      remaining: remaining,
    );
    Widget row(BuildContext context, int i) {
      final song = rows[i];
      final menuKey = GlobalKey<PopupMenuButtonState<String>>();
      final slot = slots?[i] ?? i;
      final active = player.currentRow(origin, rows, i);
      return Padding(
        key: ValueKey((song, i)),
        padding: const EdgeInsets.only(bottom: 3),
        child: Material(
          color: active
              ? colors.secondaryContainer
              : colors.surfaceContainerLow,
          borderRadius: BorderRadius.vertical(
            top: Radius.circular(i == 0 ? 22 : 5),
            bottom: Radius.circular(i == rows.length - 1 ? 22 : 5),
          ),
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onTap: () => choose(index: i),
            onSecondaryTap: () => menuKey.currentState?.showButtonMenu(),
            onLongPress: () => menuKey.currentState?.showButtonMenu(),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
              child: Row(
                children: [
                  Artwork(song.cover, size: 46),
                  const SizedBox(width: 12),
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
                            color: active ? colors.onSecondaryContainer : null,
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
                  if (full || labels != null)
                    Expanded(
                      flex: 3,
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 12),
                        child: Text(
                          labels?[slot] ?? song.album,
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
                  if (song.id != null && !large) Heart(song, withCount: full),
                  if (song.duration > 0 && !large)
                    SizedBox(
                      width: 54,
                      child: Text(
                        timeLabel(song.duration),
                        textAlign: TextAlign.center,
                        style: theme.textTheme.labelLarge,
                      ),
                    ),
                  SongActions(
                    song: song,
                    index: slot,
                    refresh: refresh,
                    menuKey: menuKey,
                  ),
                ],
              ),
            ),
          ),
        ),
      );
    }

    return CustomScrollView(
      key: PageStorageKey(title),
      slivers: [
        SliverPadding(
          padding: EdgeInsets.fromLTRB(padding, 16, padding, 12),
          sliver: SliverToBoxAdapter(
            child: Column(
              children: [
                ?header,
                if (filtering)
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          autofocus: true,
                          decoration: const InputDecoration(
                            hintText: '查找歌曲、歌手或专辑',
                            prefixIcon: Icon(Icons.search),
                          ),
                          onChanged: (v) =>
                              setState(() => query = v.toLowerCase().trim()),
                        ),
                      ),
                      DropdownButton<String>(
                        value: sort,
                        items: [
                          for (final k in ['默认', '歌名', '歌手', '专辑', '时长'])
                            DropdownMenuItem(value: k, child: Text(k)),
                        ],
                        onChanged: (v) => setState(() => sort = v!),
                      ),
                      Text('${rows.length} 首'),
                    ],
                  ),
                if (loading) const LinearProgressIndicator(),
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
                    if (base.isNotEmpty || filtering)
                      IconButton(
                        tooltip: filtering ? '结束查找' : '列表内查找',
                        onPressed: loading ? null : filter,
                        icon: Icon(
                          filtering ? Icons.close : Icons.manage_search_rounded,
                        ),
                      ),
                    if (rows.length > 1 &&
                        origin.kind != 'fm' &&
                        player.roomSelect == null)
                      IconButton(
                        tooltip: '随机播放',
                        onPressed: () => choose(shuffle: true),
                        icon: const Icon(Icons.shuffle_rounded),
                      ),
                    if (rows.isNotEmpty || resume)
                      if (!full)
                        IconButton.filled(
                          tooltip: playing
                              ? '暂停'
                              : resume
                              ? '继续播放'
                              : filtering
                              ? '播放结果'
                              : '播放全部',
                          onPressed: () => choose(),
                          icon: Icon(
                            playing
                                ? Icons.pause_rounded
                                : Icons.play_arrow_rounded,
                          ),
                        )
                      else
                        FilledButton.icon(
                          onPressed: () => choose(),
                          icon: Icon(
                            playing
                                ? Icons.pause_rounded
                                : Icons.play_arrow_rounded,
                          ),
                          label: SizedBox(
                            width: 68,
                            child: Center(
                              child: Text(
                                playing
                                    ? '暂停'
                                    : resume
                                    ? '继续播放'
                                    : filtering
                                    ? '播放结果'
                                    : '播放全部',
                              ),
                            ),
                          ),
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
            sliver: SliverList.builder(
              itemCount: rows.length,
              itemBuilder: row,
            ),
          ),
        if (footer != null) SliverToBoxAdapter(child: footer),
      ],
    );
  }
}
