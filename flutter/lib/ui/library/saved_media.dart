import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/native.dart';
import '../../core/personal.dart';
import '../../core/preferences.dart';
import '../account/login_cover.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/moving_label.dart';
import '../design/shelf.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../discovery/catalog_tiles.dart';
import '../shell/workspace.dart';

class _ArtistTile extends StatelessWidget {
  const _ArtistTile(this.item, {this.small = false, this.focusNode});
  final Json item;
  final bool small;
  final FocusNode? focusNode;
  @override
  Widget build(BuildContext context) {
    final name = item['title'] as String;
    return LayoutBuilder(
      builder: (context, box) {
        final side = math.min(small ? 74.0 : 152.0, box.maxWidth - 8);
        return IeyInk(
          artwork: true,
          artworkUrl: item['cover'],
          focusNode: focusNode,
          borderRadius: BorderRadius.circular(14),
          onTap: () =>
              Workspace.of(context)
                  .go('artist', name, {'id': item['id'], 'item': item}),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 6),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              spacing: 7,
              children: [
                AccountAvatar(
                  item['cover'],
                  size: side,
                  name: name,
                  initialStyle: small
                      ? Theme.of(context).textTheme.headlineSmall
                      : Theme.of(context).textTheme.displaySmall,
                ),
                MovingLabel(
                  name,
                  style: Theme.of(context).textTheme.titleSmall,
                  textAlign: TextAlign.center,
                  hoverOnly: true,
                  maxLines: 2,
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

void _find(Workspace w, SavedMedia media) =>
    w.go('search', '搜索', {'kind': media.kind, 'query': ''});

bool _hasAlbum(Track song) =>
    (song.albumId ?? 0) > 0 && song.album.trim().isNotEmpty;

// The empty albums page also shows recently heard albums. Don't start a history
// request just to decide whether to show the link.
bool _mayHaveRecentAlbums(BuildContext context, Workspace w) {
  final recent = w.session.cachedRecent;
  return recent == null ||
      Prefs.of(context).plays.merge(recent, w.local).songs.any(_hasAlbum);
}

class SavedShelf extends StatelessWidget {
  const SavedShelf(this.media, {super.key});
  final SavedMedia media;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), page = w.session.music.saved(media);
    final artists = media == SavedMedia.artists;
    final scale = bodyTextScale(context).clamp(1.0, 1.6);
    return ListenableBuilder(
      listenable: page,
      builder: (context, _) {
        final count = math.min(8, page.items.length);
        final empty = page.complete && count == 0;
        final canBrowse =
            !empty || (!artists && _mayHaveRecentAlbums(context, w));
        final hint = page.total ?? (page.complete ? page.items.length : null);
        return Column(
          children: [
            ShelfTitle(
              hint == null
                  ? media.title
                  : '${media.title}　${media.count(hint)}',
              canBrowse ? () => w.go(media.name, media.title) : null,
              trailing: empty
                  ? TextButton(
                      onPressed: () => _find(w, media),
                      child: Text('查找${media.label}'),
                    )
                  : null,
            ),
            if (count > 0)
              LayoutBuilder(
                builder: (context, box) {
                  final fit = (box.maxWidth - 8 * (count - 1)) / count;
                  final side = artists
                      ? (fit >= 78 * scale
                            ? math.min(96 * scale, fit)
                            : ((box.maxWidth - 24) / 3.55).clamp(78.0, 96.0) *
                                  scale)
                      : 120 * scale;
                  return SizedBox(
                    height: artists
                        ? 94 + MediaQuery.textScalerOf(context).scale(43)
                        : side + MediaQuery.textScalerOf(context).scale(96),
                    child: ShelfStrip(
                      key: PageStorageKey(media),
                      length: count,
                      itemExtent: side + 8,
                      builder: (context, i, node) {
                        final item = page.items[i];
                        return Padding(
                          padding: const EdgeInsets.only(right: 8),
                          child: Align(
                            alignment: Alignment.topCenter,
                            child: artists
                                ? _ArtistTile(
                                    item,
                                    small: true,
                                    focusNode: node,
                                  )
                                : CatalogTile(item, 'album', focusNode: node),
                          ),
                        );
                      },
                    ),
                  );
                },
              )
            else if (!page.complete)
              _More(page),
          ],
        );
      },
    );
  }
}

class _More extends StatelessWidget {
  const _More(this.page);
  final CatalogPage<Json> page;
  @override
  Widget build(BuildContext context) => page.error != null
      ? Notice('收藏加载失败', action: '重试', onTap: page.loadMore)
      : PageEnd(key: ValueKey((page, page.offset)), load: page.loadMore);
}

class SavedMediaPage extends StatelessWidget {
  const SavedMediaPage(this.media, {super.key});
  final SavedMedia media;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context), c = t.colorScheme;
    if (w.session.id == null) return GuestCollection(media.title);
    final page = w.session.music.saved(media);
    final scale = layoutTextScale(context);
    final artists = media == SavedMedia.artists;
    return LayoutBuilder(
      builder: (context, box) {
        final compact = box.maxWidth < 600 * scale;
        final side = PageInsets.gutter(context, box.maxWidth);
        final cell = (compact ? (artists ? 104 : 145) : 152) * scale;
        final columns = math.max(
          1,
          ((box.maxWidth - 2 * side + 12) / (cell + 12)).floor(),
        );
        return Padding(
          padding: EdgeInsets.symmetric(horizontal: side),
          child: ListenableBuilder(
            listenable: page,
            builder: (context, _) {
              final count =
                  page.total ?? (page.complete ? page.items.length : null);
              final rows = (page.items.length + columns - 1) ~/ columns;
              return Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Padding(
                    padding: const EdgeInsets.only(top: 8, bottom: 12),
                    child: Row(
                      spacing: 8,
                      children: [
                        Flexible(
                          fit: compact ? FlexFit.tight : FlexFit.loose,
                          child: Text(
                            media.title,
                            style: compact
                                ? t.textTheme.headlineSmall
                                : t.textTheme.headlineLarge,
                          ),
                        ),
                        if (count != null && count > 0)
                          Text(
                            media.count(count),
                            style: t.textTheme.labelLarge?.copyWith(
                              color: c.onSurfaceVariant,
                            ),
                          ),
                      ],
                    ),
                  ),
                  Expanded(
                    child: CustomScrollView(
                      key: PageStorageKey(media),
                      slivers: [
                        const SliverToBoxAdapter(child: SizedBox(height: 4)),
                        if (page.complete && page.items.isEmpty)
                          SliverToBoxAdapter(
                            child: _Empty(media, compact, columns),
                          ),
                        SliverList.builder(
                          itemCount: rows,
                          itemBuilder: (context, row) => Padding(
                            padding: const EdgeInsets.only(bottom: 18),
                            child: Row(
                              spacing: 12,
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                for (
                                  int i = row * columns;
                                  i < (row + 1) * columns;
                                  i++
                                )
                                  Expanded(
                                    child: i >= page.items.length
                                        ? const SizedBox.shrink()
                                        : artists
                                        ? _ArtistTile(page.items[i])
                                        : CatalogTile(page.items[i], 'album'),
                                  ),
                              ],
                            ),
                          ),
                        ),
                        if (!page.complete)
                          SliverToBoxAdapter(child: _More(page)),
                        const PageEndSpace(),
                      ],
                    ),
                  ),
                ],
              );
            },
          ),
        );
      },
    );
  }
}

