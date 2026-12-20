import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/native.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import '../core/track_view.dart';
import 'bookmark.dart';
import 'catalog_tiles.dart';
import 'collection_frame.dart';
import 'design.dart';
import 'page_deck.dart';
import 'manager.dart';
import 'search.dart';
import 'track_row.dart';
import 'track_scroll.dart';
import 'track_tools.dart';
import 'workspace.dart';
import 'iey_ink.dart';

class RecordPage extends StatefulWidget {
  const RecordPage({super.key});
  @override
  State<RecordPage> createState() => _RecordState();
}

class _RecordState extends State<RecordPage> {
  late final RecordVisit data;
  final originalScroll = TrackScroll(), filterScroll = TrackScroll();
  TrackScroll get scroll => data.view.opened ? filterScroll : originalScroll;
  bool shuffling = false;

  @override
  void initState() {
    super.initState();
    final w = context.getInheritedWidgetOfExactType<Workspace>()!;
    data = w.entry!.remember(
      () => RecordVisit(w.session, w.page.args['id'], w.page.kind == 'album'),
    );
    final target = w.entry!.locate;
    if (target != null) data.view.restore(target.filter);
    data.resume(targetId: target?.song.id);
  }

  @override
  void dispose() {
    originalScroll.dispose();
    filterScroll.dispose();
    super.dispose();
  }

  void changed() {
    if (scroll.hasClients) scroll.jumpTo(0);
    if (data.view.filtered && !data.complete) data.load();
  }

  void close() {
    FocusScope.of(context).unfocus();
    data.view.close();
  }

  Future<void> shuffle(Player p, PlaySource source) async {
    final selection = p.selection;
    bool valid() => mounted && selection == p.selection && p.roomSelect == null;
    setState(() => shuffling = true);
    try {
      if (!data.complete) await data.load(requireAll: valid);
      if (!mounted || !valid()) return;
      if (!data.complete) {
        message(context, '没有加载完全部曲目，请重试');
        return;
      }
      p.fromSource(source, data.tracksLoaded, shuffle: true);
    } finally {
      if (mounted) setState(() => shuffling = false);
    }
  }

