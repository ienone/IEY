import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import 'workspace.dart';
import 'collection.dart';

Future<void> saveSongs(
  BuildContext context,
  Session session,
  List<Track> songs,
) async {
  final ids = songs.map((e) => e.id).whereType<int>().toSet().toList();
  if (ids.isEmpty) throw const MusicError('请选择在线歌曲');
  final targets = session.lists.where(
    (p) => p['owner'] == session.id && p['favorites'] != true,
  );
  final id = await showDialog<int>(
    context: context,
    builder: (dialog) => SimpleDialog(
      title: Text('保存 ${ids.length} 首到歌单'),
      children: [
        for (final p in targets)
          SimpleDialogOption(
            onPressed: () => Navigator.pop(dialog, p['id']),
            child: Text(p['title']),
          ),
        SimpleDialogOption(
          onPressed: () => Navigator.pop(dialog, 0),
          child: const Text('新建歌单'),
        ),
      ],
    ),
  );
  if (id == null || !context.mounted) return;
  if (id == 0) {
    if (await editList(context, session) && context.mounted) {
      await saveSongs(context, session, songs);
    }
    return;
  }
  await session.change('edit_tracks', {
    'id': id,
    'operation': 'add',
    'ids': ids,
  });
  await session.refresh();
  if (context.mounted) message(context, '已保存到歌单');
}

Future<List<Track>> loadTail(List<Track> rows, List<int> remaining) async {
  final all = [...rows];
  for (int i = 0; i < remaining.length; i += 500) {
    final ids = remaining.skip(i).take(500).toList();
    all.addAll(tracks(await library('playlist_songs', {'ids': ids})));
  }
  return all;
}

class PlaylistManager extends StatefulWidget {
  const PlaylistManager(
    this.session,
    this.id,
    this.tracks,
    this.canEdit, {
    super.key,
  });
  final Session session;
  final int id;
  final List<Track> tracks;
  final bool canEdit;
  @override
  State<PlaylistManager> createState() => _ManagerState();
}

class _ManagerState extends State<PlaylistManager> {
  late final rows = [...widget.tracks];
  final selected = <int>{};
  bool changed = false, busy = false;
  Future<void> submit(String op) async {
    final songs = rows.where((s) => selected.contains(s.id)).toList();
    if (op == 'del' &&
        !await confirm(
          context,
          '从歌单移除 ${songs.length} 首？',
          '不会删除音乐文件或其他歌单中的歌曲。',
        )) {
      return;
    }
    if (!mounted) return;
    setState(() => busy = true);
    try {
      if (op == 'copy') {
        await saveSongs(context, widget.session, songs);
        return;
      }
      await widget.session.change('edit_tracks', {
        'id': widget.id,
        'operation': op,
        'ids': (op == 'order' ? rows : songs).map((s) => s.id).toList(),
      });
      await widget.session.refresh();
      if (mounted) Navigator.pop(context, true);
    } catch (e) {
      if (mounted) message(context, e.toString());
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !busy,
    child: Dialog(
      child: SizedBox(
        width: 600,
        height: 620,
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(
                      '已选 ${selected.length} / ${rows.length}',
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                  ),
                  TextButton(
                    onPressed: busy
                        ? null
                        : () => setState(() {
                            if (selected.length == rows.length) {
                              selected.clear();
                            } else {
                              selected.addAll(rows.map((s) => s.id!));
                            }
                          }),
                    child: Text(selected.length == rows.length ? '取消全选' : '全选'),
                  ),
                  IconButton(
                    tooltip: '关闭',
                    onPressed: busy ? null : () => Navigator.pop(context),
                    icon: const Icon(Icons.close_rounded),
                  ),
                ],
              ),
              if (busy) const LinearProgressIndicator(),
              Expanded(
                child: ReorderableListView.builder(
                  buildDefaultDragHandles: false,
                  itemCount: rows.length,
                  onReorderItem: (from, to) => setState(() {
                    rows.insert(to, rows.removeAt(from));
                    changed = true;
                  }),
                  itemBuilder: (context, i) {
                    final t = rows[i];
                    return CheckboxListTile(
                      key: ValueKey(t.id),
                      title: Text(
                        t.title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      subtitle: Text(
                        t.artist,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      controlAffinity: ListTileControlAffinity.leading,
                      secondary: widget.canEdit && !busy
                          ? ReorderableDragStartListener(
                              index: i,
                              child: const Padding(
                                padding: EdgeInsets.all(8),
                                child: Icon(Icons.drag_handle),
                              ),
                            )
                          : null,
                      value: selected.contains(t.id),
                      onChanged: busy
                          ? null
                          : (v) => setState(() {
                              if (v == true) {
                                selected.add(t.id!);
                              } else {
                                selected.remove(t.id);
                              }
                            }),
                    );
                  },
                ),
              ),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: [
                  TextButton(
                    onPressed: busy || selected.isEmpty
                        ? null
                        : () => submit('copy'),
                    child: const Text('复制到歌单'),
                  ),
                  if (widget.canEdit) ...[
                    TextButton(
                      onPressed: busy || changed || selected.isEmpty
                          ? null
                          : () => submit('del'),
                      child: const Text('移除所选'),
                    ),
                    FilledButton(
                      onPressed: busy || !changed
                          ? null
                          : () => submit('order'),
                      child: const Text('保存曲序'),
                    ),
                  ],
                ],
              ),
            ],
          ),
        ),
      ),
    ),
  );
}
