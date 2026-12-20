import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/native.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../library/song_details.dart';
import '../library/track_list.dart';
import '../shell/workspace.dart';
import 'catalog_tiles.dart';
import 'search.dart';

/// Collections that reuse the same toolbar and track rows as the local library.
class Feed extends StatefulWidget {
  const Feed({super.key, required this.page});
  final Destination page;

  @override
  State<Feed> createState() => _FeedState();
}

class _Visit {
  _Visit(Destination page)
    : kind = page.kind,
      args = Json.of(page.args)..remove('item') {
    if (kind == 'fm') args['mode'] ??= 'default';
    if (kind == 'releases') args['region'] ??= 0;
    load();
  }
  final String kind;
  final Json args;
  late Future<List<Track>> songs;

  void load() {
    songs = library(kind == 'releases' ? 'new' : kind, args).then(tracks);
  }
}

class _FeedState extends State<Feed> {
  late final _Visit visit;
  @override
  void initState() {
    super.initState();
    final entry = context.getInheritedWidgetOfExactType<Workspace>()!.entry;
    visit = entry?.remember(() => _Visit(widget.page)) ?? _Visit(widget.page);
  }

  void refresh() => setState(visit.load);

  Widget choices<T extends Object>(String key, Map<T, String> values) =>
      Padding(
        padding: const EdgeInsets.only(bottom: 16),
        child: Align(
          alignment: Alignment.centerLeft,
          child: ConstrainedBox(
            constraints: BoxConstraints(maxWidth: 104.0 * values.length),
            child: ConnectedChoices<T>(
              choices: values,
              selected: visit.args[key],
              onSelect: (value) {
                if (visit.args[key] == value) return;
                visit.args[key] = value;
                refresh();
              },
            ),
          ),
        ),
      );

  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final kind = widget.page.kind;
    return FutureBuilder(
      future: visit.songs,
      builder: (context, snap) {
        final ready = snap.connectionState == ConnectionState.done;
        return TrackList(
          title: kind == 'single' ? '分享的歌曲' : widget.page.title,
          rows: ready ? snap.data ?? const [] : const [],
          player: w.player,
          actions: [
            if (kind == 'single')
              QuietIconButton(
                tooltip: '复制歌曲链接',
                onPressed: () => copyLink(context, 'song', visit.args['id']),
                icon: const Icon(Glyph.link),
              ),
            if (kind == 'fm' || kind == 'smart')
              QuietIconButton(
                tooltip: '换一批',
                onPressed: ready ? refresh : null,
                icon: const Icon(Icons.refresh_rounded),
              ),
          ],
          header: switch (kind) {
            'releases' => choices<int>('region', const {
              0: '全部',
              7: '华语',
              96: '欧美',
              8: '日本',
              16: '韩国',
            }),
            'fm' => choices<String>('mode', const {
              'default': '默认',
              'FAMILIAR': '熟悉',
              'EXPLORE': '探索',
              'FOCUS': '专注',
              'EXERCISE': '运动',
              'NIGHT_EMO': '深夜',
            }),
            _ => null,
          },
          empty: !ready
              ? const LoadingTracks('正在加载歌曲')
              : snap.hasError
              ? Notice('歌曲加载失败', action: '重试', onTap: refresh)
              : Notice(kind == 'similar' ? '暂时没有相似歌曲' : '没有找到歌曲'),
          refresh: refresh,
          sourceArgs: visit.args,
        );
      },
    );
  }
}

/// Expanded views of the two groups in the listening pane. Carry the artist,
/// cover and already-loaded rows into the full-width page.
class SongGroupPage extends StatelessWidget {
  const SongGroupPage({super.key});

  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context), page = w.page;
    final t = Theme.of(context), c = t.colorScheme;
    final song = page.args['song'] as Track;
    final rows = page.args['rows'] as List<Json>;
    final compact = MediaQuery.sizeOf(context).width < 600;
    return PageColumn(
      top: 16,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            spacing: 16,
            children: [
              Artwork(song.cover, size: compact ? 56 : 76, radius: 16),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 3,
                  children: [
                    Text(
                      page.title,
                      style: compact
                          ? t.textTheme.headlineSmall
                          : t.textTheme.headlineLarge,
                    ),
                    Text(
                      [
                        song.title,
                        song.artist,
                      ].where((value) => value.isNotEmpty).join('　'),
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: t.textTheme.bodyMedium?.copyWith(
                        color: c.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
              if (song.id != null)
                QuietIconButton(
                  tooltip: '复制歌曲链接',
                  onPressed: () => copyLink(context, 'song', song.id!),
                  icon: const Icon(Glyph.link),
                ),
            ],
          ),
          const SizedBox(height: 16),
          Expanded(
            child: ListView(
              key: PageStorageKey((page.kind, song.id)),
              padding: EdgeInsets.only(
                bottom: PageInsets.bottom(context) + PageInsets.gutter(context),
              ),
              children: [
                if (page.kind == 'context')
                  CatalogGrid(items: rows, kind: 'playlist')
                else
                  DetailGroup({
                    for (final entry in rows)
                      entry['title']: (entry['values'] as List).join(' / '),
                  }),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
