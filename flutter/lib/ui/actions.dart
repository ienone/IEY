import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/native.dart';
import 'workspace.dart';
import 'collection.dart';
import 'design.dart';

class SongActions extends StatelessWidget {
  const SongActions({
    super.key,
    required this.song,
    required this.index,
    this.refresh,
  });
  final Track song;
  final int index;
  final VoidCallback? refresh;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final s = w.session;
    final current = w.page.args['item'] as Json?;
    final mine =
        current != null &&
        current['owner'] == s.id &&
        s.id != null &&
        w.page.kind == 'playlist' &&
        current['favorites'] != true;
    final queue = w.page.kind == 'queue';
    Future<void> add() async {
      final selected = await showDialog<Json>(
        context: context,
        builder: (context) => SimpleDialog(
          title: const Text('添加到歌单'),
          children: [
            for (final list in s.lists.where(
              (p) => p['owner'] == s.id && p['favorites'] != true,
            ))
              SimpleDialogOption(
                onPressed: () => Navigator.pop(context, list),
                child: Row(
                  children: [
                    Artwork(list['cover'], size: 40),
                    const SizedBox(width: 12),
                    Flexible(child: Text(list['title'])),
                  ],
                ),
              ),
            SimpleDialogOption(
              onPressed: () => Navigator.pop(context, <String, dynamic>{}),
              child: const Text('新建歌单'),
            ),
          ],
        ),
      );
      if (selected == null || !context.mounted) return;
      if (selected.isEmpty) {
        if (await editList(context, s) && context.mounted) await add();
        return;
      }
      await perform(context, () async {
        final present = await s.change('add', {
          'id': selected['id'],
          'song': song.id,
        });
        if (context.mounted) {
          message(context, present == true ? '这首歌已在歌单中' : '已添加到歌单');
        }
        if (current?['id'] == selected['id']) refresh?.call();
        await s.refresh();
      });
    }

    final options = <String, VoidCallback>{
      if (queue)
        '移出队列': () => w.player.remove(index)
      else ...{
        '下一首播放': () => w.player.enqueue(song, next: true),
        '加入队列': () {
          w.player.enqueue(song);
          message(context, '已加入队列');
        },
      },
      if (song.id != null) ...{
        if (s.id != null) '添加到歌单': add,
        if (w.page.kind == 'cloud') ...{
          '匹配曲库': () async {
            final target = await showDialog<Track>(
              context: context,
              builder: (_) => _Match(song.title),
            );
            if (target == null || !context.mounted) return;
            if (await confirm(
                  context,
                  '匹配曲库？',
                  '将「${song.title}」关联到「${target.title}」 ${target.artist}',
                ) &&
                context.mounted) {
              await perform(context, () async {
                await s.change('match_cloud', {
                  'song': song.id,
                  'target': target.id,
                });
                refresh?.call();
              });
            }
          },
          '从云盘删除': () async {
            if (await confirm(
                  context,
                  '从云盘删除？',
                  '「${song.title}」将从账号云盘永久删除。',
                ) &&
                context.mounted) {
              await perform(context, () async {
                await s.change('remove_cloud', {'song': song.id});
                refresh?.call();
              });
            }
          },
        },
        if (mine)
          '从歌单移除': () async {
            if (await confirm(context, '从歌单移除？', song.title) &&
                context.mounted) {
              await perform(context, () async {
                await s.change('remove', {
                  'id': current['id'],
                  'song': song.id,
                });
                refresh?.call();
                await s.refresh();
              });
            }
          },
        if (song.artistId != null)
          '歌手': () => w.go('artist', song.artist, {'id': song.artistId}),
        if (song.albumId != null)
          '专辑': () => w.go('album', song.album, {'id': song.albumId}),
        '评论': () => w.go('comments', song.title, {'id': song.id}),
        '相似歌曲': () => w.go('similar', '相似歌曲', {'id': song.id}),
        '制作人员': () => w.go('info', '制作人员', {'id': song.id}),
      },
    };
    return PopupMenuButton<String>(
      tooltip: '歌曲操作',
      icon: const Icon(Icons.more_horiz_rounded),
      onSelected: (key) => options[key]!(),
      itemBuilder: (_) => [
        for (final name in options.keys)
          PopupMenuItem(value: name, child: Text(name)),
      ],
    );
  }
}

class _Match extends StatefulWidget {
  const _Match(this.title);
  final String title;
  @override
  State<_Match> createState() => _MatchState();
}

class _MatchState extends State<_Match> {
  late final query = TextEditingController(text: widget.title);
  late Future<List<Track>> results = Catalog().songs(query: widget.title);
  @override
  void dispose() {
    query.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: const Text('匹配曲库'),
    content: SizedBox(
      width: 420,
      height: 360,
      child: Column(
        children: [
          TextField(
            controller: query,
            decoration: const InputDecoration(labelText: '搜索歌曲或歌手'),
            onSubmitted: (text) {
              if (text.trim().isNotEmpty) {
                setState(() => results = Catalog().songs(query: text.trim()));
              }
            },
          ),
          Expanded(
            child: FutureBuilder(
              future: results,
              builder: (context, snap) {
                if (snap.connectionState != ConnectionState.done) {
                  return const Busy();
                }
                if (snap.hasError) return const Notice('搜索失败，请重试');
                final rows = snap.data!;
                if (rows.isEmpty) return const Notice('没有找到歌曲');
                return ListView.builder(
                  itemCount: rows.length,
                  itemBuilder: (context, i) => ListTile(
                    title: Text(rows[i].title),
                    subtitle: Text(rows[i].artist),
                    onTap: () => Navigator.pop(context, rows[i]),
                  ),
                );
              },
            ),
          ),
        ],
      ),
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('取消'),
      ),
    ],
  );
}