  Future<void> manage(bool edit, Json entry) async {
    final w = Workspace.of(context);
    final result = await showDialog<PlaylistChange>(
      context: context,
      builder: (_) => PlaylistManager(data, entry, canEdit: edit),
    );
    if (!mounted) return;
    if (result == PlaylistChange.deleted) w.back();
    if (result == PlaylistChange.edited) data.refresh();
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    return ListenableBuilder(
      listenable: Listenable.merge([data, data.view]),
      builder: (context, _) {
        final page = w.page, detail = data.detail;
        final album = data.album, id = data.id;
        final sample = page.args['item'] as Json?;
        final entry = (album ? detail : detail?['summary'] as Json?) ?? sample;
        final cover =
            (detail?['cover'] ?? entry?['cover'] ?? sample?['cover'])
                as String?;
        final title = (entry?['title'] ?? page.title) as String;
        final s = w.session;
        final mine = !album && s.id != null && entry?['owner'] == s.id;
        final editable = mine && entry?['favorites'] != true;
        final artists = ((entry?['artists'] as List?) ?? []).cast<String>();
        final artist = artists.isEmpty
            ? ((entry?['by'] as String?) ?? '')
            : artists.join(' / ');
        final view = data.view;
        final filtering = view.opened, filtered = view.filtered;
        final blocked =
            filtered && !data.complete && data.error == null || view.sorting;
        final songs = view.rows;
        if (!blocked && !data.loading && detail != null) {
          scroll.locate(w.entry, songs);
        }
        final count = detail == null
            ? ''
            : filtered && !data.complete
            ? '已加载 ${data.tracksLoaded.length} / ${data.total} 首'
            : filtered
            ? '${songs.length} / ${data.total} 首'
            : '${data.total} 首';
        final origin = PlaySource(page.kind, title, page.args, view.identity);
        final p = w.player;
        final resume = p.owns(origin);
        final pinned = Prefs.of(context);
        final pin = pinned.pins.contains(id);
        final inLibrary = !album && s.playlists.any((el) => el['id'] == id);
        final save = s.id != null && (album || !mine && detail != null);

        Widget actions(double width) => Wrap(
          spacing: 8,
          runSpacing: 6,
          alignment: WrapAlignment.center,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            if (songs.isNotEmpty || resume)
              CollectionPlayback(
                available:
                    width - 56 * ((save ? 1 : 0) + (inLibrary ? 1 : 0) + 1),
                play: () => p.fromSource(
                  origin,
                  songs,
                  remaining: filtered ? const [] : data.remaining,
                ),
                playing: resume && p.playing,
                resume: resume,
                busy: shuffling,
                shuffle:
                    (album ? songs.length > 1 : data.total > 1) &&
                        p.roomSelect == null
                    ? () => shuffle(p, origin)
                    : null,
              ),
            if (save)
              BookmarkAction(
                kind: page.kind,
                id: id,
                saved: album
                    ? null
                    : inLibrary || entry?['saved'] == true && s.syncing,
              ),
            if (inLibrary)
              QuietIconButton(
                tooltip: pin ? '取消固定到首页' : '固定到首页',
                onPressed: () => pinned.pin(id),
                icon: Icon(pin ? Icons.push_pin : Icons.push_pin_outlined),
              ),
            QuietIconButton(
              tooltip: '复制链接',
              onPressed: () => copyLink(context, page.kind, id),
              icon: const Icon(Icons.content_copy_rounded),
            ),
          ],
        );

        return CoverTheme(
          surface: true,
          fallback: data.tracksLoaded.firstOrNull?.cover,
          url: cover,
          child: Builder(
            builder: (context) {
              final theme = Theme.of(context);
              final scale = math.max(
                1,
                MediaQuery.textScalerOf(context).scale(14) / 14,
              );
              return CollectionFrame(
                controller: scroll,
                title: title,
                subtitle: album ? artist : '',
                cover: cover,
                playlistId: album ? null : id,
                albumId: album ? id : null,
                filter: filtering
                    ? TrackTools(
                        view,
                        changed: changed,
                        close: close,
                        exitLabel: '退出歌单查找',
                      )
                    : null,
                actions: [
                  if (!album && detail != null) ...[
                    if (MediaQuery.sizeOf(context).width > 420 * scale)
                      ListenableBuilder(
                        listenable: scroll,
                        child: Padding(
                          padding: const EdgeInsets.only(right: 8),
                          child: Text(count, style: theme.textTheme.labelLarge),
                        ),
                        builder: (_, child) => Opacity(
                          opacity: scroll.hasClients && scroll.offset >= 160
                              ? 1
                              : 0,
                          child: child,
                        ),
                      ),
                    if (editable)
                      TextButton(
                        onPressed: () => manage(true, entry!),
                        child: const Text('管理'),
                      )
                    else if (s.id != null && entry != null && data.total > 0)
                      QuietIconButton(
                        tooltip: '批量保存到歌单',
                        onPressed: () => manage(false, entry),
                        icon: const Icon(Icons.playlist_add_rounded),
                      ),
                    QuietIconButton(
                      tooltip: '歌单内查找和排序',
                      onPressed: () => view.set(open: true),
                      icon: const Icon(Icons.search_rounded),
                    ),
                  ],
                ],
                content: (slot, gutter) {
                  final visible = filtered
                      ? songs.length
                      : math.min(data.wanted, songs.length);
                  final more =
                      !filtered && visible < data.total && data.error == null;
                  final status = view.sorting
                      ? '正在整理曲目'
                      : shuffling
                      ? '正在准备随机播放'
                      : filtered
                      ? '正在加载全部曲目'
                      : album
                      ? '正在加载曲目'
                      : '正在加载歌单';
                  final failure = Notice(
                    data.error ?? '',
                    action: '重试',
                    onTap: () => data.load(),
                  );
                  return CustomScrollView(
                    key: PageStorageKey(filtering ? 'filter' : 'tracks'),
                    controller: scroll,
                    slivers: [
                      if (!filtering && entry != null)
                        SliverPadding(
                          padding: EdgeInsets.symmetric(horizontal: gutter),
                          sliver: SliverToBoxAdapter(
                            child: LayoutBuilder(
                              builder: (context, box) {
                                final narrow =
                                    box.maxWidth < (album ? 580 : 540) * scale;
                                final side = narrow
                                    ? math.min(136.0, box.maxWidth * .31)
                                    : (box.maxWidth * (album ? 0.27 : 0.23))
                                          .clamp(album ? 136.0 : 130.0, 164.0);
                                return CollectionHero(
                                  art: SizedBox.square(
                                    key: slot,
                                    dimension: side,
                                  ),
                                  actions: actions,
                                  details: _RecordDetails(
                                    album: album,
                                    title: title,
                                    narrow: narrow,
                                    artists: artists,
                                    artist: artist,
                                    entry: entry,
                                    data: data,
                                  ),
                                );
                              },
                            ),
                          ),
                        ),
                      if (detail != null && (!album || songs.isNotEmpty))
                        SliverToBoxAdapter(
                          child: Container(
                            height: 56,
                            padding: EdgeInsets.symmetric(horizontal: gutter),
                            child: Row(
                              children: [
                                Expanded(
                                  child: Text(
                                    '曲目',
                                    style: theme.textTheme.titleLarge,
                                  ),
                                ),
                                if (!album)
                                  Text(
                                    count,
                                    style: theme.textTheme.labelLarge,
                                  ),
                              ],
                            ),
                          ),
                        ),
                      if (data.error != null)
                        SliverToBoxAdapter(child: failure),
                      if (blocked || visible == 0 && data.loading)
                        SliverToBoxAdapter(
                          child: Padding(
                            padding: EdgeInsets.symmetric(
                              horizontal: gutter,
                              vertical: 8,
                            ),
                            child: LoadingTracks(status),
                          ),
                        )
                      else if (visible == 0 && data.error == null)
                        SliverToBoxAdapter(
                          child: Notice(
                            filtered
                                ? '没有匹配的曲目'
                                : album
                                ? '暂无曲目'
                                : '这张歌单还没有曲目',
                          ),
                        )
                      else
                        SliverPadding(
                          padding: EdgeInsets.fromLTRB(
                            gutter,
                            1,
                            gutter,
                            gutter + PageInsets.bottom(context),
                          ),
                          sliver: SliverList.builder(
                            key: scroll.rowsKey,
                            itemCount: visible + (more || data.loading ? 1 : 0),
                            itemBuilder: (_, i) {
                              if (i == visible) {
                                return data.loading
                                    ? _Loading(label: status)
                                    : PageEnd(
                                        key: ValueKey(visible),
                                        load: data.next,
                                      );
                              }
                              return TrackRow(
                                songs,
                                i,
                                origin,
                                key: ValueKey((i, songs[i])),
                                style: album ? RowStyle.album : RowStyle.track,
                                ordinal: i + 1,
                                last:
                                    i == (filtered ? visible : data.total) - 1,
                                subtitle: album && songs[i].artist == artist
                                    ? ''
                                    : null,
                                fallbackCover: album ? cover : null,
                                refresh: data.refresh,
                                onChoose: () => p.fromSource(
                                  origin,
                                  songs,
                                  at: i,
                                  remaining: filtered
                                      ? const []
                                      : data.remaining,
                                ),
                              );
                            },
                          ),
                        ),
                    ],
                  );
                },
              );
            },
          ),
        );
      },
    );
  }
}

