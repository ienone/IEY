import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/browse.dart';
import '../core/native.dart';
import 'catalog_tiles.dart';
import 'design.dart';
import 'shelf.dart';
import 'facet_tabs.dart';
import 'motion.dart';
import 'iey_ink.dart';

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
    final groups = _grouped(tags, browse.featured);
    final heading = browse.category == '全部' ? '全部歌单' : browse.category;
    final recommended = browse.tab == PlaylistTab.recommended;
    Widget categories() => _Categories(
      key: ValueKey(browse.featured),
      browser: browse,
      groups: groups,
      error: tagsFailed,
      retry: () => fetchTags(retry: true),
      choose: (v) {
        change(browse.tab, v);
      },
    );
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1120),
        child: Padding(
          padding: EdgeInsets.symmetric(horizontal: PageInsets.gutter(context)),
          child: LayoutBuilder(
            builder: (context, box) {
              final split =
                  box.maxWidth >=
                  740 *
                      math.max(
                        1,
                        MediaQuery.textScalerOf(context).scale(14) / 14,
                      );
              return Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                spacing: 8,
                children: [
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: ConstrainedBox(
                      constraints: const BoxConstraints(minHeight: 48),
                      child: Row(
                        children: [
                          Expanded(
                            child: Text(
                              '歌单广场',
                              style: theme.textTheme.headlineLarge,
                            ),
                          ),
                          if (!split && !recommended)
                            TextButton.icon(
                              onPressed: () async {
                                final result =
                                    await showModalBottomSheet<String>(
                                      context: context,
                                      showDragHandle: true,
                                      isScrollControlled: true,
                                      constraints: const BoxConstraints(
                                        maxWidth: 560,
                                      ),
                                      backgroundColor:
                                          theme.colorScheme.surfaceContainerLow,
                                      builder: (ctx) => _CategorySheet(
                                        widget.feed,
                                        browse.category,
                                        browse.featured,
                                        groups,
                                      ),
                                    );
                                if (mounted && result != null) {
                                  change(browse.tab, result);
                                }
                              },
                              icon: const Icon(Icons.expand_more_rounded),
                              iconAlignment: IconAlignment.end,
                              label: Text(
                                browse.category == '全部'
                                    ? '全部分类'
                                    : browse.category,
                              ),
                            ),
                        ],
                      ),
                    ),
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
                                    () =>
                                        widget.feed.recommended(refresh: true),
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
                              if (split)
                                SizedBox(width: 226, child: categories()),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,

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
        ),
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
      padding: EdgeInsets.only(
        bottom: PageInsets.bottom(context) + PageInsets.gutter(context),
      ),
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 0, 0, 8),
          child: Text('歌单分类', style: theme.textTheme.titleMedium),
        ),
        Semantics(
          selected: active == '全部',
          inMutuallyExclusiveGroup: true,
          child: Material(
            color: active == '全部' ? c.primaryContainer : c.surfaceContainer,
            borderRadius: BorderRadius.circular(18),
            clipBehavior: Clip.antiAlias,
            child: IeyInk(
              onTap: () => widget.choose('全部'),
              child: Container(
                constraints: const BoxConstraints(minHeight: 48),
                padding: const EdgeInsets.symmetric(horizontal: 14),
                child: Row(
                  spacing: 10,
                  children: [
                    Icon(
                      Icons.explore_rounded,
                      size: 20,
                      color: active == '全部'
                          ? c.onPrimaryContainer
                          : c.onSurface,
                    ),
                    Text(
                      '全部歌单',
                      style: theme.textTheme.titleSmall?.copyWith(
                        color: active == '全部'
                            ? c.onPrimaryContainer
                            : c.onSurface,
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
        if (widget.error)
          Notice('分类加载失败', action: '重试', onTap: widget.retry)
        else if (groups.isEmpty)
          const Padding(
            padding: EdgeInsets.symmetric(vertical: 12),
            child: LinearProgressIndicator(),
          ),
        for (final entry in groups.entries) ...[
          const SizedBox(height: 4),
          Material(
            borderRadius: BorderRadius.circular(14),
            clipBehavior: Clip.antiAlias,
            color: expanded == entry.key
                ? c.surfaceContainerHighest
                : c.surfaceContainer,
            animationDuration: duration,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Semantics(
                  expanded: expanded == entry.key,
                  child: IeyInk(
                    onTap: () => setState(
                      () =>
                          browse.group = entry.key == expanded ? '' : entry.key,
                    ),
                    child: Container(
                      constraints: const BoxConstraints(minHeight: 48),
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      child: Row(
                        children: [
                          Expanded(
                            child: Text(
                              entry.key,
                              style: theme.textTheme.titleSmall?.copyWith(
                                color: entry.key == owner
                                    ? c.primary
                                    : c.onSurface,
                              ),
                            ),
                          ),
                          AnimatedRotation(
                            duration: duration,
                            turns: entry.key == expanded ? .5 : 0,
                            child: Icon(
                              Icons.expand_more_rounded,
                              size: 16,
                              color: c.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
                SpringProgress(
                  active: entry.key == expanded,
                  spring: Springs.expressiveFastSpatial,
                  builder: (context, t, child) => t == 0
                      ? const SizedBox.shrink()
                      : ClipRect(
                          child: Align(
                            alignment: Alignment.topCenter,
                            heightFactor: t,
                            child: child,
                          ),
                        ),
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(10, 0, 10, 8),
                    child: Wrap(
                      spacing: 6,
                      children: [
                        for (final tag in entry.value)
                          SizedBox(
                            height: 48,
                            child: Center(
                              widthFactor: 1,
                              child: FilterChip(
                                label: Text(tag['name']),
                                showCheckmark: false,
                                selected: active == tag['name'],
                                onSelected: (_) => widget.choose(tag['name']),
                              ),
                            ),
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

Map<String, List<Json>> _grouped(List<Json> tags, bool featured) {
  final group = <String, List<Json>>{};
  for (final tag in tags) {
    if (!featured || tag['featured'] == true) {
      (group[tag['group']] ??= []).add(tag);
    }
  }
  return {
    for (final entry in group.entries)
      entry.key: [
        ...entry.value.where((t) => t['hot'] == true),
        ...entry.value.where((t) => t['hot'] != true),
      ],
  };
}

class _CategorySheet extends StatefulWidget {
  const _CategorySheet(this.feed, this.active, this.featured, this.groups);
  final DiscoverFeed feed;
  final String active;
  final bool featured;
  final Map<String, List<Json>> groups;
  @override
  State<_CategorySheet> createState() => _CategorySheetState();
}

class _CategorySheetState extends State<_CategorySheet> {
  late Map<String, List<Json>> groups = widget.groups;
  final sections = <String, GlobalKey>{};
  final scroll = ScrollController(), viewport = GlobalKey();
  bool loading = false, failed = false;
  int active = 0;
  @override
  void initState() {
    super.initState();
    scroll.addListener(track);
    if (groups.isEmpty) load();
  }

  Future<void> load({bool refresh = false}) async {
    setState(() {
      loading = true;
      failed = false;
    });
    try {
      final tags = await widget.feed.categories(refresh: refresh);
      if (mounted) setState(() => groups = _grouped(tags, widget.featured));
    } on MusicError {
      if (mounted) setState(() => failed = true);
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  void track() {
    final box = viewport.currentContext?.findRenderObject() as RenderBox?;
    if (box == null || !box.hasSize) return;
    var visible = 0;
    for (final (i, section) in sections.values.indexed) {
      final row = section.currentContext?.findRenderObject() as RenderBox?;
      if (row == null || row.localToGlobal(Offset.zero, ancestor: box).dy > 1) {
        break;
      }
      visible = i;
    }
    if (visible != active) setState(() => active = visible);
  }

  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context), c = theme.colorScheme, t = theme.textTheme;
    final all = widget.active == '全部';
    final reduce = MediaQuery.disableAnimationsOf(context);
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    final names = {for (final (i, name) in groups.keys.indexed) i: name};
    void choose(String name) => Navigator.pop(context, name);
    return ConstrainedBox(
      constraints: BoxConstraints(
        maxHeight: MediaQuery.sizeOf(context).height * .76,
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(22, 0, 16, 12),
            child: Row(
              spacing: 12,
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('歌单分类', style: t.headlineMedium),
                      Text(
                        '当前　${all ? '全部歌单' : widget.active}',
                        style: t.bodyMedium?.copyWith(
                          color: c.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                if (all)
                  QuietIconButton(
                    tooltip: '关闭分类',
                    onPressed: () => Navigator.pop(context),
                    icon: const Icon(Icons.close_rounded),
                  )
                else
                  TextButton(
                    onPressed: () => choose('全部'),
                    child: const Text('恢复全部'),
                  ),
              ],
            ),
          ),
          if (groups.isEmpty)
            Padding(
              padding: const EdgeInsets.all(24),
              child: loading
                  ? const Busy()
                  : failed
                  ? Notice(
                      '分类加载失败',
                      action: '重试',
                      onTap: () => load(refresh: true),
                    )
                  : const Notice('暂无可选分类'),
            )
          else ...[
            FacetTabs(names, active, (index) {
              final target = sections[names[index]]?.currentContext;
              if (target != null) {
                Scrollable.ensureVisible(
                  target,
                  duration: reduce
                      ? Duration.zero
                      : const Duration(milliseconds: 280),
                  curve: Curves.easeOutCubic,
                );
              }
            }, fill: true),
            Flexible(
              child: LayoutBuilder(
                builder: (context, box) {
                  final columns = ((box.maxWidth - 40) / (94 * scale))
                      .floor()
                      .clamp(1, 5);
                  return SingleChildScrollView(
                    key: viewport,
                    controller: scroll,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        for (final (i, group) in groups.entries.indexed)
                          Container(
                            key: sections.putIfAbsent(group.key, GlobalKey.new),
                            constraints: BoxConstraints(
                              minHeight: i + 1 == groups.length
                                  ? box.maxHeight
                                  : 0,
                            ),
                            padding: const EdgeInsets.fromLTRB(20, 18, 20, 6),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              spacing: 6,
                              children: [
                                Padding(
                                  padding: const EdgeInsets.only(bottom: 4),
                                  child: Row(
                                    spacing: 8,
                                    children: [
                                      Semantics(
                                        header: true,
                                        child: Text(
                                          group.key,
                                          style: t.titleLarge,
                                        ),
                                      ),
                                      Text(
                                        '${group.value.length}',
                                        style: t.labelMedium?.copyWith(
                                          color: c.onSurfaceVariant,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                                for (
                                  int n = 0;
                                  n < group.value.length;
                                  n += columns
                                )
                                  Row(
                                    spacing: 6,
                                    children: [
                                      for (int j = n; j < n + columns; j++)
                                        Expanded(
                                          child: j >= group.value.length
                                              ? const SizedBox.shrink()
                                              : tag(
                                                  group.value[j]['name'],
                                                  c,
                                                  choose,
                                                ),
                                        ),
                                    ],
                                  ),
                              ],
                            ),
                          ),
                      ],
                    ),
                  );
                },
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget tag(String name, ColorScheme colors, ValueChanged<String> choose) {
    final selected = name == widget.active;
    return Semantics(
      selected: selected,
      child: FilledButton(
        onPressed: () => choose(name),
        style: FilledButton.styleFrom(
          minimumSize: const Size(48, 48),
          padding: const EdgeInsets.all(6),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(14),
          ),
          backgroundColor: selected
              ? colors.primary
              : colors.surfaceContainerHighest,
          foregroundColor: selected ? colors.onPrimary : colors.onSurface,
          overlayColor: Colors.transparent,
        ),
        child: Text(name, textAlign: TextAlign.center),
      ),
    );
  }
}
