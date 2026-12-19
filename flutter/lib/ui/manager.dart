import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import '../core/track_view.dart';
import 'design.dart';
import 'moving_label.dart';
import 'playlist_editor.dart';
import 'shelf.dart';
import 'workspace.dart';

Future<int?> choosePlaylist(
  BuildContext context,
  Session session, {
  required String title,
  int? exclude,
}) async {
  var query = '';
  while (true) {
    if (!context.mounted) return null;
    final id = await showDialog<int>(
      context: context,
      builder: (dialog) => StatefulBuilder(
        builder: (context, set) {
          final items = session.lists
              .where(
                (p) =>
                    p['owner'] == session.id &&
                    p['favorites'] != true &&
                    p['id'] != exclude &&
                    (p['title'] as String).toLowerCase().contains(query),
              )
              .toList();
          return AlertDialog(
            title: Text(title),
            content: SizedBox(
              width: 404,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                spacing: 8,
                children: [
                  TextFormField(
                    initialValue: query,
                    decoration: const InputDecoration(
                      labelText: '查找自建歌单',
                      border: OutlineInputBorder(),
                      prefixIcon: Icon(Icons.search_rounded),
                    ),
                    onChanged: (text) =>
                        set(() => query = text.trim().toLowerCase()),
                  ),
                  if (items.isEmpty)
                    const Padding(
                      padding: EdgeInsets.all(16),
                      child: Text('没有匹配的歌单'),
                    )
                  else
                    Flexible(
                      child: SizedBox(
                        height: math.min(344, items.length * 56.0),
                        child: ListView.builder(
                          itemCount: items.length,
                          itemBuilder: (context, i) {
                            final item = items[i];
                            return ListTile(
                              contentPadding: const EdgeInsets.symmetric(
                                horizontal: 8,
                              ),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(14),
                              ),
                              leading: Artwork(
                                item['cover'],
                                size: 40,
                                playlistId: item['id'],
                              ),
                              title: MovingLabel(
                                item['title'],
                                hoverOnly: true,
                              ),
                              onTap: () =>
                                  Navigator.pop(dialog, item['id'] as int),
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
                onPressed: () => Navigator.pop(dialog),
                child: const Text('取消'),
              ),
              FilledButton.tonalIcon(
                onPressed: () => Navigator.pop(dialog, 0),
                icon: const Icon(Icons.add_rounded),
                label: const Text('新建歌单'),
              ),
            ],
          );
        },
      ),
    );
    if (id != 0) return id;
    if (!context.mounted || !await editList(context, session)) return null;
    query = '';
  }
}

Future<void> saveSongs(
  BuildContext context,
  Session session,
  List<Track> songs, {
  int? exclude,
}) async {
  final ids = songs.map((e) => e.id).whereType<int>().toSet().toList();
  if (ids.isEmpty) throw const MusicError('请选择在线歌曲');
  final id = await choosePlaylist(
    context,
    session,
    title: '将 ${ids.length} 首歌加入歌单',
    exclude: exclude,
  );
  if (id == null || !context.mounted) return;
  await session.change('edit_tracks', {
    'id': id,
    'operation': 'add',
    'ids': ids,
  });
  await session.refresh();
  if (context.mounted) message(context, '已保存到歌单');
}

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
                Expanded(child: Text('${selected.length} 首')),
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
                    child: InkWell(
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
                                        .titleMedium,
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
                            child: Icon(Icons.drag_handle_rounded),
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
