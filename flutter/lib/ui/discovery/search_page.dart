import 'dart:async';
import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/catalog_search.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/art_ink.dart';
import '../design/facet_tabs.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/theme.dart';
import '../library/track_row.dart';
import '../library/track_scroll.dart';
import '../shell/workspace.dart';
import 'artist_link.dart';
import 'catalog_tiles.dart';
import 'search.dart';

void _remember(BuildContext context, CatalogSearch results) {
  final p = Prefs.of(context);
  if (p.terms.firstOrNull != results.query) p.remember(results.query);
}

void _open(
  BuildContext context,
  String kind,
  Json item, [
  CatalogSearch? results,
]) {
  if (results != null) _remember(context, results);
  Workspace.listening(context)
      .go(kind, item['title'], {'id': item['id'], 'item': item});
}

class SearchPage extends StatefulWidget {
  const SearchPage(this.visit, this.submit, {super.key});
  final SearchVisit visit;
  final ValueChanged<String> submit;
  @override
  State<SearchPage> createState() => _SearchState();
}

class _SearchState extends State<SearchPage> {
  Timer? timer;
  SearchVisit get visit => widget.visit;
  @override
  void initState() {
    super.initState();
    visit.addListener(changed);
    schedule();
  }

  void changed() {
    schedule();
    setState(() {});
  }

  void schedule() {
    timer?.cancel();
    final q = visit.query;
    if (q.isEmpty || q.contains('://') || musicLink(q) != null) return;
    timer = Timer(
      const Duration(milliseconds: 220),
      () => visit.results.load(visit.facet),
    );
  }