class _Empty extends StatelessWidget {
  const _Empty(this.media, this.compact, this.columns);
  final SavedMedia media;
  final int columns;
  final bool compact;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context), c = t.colorScheme;
    final artists = media == SavedMedia.artists;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Material(
          color: c.surfaceContainer,
          borderRadius: BorderRadius.circular(22),
          child: Padding(
            padding: EdgeInsets.symmetric(
              horizontal: compact ? 12 : 22,
              vertical: 14,
            ),
            child: Row(
              spacing: compact ? 8 : 16,
              children: [
                Container(
                  width: compact ? 42 : 52,
                  height: compact ? 42 : 52,
                  decoration: BoxDecoration(
                    color: artists ? c.secondaryContainer : c.tertiaryContainer,
                    borderRadius: BorderRadius.circular(artists ? 26 : 14),
                  ),
                  child: Icon(
                    artists ? Glyph.profile : Glyph.cover,
                    color: artists
                        ? c.onSecondaryContainer
                        : c.onTertiaryContainer,
                  ),
                ),
                Expanded(
                  child: Text(
                    '还没有收藏${media.label}',
                    style: t.textTheme.titleMedium,
                  ),
                ),
                FilledButton.tonal(
                  onPressed: () => _find(w, media),
                  child: Text('查找${media.label}'),
                ),
              ],
            ),
          ),
        ),
        if (!artists)
          FutureBuilder(
            future: w.session.recent(),
            builder: (context, snap) {
              final recent = Prefs.of(context).plays
                  .merge(snap.data ?? const [], w.local)
                  .songs;
              final ids = <int?>{};
              final heard = <Json>[];
              for (final song in recent) {
                if (_hasAlbum(song) && ids.add(song.albumId)) {
                  heard.add({
                    'id': song.albumId,
                    'title': song.album,
                    'cover': song.cover,
                    'by': song.artist,
                  });
                  if (heard.length == 6) break;
                }
              }
              if (heard.isEmpty) return const SizedBox.shrink();
              return Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                spacing: 18,
                children: [
                  Padding(
                    padding: const EdgeInsets.only(top: 24),
                    child: Text('最近听过的专辑', style: t.textTheme.titleLarge),
                  ),
                  for (int i = 0; i < heard.length; i += columns)
                    CatalogRow(
                      items: heard.skip(i).take(columns).toList(),
                      kind: 'album',
                      columns: columns,
                    ),
                ],
              );
            },
          ),
      ],
    );
  }
}
