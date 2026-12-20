import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/native.dart';
import '../design/art_ink.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/moving_label.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';
import 'playlist_editor.dart';

typedef _Saved = ({int id, String text});

/// One destination picker for a song, queue selection or playlist copy.
Future<int?> saveSongs(
  BuildContext context,
  Session session,
  List<Track> songs, {
  int? exclude,
  bool fromSong = false,
}) async {
  final ids = songs.map((s) => s.id).whereType<int>().toSet().toList();
  if (ids.isEmpty) throw const MusicError('请选择在线歌曲');
  final song = fromSong ? songs.single : null;
  final compact = fromSong && MediaQuery.sizeOf(context).width < 600;
  final content = _Picker(session, song, ids, exclude, compact);
  final result = compact
      ? await showModalBottomSheet<_Saved>(
          context: context,
          useSafeArea: true,
          isScrollControlled: true,
          showDragHandle: true,
          barrierColor: Colors.black.withValues(alpha: .46),
          builder: (context) => Padding(
            padding: EdgeInsets.only(
              bottom: MediaQuery.viewInsetsOf(context).bottom,
            ),
            child: content,
          ),
        )
      : await showDialog<_Saved>(
          context: context,
          builder: (context) => !fromSong
              ? content
              : Dialog(
                  insetPadding: const EdgeInsets.all(16),
                  backgroundColor: Theme.of(context)
                      .colorScheme
                      .surfaceContainerHigh,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(28),
                  ),
                  child: content,
                ),
        );
  if (result == null) return null;
  if (context.mounted) message(context, result.text);
  return result.id;
}

class _Picker extends StatefulWidget {
  const _Picker(this.session, this.song, this.ids, this.exclude, this.compact);
  final Session session;
  final Track? song;
  final List<int> ids;
  final int? exclude;
  final bool compact;

  @override
  State<_Picker> createState() => _PickerState();
}

class _PickerState extends State<_Picker> {
  final query = TextEditingController();
  int? pending, failed;
  bool get single => widget.song != null;

  @override
  void dispose() {
    query.dispose();
    super.dispose();
  }

  Future<void> add(Json list) async {
    if (pending != null) return;
    final session = widget.session;
    final id = list['id'] as int;
    setState(() {
      pending = id;
      failed = null;
    });
    try {
      final already =
          single &&
          await session.change('add', {'id': id, 'song': widget.ids.single}) ==
              true;
      if (!single) {
        await session.change('edit_tracks', {
          'id': id,
          'operation': 'add',
          'ids': widget.ids,
        });
      }
      unawaited(session.refresh());
      if (!mounted) return;
      final name = list['title'];
      Navigator.pop(context, (
        id: id,
        text: already ? '这首歌已在《$name》' : '已收藏到《$name》',
      ));
    } catch (_) {
      if (!mounted) return;
      setState(() {
        pending = null;
        failed = id;
      });
    }
  }

  Future<void> create() async {
    final created = await createPlaylist(
      context,
      widget.session,
      destination: single
          ? '《${widget.song!.title}》'
          : '${widget.ids.length} 首歌',
    );
    if (!mounted || created == null) return;
    query.clear();
    await add(created);
  }

