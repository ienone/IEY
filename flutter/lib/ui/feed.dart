import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import 'collection.dart';
import 'design.dart';
import 'library.dart';
import 'workspace.dart';

class Feed extends StatefulWidget {
  const Feed({super.key, required this.page, required this.catalog});
  final Destination page;
  final Catalog catalog;
  @override
  State<Feed> createState() => _FeedState();
}

class _FeedState extends State<Feed> {
  String get kind => widget.page.kind;
  late final args = Json.of(widget.page.args);
  List<Track> rows = const [];
  List<Json> items = const [];
  Json? summary;
  List<String>? labels;
  List<int> playlistIds = const [];
  String? description, error;
  int generation = 0, offset = 0;
  bool more = false, loading = true;
  String get category => switch (kind) {
    'search' => args['kind'],
    'discover' || 'recommended' => 'playlist',
    'artists' => 'artist',
    'albums' || 'artist_albums' => 'album',
    _ => 'song',
  };
  @override
  void initState() {
    super.initState();
    if (kind == 'fm') args['mode'] = 'default';
    if (kind == 'comments') {
      args.addAll({'latest': false, 'page': 1, 'cursor': '0'});
    }
    load();
  }

  Future<void> load({bool append = false}) async {
    final attempt = ++generation;
    setState(() {
      error = null;
      loading = true;
      if (!append) {
        rows = const [];
        playlistIds = const [];
        items = const [];
        offset = 0;
        more = false;
        if (kind == 'inbox') args['cursor'] = 0;
        if (kind == 'comments') args.addAll({'page': 1, 'cursor': '0'});
      }
    });
    try {
      final fields = Json.of(args)..remove('item');
      fields['offset'] = offset;
      final List<Track> songs;
      List<Json> cards = const [];
      bool next = false;
      if (kind == 'playlist' && append && playlistIds.isNotEmpty) {
        songs = tracks(
          await library('playlist_songs', {
            'ids': playlistIds.skip(offset).take(100).toList(),
          }),
        );
        next = offset + 100 < playlistIds.length;
      } else if (kind == 'search' && category == 'song' && offset == 0) {
        songs = await widget.catalog.songs(query: args['query']);
        next = songs.length == 50;
      } else {
        final data = await library(kind, fields);
        if (!mounted || attempt != generation) return;
        if (category != 'song') {
          cards = (data as List).cast<Json>();
          next = kind == 'discover' ? cards.length >= 40 : cards.length >= 50;
          songs = const [];
        } else if (kind == 'dates') {
          cards = [
            for (final date in data as List) {'title': date},
          ];
          songs = const [];
        } else if (kind == 'inbox') {
          final result = data as Json;
          cards = (result['items'] as List).cast<Json>();
          final nextCursor = cards.isEmpty
              ? 0
              : switch (args['kind']) {
                  'history' ||
                  'comments' ||
                  'private' => cards.last['time'] as int,
                  _ => offset + cards.length,
                };
          next =
              result['more'] == true &&
              nextCursor > 0 &&
              nextCursor != args['cursor'];
          args['cursor'] = nextCursor;
          songs = const [];
        } else if (kind == 'info') {
          cards = (data as List).cast<Json>();
          songs = const [];
        } else if (kind == 'comments') {
          final result = data as Json;
          cards = (result['items'] as List).cast<Json>();
          next = result['more'] == true && cards.isNotEmpty;
          args['cursor'] = result['cursor'] ?? '0';
          args['page']++;
          songs = const [];
        } else if (data is Json) {
          songs = tracks(data['tracks']);
          if (kind == 'playlist') {
            playlistIds = (data['ids'] as List?)?.cast<int>() ?? const [];
            next = offset + 100 < data['total'];
            summary = data['summary'];
            description = data['description'];
          } else if (kind == 'record') {
            labels = [for (final count in data['counts']) '$count 次'];
          } else if (kind == 'cloud' && data['used'] != null) {
            description =
                '已使用 ${(data['used'] / 1073741824).toStringAsFixed(2)} GB';
          }
        } else {
          songs = tracks(data);
          next = kind == 'search' && songs.length == 50;
        }
      }
      if (!mounted || attempt != generation) return;
      setState(() {
        rows = append ? [...rows, ...songs] : songs;
        items = append ? [...items, ...cards] : cards;
        more = next;
        offset += kind == 'inbox'
            ? cards.length
            : kind == 'playlist'
            ? 100
            : kind == 'discover'
            ? 40
            : 50;
      });
    } catch (e) {
      if (mounted && attempt == generation) {
        setState(() => error = e.toString());
      }
    } finally {
      if (mounted && attempt == generation) setState(() => loading = false);
    }
  }

