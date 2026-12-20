import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/theme.dart';
import '../discovery/artist_link.dart';
import '../discovery/search.dart';
import '../player/quality_menu.dart';
import '../settings/playback_options.dart';
import '../shell/workspace.dart';
import 'result_row.dart';
import 'track_row.dart';

class SongDetails extends StatefulWidget {
  const SongDetails({super.key, required this.song});
  final Track song;
  @override
  State<SongDetails> createState() => _SongDetailsState();
}

class _SongDetailsState extends State<SongDetails> {
  late Json sections;
  late final ScrollController scroll;

  @override
  void initState() {
    super.initState();
    final storage = PageStorage.of(context);
    final key = ('details', widget.song.id ?? widget.song.path);
    // Keep this position separate from the scrollables inside selectable text.
    scroll =
        ScrollController(
          keepScrollOffset: false,
          initialScrollOffset:
              storage.readState(context, identifier: key) as double? ?? 0,
        )..addListener(() {
          storage.writeState(context, scroll.offset, identifier: key);
        });
  }

  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  final failed = <String>{};
  final pending = <String>{};
  int? plays, lastPlayed;
  bool started = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (started) return;
    started = true;
    final w = Workspace.listening(context);
    final song = widget.song;
    sections = song.id == null ? {} : w.session.music.songDetails(song.id!);
    if (song.id == null) return;
    for (final section in [
      'metadata',
      'info',
      'similar',
      'context',
      if (song.artistId != null) 'artist_albums',
    ]) {
      if (!sections.containsKey(section)) fetch(section);
    }
    if (w.session.id != null) {
      final day = w.daily?.today ?? calendarDay(DateTime.now());
      w.session.music.ranking(day, false).then((ranking) {
        final i = ranking.songs.indexWhere((s) => s.id == song.id);
        if (i >= 0 && mounted) setState(() => plays = ranking.counts[i]);
      }, onError: (Object _) {});
      w.session.recent().then((recent) {
        final when = recent.where((s) => s['id'] == song.id).firstOrNull?['at'];
        if (when is int && mounted) setState(() => lastPlayed = when);
      }, onError: (Object _) {});
    }
  }

  Future<void> fetch(String kind) async {
    final song = widget.song;
    final albums = kind == 'artist_albums';
    pending.add(kind);
    failed.remove(kind);
    try {
      sections[kind] = await library(kind, {
        'id': albums ? song.artistId : song.id,
        if (albums) 'offset': 0,
      });
    } catch (_) {
      failed.add(kind);
    } finally {
      if (mounted) setState(() => pending.remove(kind));
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: Prefs.of(context).statistics,
    builder: (context, _) => _content(context),
  );

  Widget _content(BuildContext context) {
    final song = widget.song;
    final w = Workspace.listening(context);
    final t = Theme.of(context);
    final current = w.player.track;
    final playing =
        current != null &&
        (song.id == null ? song.path == current.path : song.id == current.id);
    final format = playing ? w.player.format : const <String, dynamic>{};
    final facts = sections['metadata'] as Json?;
    List<Json> list(String kind) =>
        (sections[kind] as List?)?.cast<Json>() ?? const [];

    final similar = tracks(list('similar')).take(6).toList();
    final lists = list('context');
    final albums = list('artist_albums')
        .where((a) => a['id'] != song.albumId)
        .take(4)
        .toList();
    final recent = Prefs.of(context).recent
        .where((e) => e['id'] == song.id)
        .firstOrNull;
    final heard = (recent?['heardMs'] as int? ?? 0) ~/ 1000;
    final localTime = recent?['at'] as int? ?? 0;
    final latest = localTime > (lastPlayed ?? 0) ? localTime : lastPlayed;
    final c = t.colorScheme;
    final quality = qualities.entries
        .where((e) => e.key == format['quality'])
        .firstOrNull;
    String date(int ms) => dateKey(DateTime.fromMillisecondsSinceEpoch(ms));
    Widget heading(String title, [String? more]) {
      final label = Text(
        title,
        style: t.textTheme.titleMedium?.copyWith(color: c.primary),
      );
      return Padding(
        padding: const EdgeInsets.only(top: 14, bottom: 6),
        child: more == null
            ? label
            : IeyInk(
                borderRadius: BorderRadius.circular(6),
                onTap: () => w.go(more, more == 'info' ? '制作人员' : '收录歌单', {
                  'id': song.id,
                  'song': song,
                  'rows': list(more),
                }),
                child: Row(
                  children: [
                    Expanded(child: label),
                    Icon(Glyph.forward, size: 18, color: c.primary),
                  ],
                ),
              ),
      );
    }

    List<Widget> group(
      String name,
      Map<String, String> values, {
      Widget? lead,
      String? more,
    }) => [
      if (values.isNotEmpty || lead != null) ...[
        heading(name, more),
        Padding(
          padding: const EdgeInsets.only(bottom: 2),
          child: DetailGroup(values, lead: lead),
        ),
      ],
    ];
    Widget entry(String kind, Json item, String label, int index, int length) =>
        ResultRow(
          index: index,
          length: length,
          title: item['title'],
          subtitle: label,
          leading: Artwork(
            item['cover'],
            size: 40,
            radius: 8,
            memoryOnly: kind == 'artist',
            playlistId: kind == 'playlist' ? item['id'] : null,
          ),
          onTap: item['id'] == null
              ? null
              : () =>
                    w.go(kind, item['title'], {'id': item['id'], 'item': item}),
        );
    final hasAlbum = song.album.isNotEmpty;
    final count = song.artists.length + (hasAlbum ? 1 : 0);
    final origin = PlaySource('similar', '相似歌曲', {'id': song.id});
    return ListView(
      controller: scroll,
      padding: const EdgeInsets.all(listeningInset),
      children: [
        Padding(
          padding: const EdgeInsets.only(bottom: 16),
          child: Row(
            spacing: 14,
            children: [
              Artwork(song.cover, size: 76, radius: 16),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(song.title, style: t.textTheme.titleLarge),
                    Text(
                      song.artist,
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
        ),
        if (!playing && current != null)
          Align(
            alignment: Alignment.centerLeft,
            child: TextButton(
              onPressed: () =>
                  w.go('details', current.title, {'song': current}),
              child: const Text('返回正在播放'),
            ),
          ),
        if (hasAlbum)
          entry(
            'album',
            {
              'id': song.albumId,
              'title': song.album,
              'cover': song.cover,
              'by': song.artist,
            },
            '收录专辑',
            0,
            count,
          ),
        for (final (i, artist) in song.artists.indexed)
          ResultRow(
            key: ValueKey(artist['id']),
            index: i + (hasAlbum ? 1 : 0),
            length: count,
            leading: ArtistPortrait(artist['id'], size: 40),
            title: artist['name'],
            subtitle: '艺人',
            onTap: () => w.go('artist', artist['name'], {'id': artist['id']}),
          ),
        ...group('歌曲百科与创作人员', {
          if (facts?['published'] case final int ms) '发行日期': date(ms),
          if (facts?['aliases'] case final List names when names.isNotEmpty)
            '别名': names.join(' / '),
          for (final item in list('info'))
            (item['title'] == '发行时间' ? '发行日期' : item['title']):
                (item['values'] as List).join(' / '),
        }, more: list('info').isEmpty ? null : 'info'),
        if (format.isNotEmpty)
          ...group('音频信息', {
            ...audioDetails(format),
            '大小': ?audioSize(format['bytes']),
          }, lead: quality == null ? null : QualityLabel(quality)),
        ...group('我的播放统计', {
          if (plays != null) '云端播放': '$plays 次',
          if (recent?['count'] case final int n) '本机播放': '$n 次',
          if (recent?['firstAt'] case final int ms) '本机首次': date(ms),
          if (heard > 0)
            '本机时长': heard < 60
                ? '$heard 秒'
                : '${heard ~/ 60} 分 ${heard % 60} 秒',
          if (latest != null && latest > 0) '最近播放': date(latest),
        }),
        if (similar.isNotEmpty) heading('相似歌曲'),
        for (int i = 0; i < similar.length; i++) TrackRow(similar, i, origin),
        if (lists.isNotEmpty) heading('包含这首歌的歌单', 'context'),
        for (final (i, row) in lists.indexed)
          entry(
            'playlist',
            row,
            (row['size'] ?? 0) > 0 ? '${row['size']} 首' : '歌单',
            i,
            lists.length,
          ),
        if (albums.isNotEmpty) heading('艺人的其他专辑'),
        for (final (i, row) in albums.indexed)
          entry(
            'album',
            row,
            row['published'] != null ? date(row['published']) : '专辑',
            i,
            albums.length,
          ),
        if (pending.contains('metadata')) const LinearProgressIndicator(),
        if (failed.isNotEmpty)
          TextButton(
            onPressed: () => setState(() {
              for (final kind in failed.toList()) {
                fetch(kind);
              }
            }),
            child: const Text('重新加载歌曲资料'),
          ),
      ],
    );
  }
}

class DetailGroup extends StatelessWidget {
  const DetailGroup(this.values, {super.key, this.lead});
  final Map<String, String> values;
  final Widget? lead;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final style = t.textTheme.bodyMedium;
    return Material(
      color: c.surfaceContainer,
      borderRadius: BorderRadius.circular(16),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          spacing: 10,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            ?lead,
            for (final item in values.entries)
              Row(
                children: [
                  SizedBox(
                    width: 94,
                    child: Text(
                      item.key,
                      style: style?.copyWith(color: c.onSurfaceVariant),
                    ),
                  ),
                  Expanded(child: SelectableText(item.value, style: style)),
                ],
              ),
          ],
        ),
      ),
    );
  }
}
