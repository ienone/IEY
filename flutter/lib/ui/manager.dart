import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/native.dart';
import '../core/track_view.dart';
import 'design.dart';
import 'glyph.dart';
import 'moving_label.dart';
import 'playlist_destination.dart';
import 'shelf.dart';
import 'workspace.dart';
import 'iey_ink.dart';

enum PlaylistChange { edited, deleted }

class PlaylistManager extends StatefulWidget {
  const PlaylistManager(
    this.data,
    this.entry, {
    super.key,
    required this.canEdit,
  });
  final RecordVisit data;
  final Json entry;
  final bool canEdit;
  @override
  State<PlaylistManager> createState() => _ManagerState();
}

class _ManagerState extends State<PlaylistManager> {
  RecordVisit get data => widget.data;
  late final title = TextEditingController(text: widget.entry['title']);
  late final description = TextEditingController(
    text: data.detail?['description'],
  );
  late bool tracks = !widget.canEdit;
  List<Track>? rows;
  final selected = <int>{};
  bool busy = false, loading = false;
  String? error;
  @override
  void initState() {
    super.initState();
    if (tracks) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) load();
      });
    }
  }

  @override
  void dispose() {
    title.dispose();
    description.dispose();
    super.dispose();
  }

  Future<void> load() async {
    if (rows != null || loading) return;
    setState(() {
      loading = true;
      error = null;
    });
    if (!data.complete) await data.load(requireAll: () => mounted && tracks);
    if (!mounted) return;
    setState(() {
      loading = false;
      if (data.complete) {
        rows = [...data.tracksLoaded];
      } else if (tracks) {
        error = '曲目加载失败';
      }
    });
  }

  Future<void> submit(String op) async {
    final session = data.session;
    final songs =
        rows?.where((s) => selected.contains(s.id)).toList() ?? const <Track>[];
    if (op == 'delete' || op == 'del') {
      final deleting = op == 'delete';
      final yes = await confirm(
        context,
        deleting
            ? '删除《${widget.entry['title']}》？'
            : '移除选中的 ${selected.length} 首歌曲？',
        deleting ? '将从账号中删除这张歌单，此操作不可撤销。' : '不会删除音乐文件或其他歌单中的歌曲。',
      );
      if (!mounted || !yes) return;
    }
    setState(() {
      busy = true;
      error = null;
    });
    try {
      if (op == 'copy') {
        await saveSongs(context, session, songs, exclude: data.id);
        return;
      }
      if (op == 'edit') {
        await session.change('edit', {
          'id': data.id,
          'name': title.text.trim(),
          'description': description.text,
        });
      } else if (op == 'delete') {
        await session.change('delete', {'id': data.id});
      } else {
        await session.change('edit_tracks', {
          'id': data.id,
          'operation': op,
          'ids': (op == 'order' ? rows! : songs).map((s) => s.id).toList(),
        });
      }
      await session.refresh();
      if (mounted) {
        Navigator.pop(
          context,
          op == 'delete' ? PlaylistChange.deleted : PlaylistChange.edited,
        );
      }
    } catch (e) {
      if (mounted) {
        setState(
          () => error = e is MusicError ? e.message : '未能确认全部更改，请重新查看歌单',
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  void move(int from, int to) =>
      setState(() => rows!.insert(to, rows!.removeAt(from)));

  Widget songs(ColorScheme c) {
    final items = rows;
    if (items == null) {
      return loading
          ? const LoadingTracks('正在加载全部曲目')
          : Notice(error ?? '曲目加载失败', action: '重试', onTap: load);
    }
    if (items.isEmpty) return const Notice('这张歌单还没有曲目');
    final canPick = selected.isNotEmpty && !busy;
    return Column(
      mainAxisSize: MainAxisSize.min,
      spacing: 8,
      children: [
        Material(
          borderRadius: BorderRadius.circular(28),
          color: c.secondaryContainer,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 8),
            child: Row(
              children: [
                TextButton(
                  onPressed: busy
                      ? null
                      : () => setState(() {
                          if (selected.length == items.length) {
                            selected.clear();
                          } else {
                            selected.addAll(items.map((s) => s.id!));
                          }
                        }),
                  child: Text(selected.length == items.length ? '取消全选' : '全选'),
                ),
                Expanded(
                  child: Text(
                    '${selected.length} 首',
                    style: Theme.of(context).textTheme.bodyMedium
                        ?.copyWith(color: c.onSecondaryContainer),
                  ),
                ),
                TextButton(
                  onPressed: canPick ? () => submit('copy') : null,
                  child: const Text('复制到'),
                ),
                if (widget.canEdit)
                  TextButton(
                    onPressed: canPick ? () => submit('del') : null,
                    child: const Text('移除'),
                  ),
              ],
            ),
          ),
        ),
        SizedBox(
          height: math.min(
            380.0,
            math.min(
              MediaQuery.sizeOf(context).height * .43,
              items.length * 60.0,
            ),
          ),
          child: ReorderableListView.builder(
            buildDefaultDragHandles: false,
            itemCount: items.length,
            onReorderItem: move,
            padding: EdgeInsets.zero,
            itemBuilder: (context, i) {
              final song = items[i], id = song.id!;
              final checked = selected.contains(id);
              void pick() => setState(() {
                if (checked) {
                  selected.remove(id);
                } else {
                  selected.add(id);
                }
              });
              return Row(
                key: ValueKey(id),
                children: [
                  Expanded(
                    child: IeyInk(
                      borderRadius: BorderRadius.circular(12),
                      onTap: busy ? null : pick,
                      child: Row(
                        children: [
                          Checkbox(
                            value: checked,
                            onChanged: busy ? null : (_) => pick(),
                          ),
                          Expanded(
                            child: Padding(
                              padding: const EdgeInsets.symmetric(vertical: 8),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  MovingLabel(
                                    song.title,
                                    style: Theme.of(context)
                                        .textTheme
                                        .titleSmall,
                                    hoverOnly: true,
                                  ),
                                  MovingLabel(
                                    song.artist,
                                    style: Theme.of(context).textTheme.bodySmall
                                        ?.copyWith(color: c.onSurfaceVariant),
                                    hoverOnly: true,
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                  if (widget.canEdit) ...[
                    TextButton(
                      onPressed: !busy && i > 0 ? () => move(i, i - 1) : null,
                      child: const Text('上移'),
                    ),
                    TextButton(
                      onPressed: !busy && i < items.length - 1
                          ? () => move(i, i + 1)
                          : null,
                      child: const Text('下移'),
                    ),
                    if (!busy)
                      ReorderableDragStartListener(
                        index: i,
                        child: const MouseRegion(
                          cursor: SystemMouseCursors.grab,
                          child: Padding(
                            padding: EdgeInsets.all(6),
                            child: Icon(Glyph.dragHandle),
                          ),
                        ),
                      ),
                  ],
                ],
              );
            },
          ),
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final save = tracks
        ? rows != null && !listEquals(rows, data.tracksLoaded)
        : title.text.trim().isNotEmpty;
    return PopScope(
      canPop: !busy,
      child: AlertDialog(
        title: Text(widget.canEdit ? '管理歌单' : '批量保存到歌单'),
        content: SizedBox(
          width: 468,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              spacing: 12,
              children: [
                if (widget.canEdit)
                  ConnectedChoices<bool>(
                    choices: const {false: '资料', true: '曲目'},
                    selected: tracks,
                    onSelect: (v) {
                      if (busy) return;
                      setState(() {
                        tracks = v;
                        error = null;
                      });
                      if (v) load();
                    },
                  ),
                if (tracks)
                  songs(colors)
                else ...[
                  TextField(
                    controller: title,
                    enabled: !busy,
                    onChanged: (_) => setState(() {}),
                    decoration: const InputDecoration(
                      labelText: '歌单名称',
                      border: OutlineInputBorder(),
                    ),
                  ),
                  TextField(
                    controller: description,
                    enabled: !busy,
                    maxLines: 5,
                    minLines: 1,
                    decoration: const InputDecoration(
                      labelText: '简介',
                      border: OutlineInputBorder(),
                    ),
                  ),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: TextButton(
                      style: TextButton.styleFrom(
                        foregroundColor: colors.error,
                        overlayColor: Colors.transparent,
                      ),
                      onPressed: busy ? null : () => submit('delete'),
                      child: const Text('删除歌单'),
                    ),
                  ),
                ],
                if (busy) const LinearProgressIndicator(),
                if (error != null && (!tracks || rows != null))
                  Text(error!, style: TextStyle(color: colors.error)),
              ],
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: busy ? null : () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          if (widget.canEdit)
            FilledButton(
              onPressed: !busy && save
                  ? () => submit(tracks ? 'order' : 'edit')
                  : null,
              child: Text(tracks ? '保存顺序' : '保存资料'),
            ),
        ],
      ),
    );
  }
}