  Future<void> post(BuildContext context, Json? parent) async {
    final w = Workspace.of(context);
    final private = kind == 'inbox';
    String text = '';
    final ok = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(
          private
              ? '发私信给${widget.page.title}'
              : parent == null
              ? '写评论'
              : '回复 ${parent['name']}',
        ),
        content: TextField(
          autofocus: true,
          maxLines: 4,
          onChanged: (v) => text = v,
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('发送'),
          ),
        ],
      ),
    );
    if (ok == true && text.trim().isNotEmpty && context.mounted) {
      await perform(context, () async {
        if (private) {
          await w.session.change('message', {
            'peer': args['peer'],
            'content': text.trim(),
          });
        } else {
          await w.session.change('comment', {
            'id': args['id'],
            'action': 'post',
            'comment': parent?['id'],
            'content': text,
          });
        }
        if (mounted) await load();
      });
    }
  }

  Widget toolbar(Workspace w) {
    final s = w.session;
    final item = summary ?? args['item'] as Json?;
    final mine =
        item != null &&
        item['owner'] == s.id &&
        s.id != null &&
        kind == 'playlist';
    Widget choices(String key, Map<dynamic, String> values) => Wrap(
      spacing: 6,
      runSpacing: 4,
      children: [
        for (final entry in values.entries)
          ChoiceChip(
            label: Text(entry.value),
            selected: args[key] == entry.key,
            showCheckmark: false,
            onSelected: (_) {
              args[key] = entry.key;
              load();
            },
          ),
      ],
    );
    final controls = <Widget>[
      if (kind == 'search')
        choices('kind', {
          'song': '单曲',
          'artist': '歌手',
          'album': '专辑',
          'playlist': '歌单',
        }),
      if (kind == 'record') choices('week', {true: '最近一周', false: '所有时间'}),
      if (kind == 'inbox' && args['kind'] == 'history')
        FilledButton.tonalIcon(
          onPressed: () => post(context, null),
          icon: const Icon(Icons.send_rounded),
          label: const Text('发私信'),
        ),
      if (kind == 'inbox' && args['kind'] != 'history')
        choices('kind', {
          'private': '私信',
          'comments': '评论',
          'mentions': '提及',
          'notices': '通知',
        }),
      if (kind == 'comments') ...[
        choices('latest', {false: '热门', true: '最新'}),
        if (s.id != null)
          TextButton(
            onPressed: () => post(context, null),
            child: const Text('写评论'),
          ),
      ],
      if (kind == 'discover') ...[
        choices('category', {
          for (final key in ['全部', '华语', '流行', '摇滚', '电子', '轻音乐', '民谣', '古典'])
            key: key,
        }),
        TextButton(
          onPressed: () => w.go('new', '新歌速递', {'region': 0}),
          child: const Text('新歌速递'),
        ),
      ],
      if (kind == 'new')
        choices('region', {0: '全部', 7: '华语', 96: '欧美', 8: '日本', 16: '韩国'}),
      if (kind == 'artist')
        TextButton(
          onPressed: () => w.go('artist_albums', '${widget.page.title}的专辑', {
            'id': args['id'],
          }),
          child: const Text('查看专辑'),
        ),
      if (mine && item['favorites'] != true) ...[
        TextButton(
          onPressed: () async {
            if (await editList(
                  context,
                  s,
                  item: item,
                  description: description,
                ) &&
                mounted) {
              await load();
            }
          },
          child: const Text('编辑歌单'),
        ),
        TextButton(
          onPressed: () async {
            if (await confirm(
                  context,
                  '删除歌单？',
                  '将从账号中删除「${item['title']}」，此操作不可撤销。',
                ) &&
                mounted) {
              final ok = await perform(context, () async {
                await s.change('delete', {'id': args['id']});
                await s.refresh();
              });
              if (ok && mounted) w.back();
            }
          },
          child: const Text('删除歌单'),
        ),
      ],
      if (s.id != null &&
          !mine &&
          ['playlist', 'artist', 'album'].contains(kind))
        _Save(
          kind: kind,
          id: args['id'],
          saved: kind == 'playlist'
              ? s.lists.any((p) => p['id'] == args['id'])
              : null,
        ),
      if (kind == 'fm')
        choices('mode', {
          'default': '默认',
          'FAMILIAR': '熟悉',
          'EXPLORE': '探索',
          'FOCUS': '专注',
          'EXERCISE': '运动',
          'NIGHT_EMO': '深夜',
        }),
      if (kind == 'fm' || kind == 'smart')
        TextButton.icon(
          onPressed: () => load(),
          icon: const Icon(Icons.refresh),
          label: const Text('换一批'),
        ),
    ];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (controls.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: Wrap(spacing: 8, children: controls),
          ),
        if (description?.isNotEmpty == true)
          Padding(
            padding: const EdgeInsets.only(bottom: 10),
            child: Text(
              description!,
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
            ),
          ),
      ],
    );
  }

  Widget itemView(Json entry, Workspace w) {
    final s = w.session;
    if (kind == 'dates') {
      return ListTile(
        title: Text(entry['title']),
        onTap: () => w.go('past', entry['title'], {'date': entry['title']}),
      );
    }
    if (kind == 'info') {
      return ListTile(
        title: Text(entry['title']),
        subtitle: Text((entry['values'] as List).join(' / ')),
      );
    }
    final comment = kind == 'comments';
    return ListTile(
      leading: Artwork(entry['avatar'], size: 42, radius: 21),
      title: Text(entry['name'] ?? '网易云音乐'),
      subtitle: Text(
        [
          if (entry['quote'] != null) '「${entry['quote']}」',
          entry['text'],
          if (entry['attachment'] != null) entry['attachment'],
        ].join('\n'),
      ),
      onTap: comment
          ? s.id == null
                ? null
                : () => post(context, entry)
          : args['kind'] == 'private' && entry['id'] != null
          ? () => w.go('inbox', entry['name'] ?? '私信', {
              'kind': 'history',
              'cursor': 0,
              'peer': entry['id'],
            })
          : null,
      trailing: comment
          ? TextButton.icon(
              icon: Icon(
                entry['liked'] ? Icons.thumb_up : Icons.thumb_up_outlined,
              ),
              label: Text('${entry['likes']}'),
              onPressed: s.id == null
                  ? null
                  : () => perform(context, () async {
                      final liked = entry['liked'] == true;
                      await s.change('comment', {
                        'id': args['id'],
                        'comment': entry['id'],
                        'action': liked ? 'unlike' : 'like',
                        'content': '',
                      });
                      if (mounted) {
                        setState(() {
                          entry['liked'] = !liked;
                          entry['likes'] += liked ? -1 : 1;
                        });
                      }
                    }),
            )
          : null,
    );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final title = summary?['title'] ?? widget.page.title;
    final empty = loading
        ? const Busy()
        : error != null
        ? Notice(error!, action: '重试', onTap: load)
        : const Notice('没有找到歌曲');
    final footer = more
        ? Center(
            child: TextButton(
              onPressed: loading ? null : () => load(append: true),
              child: Text(
                loading
                    ? '加载中…'
                    : error != null
                    ? '重试'
                    : '加载更多',
              ),
            ),
          )
        : null;
    if (category != 'song' ||
        ['inbox', 'comments', 'dates', 'info'].contains(kind)) {
      return ListView(
        key: PageStorageKey(title),
        padding: const EdgeInsets.all(20),
        children: [
          toolbar(w),
          Text(title, style: Theme.of(context).textTheme.titleLarge),
          const SizedBox(height: 16),
          if (items.isEmpty)
            loading
                ? const Busy()
                : error != null
                ? empty
                : const Notice('暂无内容')
          else if (category != 'song')
            CatalogGrid(items: items, kind: category)
          else
            for (final entry in items) itemView(entry, w),
          ?footer,
        ],
      );
    }
    return TrackList(
      title: title,
      rows: rows,
      labels: labels,
      player: w.player,
      header: toolbar(w),
      footer: footer,
      empty: empty,
      refresh: () => load(),
      remaining: playlistIds.isEmpty
          ? const []
          : playlistIds.skip(offset).toList(),
    );
  }
}