class _Loading extends StatelessWidget {
  const _Loading({required this.label});
  final String label;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.all(24),
    child: Row(
      mainAxisAlignment: MainAxisAlignment.center,
      spacing: 12,
      children: [
        const SizedBox.square(dimension: 22, child: Busy()),
        Text(label),
      ],
    ),
  );
}

class _RecordDetails extends StatelessWidget {
  const _RecordDetails({
    required this.album,
    required this.title,
    required this.narrow,
    required this.artists,
    required this.artist,
    required this.entry,
    required this.data,
  });
  final bool album, narrow;
  final String title, artist;
  final List<String> artists;
  final Json entry;
  final RecordVisit data;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final t = Theme.of(context), c = t.colorScheme;
    final titleStyle = narrow
        ? t.textTheme.headlineSmall
        : album
        ? t.textTheme.displaySmall
        : t.textTheme.headlineLarge;
    final detail = data.detail;
    final refs = (detail?['artistRefs'] as List?)?.cast<Json>() ?? const [];
    final date = entry['published'] as int?;
    final curator = (detail?['by'] ?? entry['by']) as String?;
    final description = (detail?['description'] as String?)?.trim() ?? '';
    final count = detail == null ? entry['size'] as int? ?? 0 : data.total;
    final seconds = album
        ? data.tracksLoaded.fold<int>(0, (sum, t) => sum + t.duration) ~/ 1000
        : 0;
    final style = titleStyle?.copyWith(
      fontWeight: album ? FontWeight.bold : FontWeight.w600,
      color: c.onSurface,
    );
    final heading = Text(title, style: style);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 6,
      children: [
        if (album)
          heading
        else
          SharedArt(
            'playlist',
            data.id,
            title: title,
            style: style,
            child: heading,
          ),
        if (album) ...[
          if (artists.isNotEmpty)
            Wrap(
              spacing: 2,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                for (final name in artists)
                  if (refs.where((e) => e['name'] == name).firstOrNull
                      case final Json ref)
                    TextButton(
                      style: TextButton.styleFrom(
                        minimumSize: const Size(34, 34),
                        padding: const EdgeInsets.symmetric(horizontal: 8),
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                        textStyle: t.textTheme.titleMedium,
                      ),
                      onPressed: () => w.go('artist', name, {'id': ref['id']}),
                      child: Text(name),
                    )
                  else
                    Text(name, style: t.textTheme.titleMedium),
              ],
            )
          else if (artist.isNotEmpty)
            Text(artist),
          if (date != null && date > 0)
            Text(releaseDate(date), style: t.textTheme.bodyMedium),
          if (count > 0)
            Wrap(
              spacing: 14,
              children: [
                Text('$count 首'),
                if (seconds > 0) Text(listeningDuration(seconds)),
              ],
            ),
        ] else ...[
          if (curator != null && curator.isNotEmpty)
            IeyInk(
              onTap: entry['owner'] == null
                  ? null
                  : () => w.go('listener', curator, {'id': entry['owner']}),
              child: Text(
                '$curator 创建',
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: t.textTheme.bodyMedium?.copyWith(
                  color: c.onSurfaceVariant,
                ),
              ),
            ),
          if (description.isNotEmpty) DescriptionPreview('歌单简介', description),
        ],
      ],
    );
  }
}

