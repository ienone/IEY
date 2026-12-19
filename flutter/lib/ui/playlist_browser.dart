import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/browse.dart';
import '../core/native.dart';
import 'catalog_tiles.dart';
import 'design.dart';
import 'shelf.dart';

class PlaylistBrowser extends StatefulWidget {
  const PlaylistBrowser(this.feed, this.browser, {super.key});
  final DiscoverFeed feed;
  final PlaylistDiscovery browser;
  @override
  State<PlaylistBrowser> createState() => _BrowserState();
}

class _BrowserState extends State<PlaylistBrowser> {
  PlaylistDiscovery get browse => widget.browser;
  List<Json> tags = const [];
  bool tagsFailed = false;
  @override
  void initState() {
    super.initState();
    fetchTags();
  }

  Future<void> fetchTags({bool retry = false}) async {
    try {
      final result = await widget.feed.categories(refresh: retry);
      if (mounted) {
        setState(() {
          tags = result;
          tagsFailed = false;
        });
      }
    } on MusicError {
      if (mounted) setState(() => tagsFailed = true);
    }
  }

  void change(PlaylistTab tab, [String? category]) {
    setState(() => browse.select(tab, category ?? browse.category, tags));
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final group = <String, List<Json>>{};
    for (final tag in tags) {
      if (!browse.featured || tag['featured'] == true) {
        (group[tag['group']] ??= []).add(tag);
      }
    }
    final groups = {
      for (final entry in group.entries)
        entry.key: [
          ...entry.value.where((t) => t['hot'] == true),
          ...entry.value.where((t) => t['hot'] != true),
        ],
    };
    final heading = browse.category == '全部' ? '全部歌单' : browse.category;
    final recommended = browse.tab == PlaylistTab.recommended;
    Widget categories({bool sheet = false}) => _Categories(
      key: ValueKey(browse.featured),
      browser: browse,
      groups: groups,
      error: tagsFailed,
      retry: () => fetchTags(retry: true),
      choose: (v) {
        change(browse.tab, v);
        if (sheet) Navigator.pop(context);
      },
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(24, 10, 24, 0),
      child: LayoutBuilder(
        builder: (context, box) {
          final split =
              box.maxWidth >=
              740 *
                  math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
          return Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            spacing: 8,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text('歌单广场', style: theme.textTheme.headlineLarge),
                  ),
                  if (!split && !recommended)
                    TextButton.icon(
                      onPressed: () => showModalBottomSheet<void>(
                        context: context,
                        showDragHandle: true,
                        isScrollControlled: true,
                        builder: (ctx) => FractionallySizedBox(
                          heightFactor: .78,
                          child: Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 20),
                            child: categories(sheet: true),
                          ),
                        ),
                      ),
                      icon: const Icon(Icons.expand_more_rounded),
                      iconAlignment: IconAlignment.end,
                      label: Text(
                        browse.category == '全部' ? '全部分类' : browse.category,
                      ),
                    ),
                ],
              ),
              SizedBox(
                width: math.min(420, box.maxWidth),
                child: ConnectedChoices<PlaylistTab>(
                  choices: const {
                    PlaylistTab.recommended: '推荐',
                    PlaylistTab.popular: '热门',
                    PlaylistTab.featured: '精品',
                  },
                  selected: browse.tab,
                  onSelect: change,
                ),
              ),
              Expanded(
                child: recommended
                    ? FutureBuilder(
                        future: widget.feed.recommended(),
                        builder: (context, snap) {
                          if (snap.hasError) {
                            return Notice(
                              '推荐歌单加载失败',
                              action: '重试',
                              onTap: () => setState(
                                () => widget.feed.recommended(refresh: true),
                              ),
                            );
                          }
                          final items = snap.data;
                          if (items == null) return const Busy();
                          if (items.isEmpty) return const Notice('暂无推荐歌单');
                          return CatalogRows(
                            key: const PageStorageKey('recommended'),
                            items: items,
                            kind: 'playlist',
                          );
                        },
                      )
                    : Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        spacing: 24,
                        children: [
                          if (split) SizedBox(width: 226, child: categories()),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              spacing: 8,
                              children: [
                                if (split)
                                  Text(
                                    heading,
                                    style: theme.textTheme.headlineSmall,
                                  ),
                                Expanded(
                                  child: PagedCatalog(
                                    key: PageStorageKey((
                                      'browse',
                                      browse.revision,
                                    )),
                                    page: browse.page,
                                    kind: 'playlist',
                                    empty: '这个分类暂时没有歌单',
                                    failure: '歌单加载失败',
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
              ),
            ],
          );
        },
      ),
    );
  }
}

class _Categories extends StatefulWidget {
  const _Categories({
    super.key,
    required this.browser,
    required this.groups,
    required this.choose,
    required this.error,
    required this.retry,
  });
  final PlaylistDiscovery browser;
  final Map<String, List<Json>> groups;
  final ValueChanged<String> choose;
  final bool error;
  final VoidCallback retry;
  @override
  State<_Categories> createState() => _CategoryState();
}

class _CategoryState extends State<_Categories> {
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final c = theme.colorScheme;
    final groups = widget.groups;
    final browse = widget.browser;
    final active = browse.category;
    final owner = groups.keys
        .where((g) => groups[g]!.any((t) => t['name'] == active))
        .firstOrNull;
    final expanded = browse.group ?? owner ?? groups.keys.firstOrNull;
    final duration = MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 220);
    return ListView(
      key: PageStorageKey(('categories', browse.featured)),
      padding: const EdgeInsets.only(bottom: 24),
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 0, 0, 8),
          child: Text('歌单分类', style: theme.textTheme.titleMedium),
        ),
        ListTile(
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(18),
          ),
          selected: active == '全部',
          selectedTileColor: c.primaryContainer,
          tileColor: c.surfaceContainer,
          title: const Text('全部歌单'),
          trailing: active == '全部' ? const Icon(Icons.check_rounded) : null,
          onTap: () => widget.choose('全部'),
        ),
        if (widget.error)
          Notice('分类加载失败', action: '重试', onTap: widget.retry)
        else if (groups.isEmpty)
          const SizedBox(height: 80, child: Busy()),
        for (final entry in groups.entries) ...[
          const SizedBox(height: 4),
          Material(
            borderRadius: BorderRadius.circular(18),
            clipBehavior: Clip.antiAlias,
            color: c.surfaceContainer,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                ListTile(
                  title: Text(entry.key),
                  subtitle: entry.key == owner && entry.key != expanded
                      ? Text(active)
                      : null,
                  trailing: AnimatedRotation(
                    duration: duration,
                    turns: entry.key == expanded ? .5 : 0,
                    child: const Icon(Icons.expand_more_rounded),
                  ),
                  onTap: () => setState(
                    () => browse.group = entry.key == expanded ? '' : entry.key,
                  ),
                ),
                AnimatedSize(
                  duration: duration,
                  curve: Curves.easeOutCubic,
                  alignment: Alignment.topCenter,
                  child: entry.key != expanded
                      ? const SizedBox.shrink()
                      : Padding(
                          padding: const EdgeInsets.fromLTRB(10, 0, 10, 10),
                          child: Wrap(
                            spacing: 6,
                            runSpacing: 4,
                            children: [
                              for (final tag in entry.value)
                                FilterChip(
                                  label: Text(tag['name']),
                                  selected: active == tag['name'],
                                  onSelected: (_) => widget.choose(tag['name']),
                                ),
                            ],
                          ),
                        ),
                ),
              ],
            ),
          ),
        ],
      ],
    );
  }
}
