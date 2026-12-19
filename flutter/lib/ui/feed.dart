import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import 'catalog_tiles.dart';
import 'design.dart';
import 'search.dart';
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
  String? error;
  int generation = 0, offset = 0;
  bool more = false, loading = true;
  String get category => switch (kind) {
    'context' => 'playlist',
    _ => 'song',
  };
  @override
  void initState() {
    super.initState();
    if (kind == 'fm') args['mode'] ??= 'default';
    load();
  }

  Future<void> load({bool append = false}) async {
    final attempt = ++generation;
    setState(() {
      error = null;
      loading = true;
      if (!append) {
        rows = const [];
        items = const [];
        offset = 0;
        more = false;
      }
    });
    try {
      final fields = Json.of(args)..remove('item');
      fields['offset'] = offset;
      final List<Track> songs;
      List<Json> cards = const [];
      bool next = false;
      {
        final data = await library(kind == 'releases' ? 'new' : kind, fields);
        if (!mounted || attempt != generation) return;
        if (category != 'song') {
          cards = (data as List).cast<Json>();
          next = cards.length >= 50;
          songs = const [];
        } else if (kind == 'info') {
          cards = (data as List).cast<Json>();
          songs = const [];
        } else {
          songs = tracks(data);
        }
      }
      if (!mounted || attempt != generation) return;
      setState(() {
        rows = append ? [...rows, ...songs] : songs;
        items = append ? [...items, ...cards] : cards;
        more = next;
        offset += 50;
      });
    } catch (e) {
      if (mounted && attempt == generation) {
        setState(() => error = e.toString());
      }
    } finally {
      if (mounted && attempt == generation) setState(() => loading = false);
    }
  }

  Widget toolbar() {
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
      if (kind == 'single')
        IconButton(
          tooltip: '复制链接',
          onPressed: () =>
              copyLink(context, kind == 'single' ? 'song' : kind, args['id']),
          icon: const Icon(Icons.link_rounded),
        ),
      if (kind == 'releases')
        choices('region', {0: '全部', 7: '华语', 96: '欧美', 8: '日本', 16: '韩国'}),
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
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final title = widget.page.title;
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
    if (category != 'song' || kind == 'info') {
      return ListView(
        key: PageStorageKey(title),
        padding: const EdgeInsets.all(20),
        children: [
          toolbar(),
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
            for (final entry in items)
              ListTile(
                title: Text(entry['title']),
                subtitle: Text((entry['values'] as List).join(' / ')),
              ),
          ?footer,
        ],
      );
    }
    return TrackList(
      title: title,
      rows: rows,
      player: w.player,
      header: toolbar(),
      footer: footer,
      empty: empty,
      refresh: () => load(),
      sourceArgs: args,
    );
  }
}