  @override
  void dispose() {
    timer?.cancel();
    visit.removeListener(changed);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final results = visit.results, query = results.query, facet = visit.facet;
    final link = musicLink(query);
    final body = switch (facet) {
      'all' => _Combined(results, visit.select),
      'lyrics' || 'song' => _Songs(results, facet),
      _ => _SearchGrid(results, facet),
    };
    return LayoutBuilder(
      builder: (context, box) => Padding(
        padding: EdgeInsets.symmetric(
          horizontal: PageInsets.gutter(context, box.maxWidth),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: EdgeInsets.only(
                top: box.maxWidth < 600 ? 8 : 16,
                bottom: 8,
              ),
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 480),
                child: FacetTabs(searchFacets, facet, visit.select),
              ),
            ),
            if (link != null ||
                query.contains('st.music.163.com/listen-together/'))
              FilledButton.tonal(
                onPressed: () => widget.submit(query),
                child: Text(link == null ? '打开一起听邀请' : '打开分享的${link.title}'),
              )
            else
              Expanded(
                child: KeyedSubtree(
                  key: PageStorageKey((query, facet)),
                  child: query.isEmpty
                      ? _RecentSearch(facet, widget.submit)
                      : query.contains('://')
                      ? const Notice('未识别的音乐链接')
                      : body,
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _RecentSearch extends StatelessWidget {
  const _RecentSearch(this.facet, this.submit);
  final String facet;
  final ValueChanged<String> submit;
  @override
  Widget build(BuildContext context) {
    final prefs = Prefs.of(context);
    final recent = prefs.plays
        .merge(const [], Workspace.of(context).local)
        .songs;
    final artists = <int, Json>{}, albums = <int, Json>{};
    for (final song in recent) {
      if (facet == 'all' || facet == 'artist') {
        for (final artist in song.artists) {
          if (artists.length < 6) {
            artists.putIfAbsent(artist['id'], () => artist);
          }
        }
      }
      if ((facet == 'all' || facet == 'album') &&
          albums.length < 6 &&
          song.albumId != null &&
          song.album.isNotEmpty) {
        albums.putIfAbsent(song.albumId!, () => _album(song));
      }
    }
    final t = Theme.of(context);
    if (prefs.terms.isEmpty && artists.isEmpty && albums.isEmpty) {
      return Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          spacing: 12,
          children: [
            Icon(Glyph.search, size: 40, color: t.colorScheme.primary),
            Text(
              facet == 'all' ? '搜索歌曲、歌手或专辑' : '输入关键词搜索${searchFacets[facet]}',
            ),
          ],
        ),
      );
    }
    Widget label(String name) => Padding(
      padding: const EdgeInsets.only(top: 14, bottom: 10),
      child: Text(name, style: t.textTheme.titleLarge),
    );
    return ListView(
      padding: EdgeInsets.only(
        bottom: PageInsets.bottom(context) + PageInsets.gutter(context),
      ),
      children: [
        if (prefs.terms.isNotEmpty) ...[
          Row(
            children: [
              Expanded(child: label('最近搜索')),
              TextButton(
                onPressed: () async {
                  if (await confirm(context, '清空搜索记录？', '将清除本机保存的搜索词。')) {
                    prefs.save('terms', []);
                  }
                },
                child: const Text('清空记录'),
              ),
            ],
          ),
          Wrap(
            spacing: 8,
            runSpacing: 6,
            children: [
              for (final term in prefs.terms)
                InputChip(
                  avatar: const Icon(Glyph.history, size: 16),
                  label: Text(term, overflow: TextOverflow.ellipsis),
                  onPressed: () => submit(term),
                  onDeleted: () =>
                      prefs.save('terms', [...prefs.terms]..remove(term)),
                ),
            ],
          ),
        ],
        if (artists.isNotEmpty) ...[
          label('最近听过的歌手'),
          Wrap(
            spacing: 8,
            runSpacing: 5,
            children: [
              for (final item in artists.values)
                FilledButton.tonal(
                  onPressed: () =>
                      Workspace.listening(context)
                          .go('artist', item['name'], {'id': item['id']}),
                  child: Text(item['name']),
                ),
            ],
          ),
        ],
        if (albums.isNotEmpty) ...[
          label('最近听过的专辑'),
          CatalogGrid(items: albums.values.toList(), kind: 'album'),
        ],
      ],
    );
  }
}

Json _album(Track song) => {
  'id': song.albumId,
  'title': song.album,
  'cover': song.cover,
  'by': song.artist,
  'artists': [for (final p in song.artists) p['name']],
};

PlaySource _source(CatalogSearch results, String kind) => PlaySource(
  'search',
  '搜索 ${results.query}',
  {'query': results.query, 'kind': kind},
);

class _Combined extends StatelessWidget {
  const _Combined(this.results, this.show);
  final CatalogSearch results;
  final ValueChanged<String> show;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final pages = results.overview;
    return ListenableBuilder(
      listenable: Listenable.merge(pages.values.toList()),
      builder: (context, _) {
        final sections = pages.entries.where(
          (e) => !e.value.complete || e.value.items.isNotEmpty,
        );
        if (sections.isEmpty) return const Notice('没有匹配结果');
        final source = _source(results, 'all');
        return ListView(
          padding: EdgeInsets.only(
            bottom: PageInsets.bottom(context) + PageInsets.gutter(context),
          ),
          children: [
            for (final entry in sections) ...[
              Row(
                children: [
                  Expanded(
                    child: Text(
                      searchFacets[entry.key]!,
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                  ),
                  if (entry.value.items.isNotEmpty &&
                      (!entry.value.complete ||
                          entry.value.items.length >
                              (entry.key == 'song' ? 4 : 3)))
                    SizedBox(
                      height: 48,
                      child: TextButton(
                        style: TextButton.styleFrom(
                          minimumSize: const Size(48, 48),
                        ),
                        onPressed: () => show(entry.key),
                        child: const Text('查看全部'),
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 10),
              if (entry.value.items.isEmpty)
                entry.value.error != null
                    ? _SearchStatus(entry.value, entry.key)
                    : LoadingTracks(
                        '正在搜索${searchFacets[entry.key]}',
                        count: entry.key == 'song' ? 4 : 3,
                      )
              else if (entry.key == 'song')
                for (
                  var i = 0;
                  i < math.min(4, results.songs.items.length);
                  i++
                )
                  TrackRow(
                    results.songs.items,
                    i,
                    source,
                    last: i == math.min(4, results.songs.items.length) - 1,
                    wideAt: double.infinity,
                    onChoose: () {
                      _remember(context, results);
                      w.player.fromSource(source, results.songs.items, at: i);
                    },
                  )
              else if (entry.key == 'playlist')
                for (final item in results.playlists.items.take(3))
                  _PlaylistMatch(
                    results,
                    item,
                    overview: true,
                    key: ValueKey(item['id']),
                  )
              else
                for (final (i, item)
                    in entry.value.items.take(3).cast<Json>().indexed)
                  _CatalogMatch(
                    results,
                    entry.key,
                    item,
                    first: i == 0,
                    last: i + 1 == math.min(3, entry.value.items.length),
                  ),
              const SizedBox(height: 8),
            ],
          ],
        );
      },
    );
  }
}

class _SearchStatus extends StatelessWidget {
  const _SearchStatus(this.page, this.facet);
  final CatalogPage<Object> page;
  final String facet;
  @override
  Widget build(BuildContext context) {
    if (page.error != null) {
      return Notice('加载失败', action: '重试', onTap: page.loadMore);
    }
    if (page.items.isEmpty && page.complete) {
      return Notice('没有找到${facet == 'lyrics' ? '歌曲' : searchFacets[facet]}');
    }
    if (page.items.isEmpty) {
      if (facet == 'song' || facet == 'lyrics') {
        return const LoadingTracks('正在搜索歌曲');
      }
      return const SizedBox(
        height: 48,
        child: Center(child: LinearProgressIndicator()),
      );
    }
    return PageEnd(key: ValueKey(page.offset), load: page.loadMore);
  }
}

class _Songs extends StatefulWidget {
  const _Songs(this.results, this.facet);
  final CatalogSearch results;
  final String facet;
  @override
  State<_Songs> createState() => _SongState();
}

class _SongState extends State<_Songs> {
  final scroll = TrackScroll();
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final results = widget.results, facet = widget.facet;
    final page = facet == 'lyrics' ? results.lyrics : results.songs;
    final rows = page.items;
    final w = Workspace.listening(context);
    final source = _source(results, facet);
    return ListenableBuilder(
      listenable: page,
      builder: (context, _) {
        if (rows.isEmpty) return _SearchStatus(page, facet);
        final target = w.entry?.locate;
        scroll.locate(w.entry, rows, more: !page.complete);
        if (target != null &&
            w.entry?.locate != null &&
            !page.busy &&
            page.error == null) {
          WidgetsBinding.instance.addPostFrameCallback((_) {
            if (mounted) page.loadMore();
          });
        }
        return LayoutBuilder(
          builder: (context, box) {
            final scale = MediaQuery.textScalerOf(context).scale(14) / 14;
            final wide = box.maxWidth >= 780 * math.max(1, scale);
            return Column(
              children: [
                if (wide)
                  DefaultTextStyle(
                    style: Theme.of(context).textTheme.labelMedium!.copyWith(
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                    ),
                    child: Container(
                      constraints: const BoxConstraints(minHeight: 38),
                      padding: const EdgeInsets.only(left: 62, right: 10),
                      child: Row(
                        spacing: 12,
                        children: [
                          const Expanded(
                            child: _Columns(Text('歌曲'), Text('歌手'), Text('专辑')),
                          ),
                          SizedBox(
                            width: 56 * scale,
                            child: const Text('时长', textAlign: TextAlign.end),
                          ),
                          const SizedBox(width: 122),
                        ],
                      ),
                    ),
                  ),
                Expanded(
                  child: CustomScrollView(
                    controller: scroll,
                    slivers: [
                      SliverPadding(
                        padding: EdgeInsets.only(
                          top: 4,
                          bottom:
                              PageInsets.bottom(context) +
                              PageInsets.gutter(context),
                        ),
                        sliver: SliverList.builder(
                          key: scroll.rowsKey,
                          itemCount: rows.length + (page.complete ? 0 : 1),
                          itemBuilder: (context, i) {
                            if (i == rows.length) {
                              return _SearchStatus(page, facet);
                            }
                            final song = rows[i];
                            return TrackRow(
                              rows,
                              i,
                              source,
                              key: ValueKey(song.id),
                              wideAt: 780,
                              onChoose: () {
                                _remember(context, results);
                                w.player.fromSource(source, rows, at: i);
                              },
                              headline: (name) => _Columns(
                                name,
                                _MetadataLink(
                                  song.artist,
                                  '查看歌手主页',
                                  song.artists.isEmpty
                                      ? null
                                      : () {
                                          _remember(context, results);
                                          openArtist(context, song);
                                        },
                                ),
                                _MetadataLink(
                                  song.album.isEmpty ? '—' : song.album,
                                  '查看专辑',
                                  song.albumId == null
                                      ? null
                                      : () => _open(
                                          context,
                                          'album',
                                          _album(song),
                                          results,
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
              ],
            );
          },
        );
      },
    );
  }
}

class _Columns extends StatelessWidget {
  const _Columns(this.name, this.artist, this.album);
  final Widget name, artist, album;
  @override
  Widget build(BuildContext context) => Row(
    spacing: 12,
    children: [
      Expanded(flex: 44, child: name),
      Expanded(flex: 23, child: artist),
      Expanded(flex: 33, child: album),
    ],
  );
}

class _MetadataLink extends StatefulWidget {
  const _MetadataLink(this.label, this.hint, this.open);
  final String label, hint;
  final VoidCallback? open;
  @override
  State<_MetadataLink> createState() => _MetadataLinkState();
}

class _MetadataLinkState extends State<_MetadataLink> {
  bool hover = false;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Semantics(
      button: widget.open != null,
      hint: widget.open == null ? null : widget.hint,
      child: IeyInk(
        onTap: widget.open,
        onHover: (v) => setState(() => hover = v),
        region: InkRegion.inline,
        child: MovingLabel(
          widget.label,
          hoverOnly: true,
          style: theme.textTheme.bodyMedium?.copyWith(
            color: hover
                ? theme.colorScheme.primary
                : theme.colorScheme.onSurfaceVariant,
            decoration: hover ? TextDecoration.underline : null,
          ),
        ),
      ),
    );
  }
}

class _SearchGrid extends StatelessWidget {
  const _SearchGrid(this.results, this.facet);
  final CatalogSearch results;
  final String facet;
  @override
  Widget build(BuildContext context) {
    final playlist = facet == 'playlist', artist = facet == 'artist';
    final page = artist
        ? results.artists
        : playlist
        ? results.playlists
        : results.albums;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    return ListenableBuilder(
      listenable: page,
      builder: (context, _) {
        if (page.items.isEmpty) return _SearchStatus(page, facet);
        final exact = artist ? results.exact : null;
        final items = exact == null
            ? page.items
            : page.items.where((e) => e['id'] != exact['id']).toList();
        return LayoutBuilder(
          builder: (context, box) {
            final columns = playlist
                ? (box.maxWidth > 575 * scale ? 2 : 1)
                : ((box.maxWidth + 14) / ((artist ? 146 : 160) * scale + 14))
                      .floor()
                      .clamp(1, artist ? 6 : 5);
            final count = (items.length + columns - 1) ~/ columns;
            // Independent lazy columns allow expanding a playlist without creating
            // a gap under its neighbour. Only one column owns the paging trigger.
            return CustomScrollView(
              slivers: [
                const SliverToBoxAdapter(child: SizedBox(height: 6)),
                if (exact != null)
                  SliverToBoxAdapter(child: _LeadArtist(results, exact)),
                if (playlist)
                  SliverCrossAxisGroup(
                    slivers: [
                      for (var column = 0; column < columns; column++)
                        SliverCrossAxisExpanded(
                          flex: 1,
                          sliver: SliverPadding(
                            padding: EdgeInsets.only(
                              left: column == 0 ? 0 : 4,
                              right: column == columns - 1 ? 0 : 4,
                              bottom: 0,
                            ),
                            sliver: SliverList.builder(
                              itemCount:
                                  (items.length + columns - 1 - column) ~/
                                      columns +
                                  (column == 0 && !page.complete ? 1 : 0),
                              itemBuilder: (context, i) {
                                final index = i * columns + column;
                                if (index >= items.length) {
                                  return _SearchStatus(page, facet);
                                }
                                final item = items[index];
                                return _PlaylistMatch(
                                  results,
                                  item,
                                  key: ValueKey(item['id']),
                                );
                              },
                            ),
                          ),
                        ),
                    ],
                  )
                else
                  SliverList.builder(
                    itemCount: count + (page.complete ? 0 : 1),
                    itemBuilder: (context, i) {
                      if (i == count) return _SearchStatus(page, facet);
                      return Padding(
                        padding: const EdgeInsets.only(bottom: 16),
                        child: Row(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          spacing: 14,
                          children: [
                            for (
                              int j = i * columns;
                              j < (i + 1) * columns;
                              j++
                            )
                              Expanded(
                                child: j >= items.length
                                    ? const SizedBox.shrink()
                                    : CatalogTile(
                                        items[j],
                                        facet,
                                        doubleTitle: facet == 'album',
                                        onOpen: () => _open(
                                          context,
                                          facet,
                                          items[j],
                                          results,
                                        ),
                                      ),
                              ),
                          ],
                        ),
                      );
                    },
                  ),
                SliverToBoxAdapter(
                  child: SizedBox(
                    height:
                        PageInsets.bottom(context) + PageInsets.gutter(context),
                  ),
                ),
              ],
            );
          },
        );
      },
    );
  }
}

class _LeadArtist extends StatelessWidget {
  const _LeadArtist(this.results, this.item);
  final CatalogSearch results;
  final Json item;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: Material(
        color: c.primaryContainer,
        borderRadius: BorderRadius.circular(24),
        clipBehavior: Clip.antiAlias,
        child: ArtInk(
          artworkUrl: item['cover'],
          onTap: () => _open(context, 'artist', item, results),
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Row(
              spacing: 16,
              children: [
                Artwork(item['cover'], size: 82, radius: 41, memoryOnly: true),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    spacing: 4,
                    children: [
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 7,
                          vertical: 2,
                        ),
                        decoration: BoxDecoration(
                          color: c.tertiary,
                          borderRadius: BorderRadius.circular(6),
                        ),
                        child: Text(
                          '同名歌手',
                          style: t.textTheme.labelMedium?.copyWith(
                            color: c.onTertiary,
                          ),
                        ),
                      ),
                      MovingLabel(
                        item['title'],
                        style: t.textTheme.headlineSmall?.copyWith(
                          color: c.onPrimaryContainer,
                        ),
                        hoverOnly: true,
                      ),
                      FutureBuilder(
                        future: Workspace.of(context).session
                            .artist(item['id']),
                        builder: (context, snap) {
                          final songs = snap.data?.songs.take(2);
                          if (songs == null || songs.isEmpty) {
                            return const SizedBox.shrink();
                          }
                          return Text(
                            songs.map((e) => '《${e.title}》').join('、'),
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            style: t.textTheme.bodyMedium?.copyWith(
                              color: c.onPrimaryContainer,
                            ),
                          );
                        },
                      ),
                    ],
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

class _CatalogMatch extends StatelessWidget {
  const _CatalogMatch(
    this.results,
    this.kind,
    this.item, {
    required this.first,
    required this.last,
  });
  final CatalogSearch results;
  final String kind;
  final Json item;
  final bool first, last;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final by = item['by'] as String?;
    return Padding(
      padding: const EdgeInsets.only(bottom: 2),
      child: Material(
        color: theme.colorScheme.surfaceContainer,
        clipBehavior: Clip.antiAlias,
        borderRadius: BorderRadius.vertical(
          top: Radius.circular(first ? 20 : 4),
          bottom: Radius.circular(last ? 20 : 4),
        ),
        child: ArtInk(
          artworkUrl: item['cover'],
          onTap: () => _open(context, kind, item, results),
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 12),
            child: Row(
              spacing: 12,
              children: [
                Artwork(
                  item['cover'],
                  size: 40,
                  memoryOnly: kind == 'artist',
                  radius: kind == 'artist' ? 20 : 8,
                ),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      MovingLabel(
                        item['title'],
                        maxLines: 2,
                        hoverOnly: true,
                        style: theme.textTheme.titleSmall,
                      ),
                      if (by != null && by.isNotEmpty)
                        MovingLabel(
                          by,
                          hoverOnly: true,
                          style: theme.textTheme.bodySmall,
                        ),
                    ],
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

class _PlaylistMatch extends StatefulWidget {
  const _PlaylistMatch(
    this.results,
    this.item, {
    super.key,
    this.overview = false,
  });
  final bool overview;
  final CatalogSearch results;
  final Json item;
  @override
  State<_PlaylistMatch> createState() => _PlaylistState();
}

class _PlaylistState extends State<_PlaylistMatch> {
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final w = Workspace.listening(context);
    final item = widget.item, results = widget.results;
    final id = item['id'] as int;
    final expanded = results.expanded.contains(id);

    final source = PlaySource('playlist', item['title'], {
      'id': id,
      'item': item,
    });
    return Padding(
      padding: EdgeInsets.only(bottom: widget.overview ? 2 : 4),
      child: Material(
        borderRadius: BorderRadius.circular(14),
        clipBehavior: Clip.antiAlias,
        color: theme.colorScheme.surfaceContainer,
        child: Column(
          children: [
            Row(
              children: [
                Expanded(
                  child: Padding(
                    padding: const EdgeInsets.all(8),
                    child: CatalogTile(
                      item,
                      'playlist',
                      short: true,
                      onOpen: () => _open(context, 'playlist', item, results),
                    ),
                  ),
                ),
                QuietIconButton(
                  tooltip: expanded ? '收起曲目' : '展开前三首曲目',
                  onPressed: () => setState(() {
                    if (expanded) {
                      results.expanded.remove(id);
                    } else {
                      results.expanded.add(id);
                    }
                  }),
                  iconSize: 22,
                  foreground: expanded
                      ? theme.colorScheme.primary
                      : theme.colorScheme.onSurfaceVariant,
                  icon: SpringProgress(
                    active: expanded,
                    spring: Springs.expressiveFastSpatial,
                    rebound: true,
                    builder: (_, t, child) =>
                        Transform.rotate(angle: math.pi * t, child: child),
                    child: const Icon(Glyph.down),
                  ),
                ),
              ],
            ),
            ExpandingContent(
              child: !expanded
                  ? const SizedBox(width: double.infinity)
                  : FutureBuilder(
                      future: results.samples(id),
                      builder: (context, snap) {
                        if (snap.hasError) {
                          return Notice(
                            '曲目加载失败',
                            action: '重试',
                            onTap: () => setState(() {
                              results.samples(id, retry: true);
                            }),
                          );
                        }
                        final sample = snap.data;
                        if (sample == null) {
                          return const LoadingTracks('正在加载歌单曲目');
                        }
                        if (sample.rows.isEmpty) return const Notice('暂无曲目');
                        return Padding(
                          padding: const EdgeInsets.fromLTRB(8, 0, 8, 6),
                          child: Column(
                            children: [
                              for (final (i, song) in sample.rows.indexed)
                                TrackRow(
                                  sample.rows,
                                  i,
                                  source,
                                  style: RowStyle.sample,
                                  key: ValueKey(song),
                                  onChoose: () {
                                    _remember(context, results);
                                    w.player.fromSource(
                                      source,
                                      sample.rows,
                                      at: i,
                                      remaining: sample.remaining,
                                    );
                                  },
                                ),
                            ],
                          ),
                        );
                      },
                    ),
            ),
          ],
        ),
      ),
    );
  }
}
