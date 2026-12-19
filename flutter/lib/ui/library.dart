import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/native.dart';
import '../core/player.dart';
import 'design.dart';
import 'workspace.dart';
import 'track_row.dart';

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
    this.sourceArgs,
  });
  final String title;
  final List<Track> rows;
  final Player player;
  final Widget empty;
  final Widget? header, footer;
  final List<String>? labels;
  final VoidCallback? refresh;
  final Json? sourceArgs;
  @override
  State<TrackList> createState() => _TrackListState();
}

class _TrackListState extends State<TrackList> {
  bool filtering = false;
  String query = '', sort = '默认';
  void filter() => setState(() {
    filtering = !filtering;
    query = '';
    sort = '默认';
  });

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final theme = Theme.of(context);
    final large = MediaQuery.textScalerOf(context).scale(14) > 18;
    final full = MediaQuery.sizeOf(context).width > 970 && !large;

    final player = widget.player;
    final title = widget.title;
    final header = widget.header;
    final footer = filtering ? null : widget.footer;
    final labels = widget.labels;
    final refresh = widget.refresh;
    final empty = filtering ? const Notice('没有匹配的歌曲') : widget.empty;
    final base = widget.rows;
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
    final padding = full ? 24.0 : 14.0;
    final origin = PlaySource(
      w.page.kind,
      w.page.title,
      Json.of(widget.sourceArgs ?? w.page.args),
      filtering ? '$sort/$query' : '',
    );
    final resume = player.owns(origin);
    final playing = resume && player.playing;
    void choose({int? index, bool shuffle = false}) =>
        player.fromSource(origin, rows, at: index, shuffle: shuffle);
    Widget row(BuildContext context, int i) => TrackRow(
      rows,
      i,
      origin,
      label: labels?[slots?[i] ?? i],
      refresh: refresh,
    );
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
                        onPressed: filter,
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