  Widget destination(ThemeData t, Json list) {
    final c = t.colorScheme;
    final small = t.textTheme.bodySmall?.copyWith(color: c.onSurfaceVariant);
    final id = list['id'] as int;
    final retry = failed == id;
    return Material(
      key: ValueKey(id),
      color: c.surfaceContainerHighest,
      child: ArtInk(
        artworkUrl: list['cover'],
        onTap: pending == null ? () => add(list) : null,
        child: Container(
          constraints: const BoxConstraints(minHeight: 64),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
          child: Row(
            spacing: 12,
            children: [
              Artwork(list['cover'], size: 46, radius: 7, playlistId: id),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    MovingLabel(
                      list['title'],
                      style: t.textTheme.titleSmall,
                      hoverOnly: true,
                      maxLines: 2,
                    ),
                    Text(
                      retry ? '收藏失败，点按重试' : '${list['size'] ?? 0} 首',
                      style: retry ? small?.copyWith(color: c.error) : small,
                    ),
                  ],
                ),
              ),
              if (pending == id)
                const SizedBox.square(
                  dimension: 22,
                  child: CircularProgressIndicator(strokeWidth: 2),
                )
              else
                Icon(Glyph.add, size: 20, color: c.onSurfaceVariant),
            ],
          ),
        ),
      ),
    );
  }

  Widget bulk(BuildContext context, List<Json> visible) {
    final busy = pending != null;
    final t = Theme.of(context);
    return PopScope(
      canPop: !busy,
      child: AlertDialog(
        title: Text('将 ${widget.ids.length} 首歌加入歌单'),
        content: SizedBox(
          width: 404,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            spacing: 8,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              TextField(
                controller: query,
                enabled: !busy,
                decoration: const InputDecoration(
                  labelText: '查找自建歌单',
                  border: OutlineInputBorder(),
                ),
                onChanged: (_) => setState(() {}),
              ),
              if (busy) const LinearProgressIndicator(),
              if (failed != null)
                Text(
                  '未能确认全部歌曲已添加',
                  style: TextStyle(color: t.colorScheme.error),
                ),
              if (visible.isEmpty)
                const Text('没有匹配的自建歌单')
              else
                Flexible(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxHeight: 360),
                    child: ListView.builder(
                      shrinkWrap: true,
                      itemCount: visible.length,
                      itemBuilder: (context, index) {
                        final list = visible[index];
                        return TextButton(
                          style: TextButton.styleFrom(
                            alignment: Alignment.centerLeft,
                            minimumSize: const Size(48, 48),
                          ),
                          onPressed: busy ? null : () => add(list),
                          child: MovingLabel(
                            list['title'],
                            style: t.textTheme.titleSmall,
                            hoverOnly: true,
                          ),
                        );
                      },
                    ),
                  ),
                ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: busy ? null : create,
            child: const Text('新建歌单'),
          ),
          TextButton(
            onPressed: busy ? null : () => Navigator.pop(context),
            child: const Text('取消'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.session,
    builder: (context, _) {
      final session = widget.session, song = widget.song;
      final t = Theme.of(context), c = t.colorScheme;
      final editable = session.playlists
          .where(
            (row) => row['owner'] == session.id && row['id'] != widget.exclude,
          )
          .toList();
      final filter = !single || editable.length >= 8
          ? query.text.trim().toLowerCase()
          : '';
      final visible = filter.isEmpty
          ? editable
          : editable
                .where(
                  (row) =>
                      (row['title'] as String).toLowerCase().contains(filter),
                )
                .toList();
      if (song == null) return bulk(context, visible);
      final small = t.textTheme.bodySmall?.copyWith(color: c.onSurfaceVariant);
      return PopScope(
        canPop: pending == null,
        child: Semantics(
          namesRoute: true,
          label: '收藏到歌单',
          child: Container(
            constraints: BoxConstraints(
              maxWidth: 480,
              maxHeight:
                  MediaQuery.sizeOf(context).height *
                  (widget.compact ? .85 : .9),
            ),
            padding: const EdgeInsets.symmetric(horizontal: 18),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Padding(
                  padding: EdgeInsets.only(
                    top: widget.compact ? 0 : 18,
                    bottom: 18,
                  ),
                  child: Row(
                    spacing: 12,
                    children: [
                      Artwork(song.cover, size: 60, radius: 10),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '收藏到歌单',
                              style: t.textTheme.labelLarge?.copyWith(
                                color: c.primary,
                              ),
                            ),
                            MovingLabel(
                              song.title,
                              style: t.textTheme.headlineSmall,
                              maxLines: 2,
                            ),
                            MovingLabel(song.artist, style: small),
                          ],
                        ),
                      ),
                      SizedBox.square(
                        dimension: 48,
                        child: QuietIconButton(
                          tooltip: '关闭歌单选择',
                          onPressed: pending == null
                              ? () => Navigator.pop(context)
                              : null,
                          icon: const Icon(Glyph.close),
                        ),
                      ),
                    ],
                  ),
                ),
                if (editable.length >= 8)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: TextField(
                      controller: query,
                      enabled: pending == null,
                      onChanged: (_) => setState(() {}),
                      decoration: InputDecoration(
                        labelText: '搜索我的歌单',
                        prefixIcon: const Icon(Glyph.search),
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(16),
                        ),
                      ),
                    ),
                  ),
                if (visible.isEmpty)
                  Flexible(
                    child: SingleChildScrollView(
                      padding: const EdgeInsets.symmetric(vertical: 18),
                      child: Center(
                        child: session.syncing
                            ? const Busy()
                            : session.syncError != null && session.lists.isEmpty
                            ? TextButton(
                                onPressed: session.refresh,
                                child: const Text('歌单加载失败，重试'),
                              )
                            : Text(
                                editable.isEmpty ? '还没有自建歌单' : '没有匹配的歌单',
                                style: t.textTheme.bodyMedium?.copyWith(
                                  color: c.onSurfaceVariant,
                                ),
                              ),
                      ),
                    ),
                  )
                else
                  Flexible(
                    child: ClipRRect(
                      borderRadius: BorderRadius.circular(18),
                      child: ListView.separated(
                        shrinkWrap: true,
                        itemCount: visible.length,
                        separatorBuilder: (_, _) => const SizedBox(height: 2),
                        itemBuilder: (_, i) => destination(t, visible[i]),
                      ),
                    ),
                  ),
                Align(
                  alignment: Alignment.centerLeft,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 4),
                    child: TextButton.icon(
                      onPressed: pending == null && session.id != null
                          ? create
                          : null,
                      style: TextButton.styleFrom(
                        minimumSize: const Size(48, 48),
                      ),
                      icon: const Icon(Glyph.add, size: 18),
                      label: const Text('新建歌单'),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      );
    },
  );
}