/// Match the measured line break before exposing the long description.
class DescriptionPreview extends StatelessWidget {
  const DescriptionPreview(
    this.title,
    this.description, {
    super.key,
    this.lines = 2,
    this.style,
  });
  final int lines;
  final String title, description;
  final TextStyle? style;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final ink =
        style ??
        theme.textTheme.bodyMedium!.copyWith(
          color: theme.colorScheme.onSurfaceVariant,
        );
    return LayoutBuilder(
      builder: (context, box) {
        final measure = TextPainter(
          text: TextSpan(
            text: description,
            style: DefaultTextStyle.of(context).style.merge(ink),
          ),
          textDirection: Directionality.of(context),
          textScaler: MediaQuery.textScalerOf(context),
          maxLines: lines,
          ellipsis: '…',
        )..layout(maxWidth: box.maxWidth);
        final clipped = measure.didExceedMaxLines;
        measure.dispose();
        return Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              description,
              maxLines: lines,
              overflow: TextOverflow.ellipsis,
              style: ink,
            ),
            if (clipped)
              SizedBox(
                height: 48,
                child: TextButton(
                  onPressed: () => showDialog<void>(
                    context: context,
                    builder: (ctx) => Dialog(
                      insetPadding: const EdgeInsets.symmetric(
                        horizontal: 24,
                        vertical: 16,
                      ),
                      constraints: BoxConstraints(
                        maxWidth: 640,
                        maxHeight: math.min(
                          720.0,
                          MediaQuery.sizeOf(ctx).height * .78,
                        ),
                      ),
                      backgroundColor: theme.colorScheme.surfaceContainerHigh,
                      child: Padding(
                        padding: const EdgeInsets.only(bottom: 28),
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Padding(
                              padding: const EdgeInsets.fromLTRB(
                                28,
                                16,
                                16,
                                12,
                              ),
                              child: Row(
                                children: [
                                  Expanded(
                                    child: Text(
                                      title,
                                      style: theme.textTheme.headlineSmall,
                                    ),
                                  ),
                                  QuietIconButton(
                                    tooltip: '关闭',
                                    onPressed: () => Navigator.pop(ctx),
                                    icon: const Icon(Icons.close_rounded),
                                  ),
                                ],
                              ),
                            ),
                            Flexible(
                              child: SingleChildScrollView(
                                primary: false,
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 28,
                                ),
                                child: SizedBox(
                                  width: double.infinity,
                                  child: SelectableText(
                                    description,
                                    style: theme.textTheme.bodyLarge?.copyWith(
                                      height: 27 / 16,
                                      color: theme.colorScheme.onSurface,
                                    ),
                                  ),
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                  child: const Text('完整简介'),
                ),
              ),
          ],
        );
      },
    );
  }
}