class _Save extends StatefulWidget {
  const _Save({required this.kind, required this.id, required this.saved});
  final String kind;
  final int id;
  final bool? saved;
  @override
  State<_Save> createState() => _SaveState();
}

class _SaveState extends State<_Save> {
  late bool? saved = widget.saved;
  bool busy = false;
  @override
  void initState() {
    super.initState();
    if (saved == null) check();
  }

  Future<void> check() async {
    try {
      final result = await library('saved', {
        'id': widget.id,
        'kind': widget.kind,
      });
      if (mounted) setState(() => saved = result as bool);
    } catch (_) {
      if (mounted) setState(() => failed = true);
    }
  }

  bool failed = false;
  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    if (saved == null) {
      return failed
          ? TextButton(onPressed: check, child: const Text('重查收藏状态'))
          : const SizedBox();
    }
    return FilledButton.tonal(
      onPressed: busy
          ? null
          : () async {
              if (saved! &&
                  !await confirm(context, '取消收藏？', '将从个人音乐库中移除这项收藏。')) {
                return;
              }
              if (!context.mounted) return;
              setState(() => busy = true);
              await perform(context, () async {
                await session.change('save', {
                  'kind': widget.kind,
                  'id': widget.id,
                  'saved': !saved!,
                });
                if (mounted) setState(() => saved = !saved!);
                if (widget.kind == 'playlist') await session.refresh();
              });
              if (mounted) setState(() => busy = false);
            },
      child: Text(saved! ? '取消收藏' : '收藏'),
    );
  }
}
