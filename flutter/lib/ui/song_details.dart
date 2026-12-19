import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'actions.dart';
import 'design.dart';
import 'moving_label.dart';
import 'playback_options.dart';
import 'search.dart';
import 'artist_link.dart';
import 'workspace.dart';

class SongDetails extends StatefulWidget {
  const SongDetails({super.key, required this.song});
  final Track song;
  @override
  State<SongDetails> createState() => _SongDetailsState();
}

class _SongDetailsState extends State<SongDetails> {
  final sections = <String, Object?>{};
  final failed = <String>{};
  final pending = <String>{};
  @override
  void initState() {
    super.initState();
    final song = widget.song;
    if (song.id == null) return;
    for (final section in [
      'metadata',
      'info',
      'similar',
      'context',
      if (song.artistId != null) 'artist_albums',
    ]) {
      fetch(section);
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
  Widget build(BuildContext context) {
    final song = widget.song;
    final w = Workspace.of(context);
    final t = Theme.of(context);
    final current = w.player.track;
    final playing =
        current != null &&
        (song.id == null ? song.path == current.path : song.id == current.id);
    final format = playing ? w.player.format : const <String, dynamic>{};
    final facts = sections['metadata'] as Json?;
    List<Json> list(String kind) =>
        (sections[kind] as List?)?.cast<Json>() ?? const [];
    final similar = tracks(list('similar'));
    final lists = list('context').take(4);
    final albums = list('artist_albums')
        .where((a) => a['id'] != song.albumId)
        .take(4);
    final recent = Prefs.of(context).recent
        .where((e) => e['id'] == song.id)
        .firstOrNull;
    String date(int ms) =>
        DateTime.fromMillisecondsSinceEpoch(ms).toString().split(' ').first;
    Widget heading(String title) => Padding(
      padding: const EdgeInsets.only(top: 20, bottom: 6),
      child: Text(
        title,
        style: t.textTheme.titleMedium?.copyWith(color: t.colorScheme.primary),
      ),
    );
    List<Widget> group(String name, Map<String, String> values) => [
      if (values.isNotEmpty) ...[
        heading(name),
        Material(
          color: t.colorScheme.surfaceContainer,
          borderRadius: BorderRadius.circular(18),
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              spacing: 9,
              children: [
                for (final item in values.entries)
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      SizedBox(
                        width: 88,
                        child: Text(
                          item.key,
                          style: TextStyle(
                            color: t.colorScheme.onSurfaceVariant,
                          ),
                        ),
                      ),
                      Expanded(child: SelectableText(item.value)),
                    ],
                  ),
              ],
            ),
          ),
        ),
      ],
    ];
    Widget entry(String kind, Json item, String label) => ListTile(
      contentPadding: const EdgeInsets.symmetric(horizontal: 6),
      leading: Artwork(
        item['cover'],
        size: 46,
        playlistId: kind == 'playlist' ? item['id'] : null,
      ),
      title: MovingLabel(item['title'], hoverOnly: true),
      subtitle: Text(label),
      onTap: item['id'] == null
          ? null
          : () => w.go(kind, item['title'], {'id': item['id'], 'item': item}),
    );
    return ListView(
      key: PageStorageKey(('details', song.id ?? song.path)),
      padding: const EdgeInsets.fromLTRB(16, 10, 16, 32),
      children: [
        Row(
          spacing: 14,
          children: [
            Artwork(song.cover, size: 76, radius: 16),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(song.title, style: t.textTheme.titleLarge),
                  Text(song.artist, style: t.textTheme.bodyMedium),
                ],
              ),
            ),
            if (song.id != null)
              IconButton(
                tooltip: '复制歌曲链接',
                onPressed: () => copyLink(context, 'song', song.id!),
                icon: const Icon(Icons.link_rounded),
              ),
          ],
        ),
        if (!playing && current != null)
          TextButton(
            onPressed: () => w.go('details', current.title, {'song': current}),
            child: const Text('返回正在播放'),
          ),
        if (song.album.isNotEmpty)
          entry('album', {
            'id': song.albumId,
            'title': song.album,
            'cover': song.cover,
          }, '收录专辑'),
        for (final a in song.artists)
          ArtistTile(key: ValueKey(a['id']), artist: a),
        ...group('歌曲百科与创作人员', {
          if (facts?['published'] case final int ms) '发行日期': date(ms),
          if (facts?['aliases'] case final List names when names.isNotEmpty)
            '别名': names.join(' / '),
          for (final item in list('info'))
            (item['title'] == '发行时间' ? '发行日期' : item['title']):
                (item['values'] as List).join(' / '),
        }),
        ...group('音频信息', {
          if (song.duration > 0) '时长': timeLabel(song.duration),
          '音质': ?qualities[format['quality']],
          if (format['codec'] case final String codec) '格式': codec,
          if (format['hz'] case final int hz) '采样率': '${hz / 1000} kHz',
          if (format['bps'] case final int bps)
            '码率': '${(bps / 1000).round()} kbps',
          if (format['bytes'] case final int bytes)
            '大小': '${(bytes / 1048576).toStringAsFixed(1)} MB',
        }),
        ...group('我的播放统计', {
          if (recent?['count'] case final int count) '本机播放': '$count 次',
          if (recent?['at'] case final int ms) '最近播放': date(ms),
        }),
        if (similar.isNotEmpty) heading('相似歌曲'),
        for (int i = 0; i < similar.length; i++)
          PanelSong(similar, 'similar', i, source: song.id),
        if (lists.isNotEmpty) heading('包含这首歌的歌单'),
        for (final row in lists) entry('playlist', row, '${row["size"]} 首'),
        if (albums.isNotEmpty) heading('艺人的其他专辑'),
        for (final row in albums) entry('album', row, row['by'] ?? '专辑'),
        if (pending.isNotEmpty) const LinearProgressIndicator(),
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

class PanelSong extends StatelessWidget {
  const PanelSong(this.rows, this.kind, this.index, {this.source, super.key});
  final List<Track> rows;
  final String kind;
  final int index;
  final int? source;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final song = rows[index];
    final origin = PlaySource(kind, kind == 'recent' ? '最近播放' : '相似歌曲', {
      if (source != null) 'id': source,
    });
    final chosen = w.player.currentRow(origin, rows, index);
    return ListTile(
      contentPadding: const EdgeInsets.only(left: 6),
      selected: chosen,
      leading: Artwork(song.cover, size: 46),
      title: MovingLabel(song.title, hoverOnly: true),
      subtitle: MovingLabel(song.artist, hoverOnly: true),
      onTap: () => w.player.fromSource(origin, rows, at: index),
      trailing: SongActions(song: song, index: index),
    );
  }
}

class ArtistTile extends StatelessWidget {
  const ArtistTile({super.key, required this.artist});
  final Json artist;
  @override
  Widget build(BuildContext context) => ListTile(
    contentPadding: const EdgeInsets.symmetric(horizontal: 6),
    leading: ArtistPortrait(artist['id'], size: 46),
    title: Text(artist['name']),
    subtitle: const Text('艺人'),
    onTap: () =>
        Workspace.of(context)
            .go('artist', artist['name'], {'id': artist['id']}),
  );
}
