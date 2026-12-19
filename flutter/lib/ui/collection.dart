import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import 'design.dart';
import '../core/preferences.dart';
import 'workspace.dart';
import 'login.dart';
import '../core/player.dart';

class Collection extends StatefulWidget {
  const Collection({super.key});
  @override
  State<Collection> createState() => _CollectionState();
}

class _CollectionState extends State<Collection> {
  Future<Object?>? details;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final s = w.session;
    final favorites = s.lists
        .where((p) => p['favorites'] == true && p['owner'] == s.id)
        .firstOrNull;
    final profile = s.profile;
    final pins = Prefs.of(context).pins;
    final pinned = [
      for (final id in pins)
        for (final list in s.lists)
          if (list['id'] == id) list,
    ];
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return ListView(
      key: const PageStorageKey('mine'),
      padding: const EdgeInsets.all(24),
      children: [
        if (profile == null)
          Notice('登录后查看私人音乐库', action: '登录', onTap: () => login(context, s))
        else ...[
          Material(
            borderRadius: BorderRadius.circular(28),
            clipBehavior: Clip.antiAlias,
            color: colors.surfaceContainerHigh,
            child: InkWell(
              onTap: () => w.go('listener', profile['name'], {'id': s.id}),
              child: Container(
                padding: const EdgeInsets.all(18),
                decoration: BoxDecoration(
                  gradient: LinearGradient(
                    colors: [
                      colors.surfaceContainer,
                      colors.primaryContainer,
                      colors.surfaceContainerHigh,
                    ],
                  ),
                ),
                child: Row(
                  children: [
                    Artwork(profile['avatar'], size: 76, radius: 38),
                    const SizedBox(width: 18),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            profile['name'],
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: const TextStyle(
                              fontSize: 32,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                          FutureBuilder(
                            future: details ??= library('profile'),
                            builder: (_, snap) {
                              final d = snap.data as Json?;
                              if (d == null) return const SizedBox.shrink();
                              return Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    [
                                      if (d['level'] != null)
                                        'Lv.${d['level']}',
                                      if (d['songs'] != null)
                                        '听过 ${d['songs']} 首',
                                    ].join('    '),
                                  ),
                                  Text(
                                    [
                                      if (d['follows'] != null)
                                        '${d['follows']} 关注',
                                      if (d['fans'] != null) '${d['fans']} 粉丝',
                                    ].join('    '),
                                  ),
                                ],
                              );
                            },
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      tooltip: '刷新音乐库',
                      onPressed: s.syncing
                          ? null
                          : () {
                              setState(() => details = null);
                              s.refresh();
                            },
                      icon: const Icon(Icons.refresh_rounded),
                    ),
                    PopupMenuButton<String>(
                      tooltip: '账户选项',
                      itemBuilder: (_) => [
                        const PopupMenuItem(
                          value: 'logout',
                          child: Text('退出登录'),
                        ),
                      ],
                      onSelected: (_) async {
                        if (await confirm(
                              context,
                              '退出登录？',
                              '仅退出 IEY Flutter，保留 CMP 版的登录状态。',
                            ) &&
                            context.mounted) {
                          await perform(context, s.logout);
                        }
                      },
                    ),
                  ],
                ),
              ),
            ),
          ),
          const SizedBox(height: 16),
          LayoutBuilder(
            builder: (_, box) {
              final card = _LikedShelf(favorites);
              const stats = _LocalOverview();
              return box.maxWidth >= 746 &&
                      MediaQuery.textScalerOf(context).scale(14) < 17
                  ? Row(
                      children: [
                        Expanded(flex: 44, child: card),
                        const SizedBox(width: 22),
                        const Expanded(flex: 56, child: stats),
                      ],
                    )
                  : Column(children: [card, const SizedBox(height: 16), stats]);
            },
          ),
          if (s.syncError != null)
            Notice(s.syncError!, action: '重试', onTap: s.refresh),
        ],
        const SizedBox(height: 18),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            for (final (kind, title, icon) in [
              if (profile == null)
                ('local', '本地音乐', Icons.library_music_rounded),
              if (profile != null) ...[
                ('recent', '最近播放', Icons.history_rounded),
                ('local_history', '本机播放记录', Icons.history_toggle_off),

                ('albums', '收藏专辑', Icons.album_rounded),
                ('artists', '收藏歌手', Icons.person_rounded),
                ('dates', '历史推荐', Icons.calendar_month_rounded),
              ],
            ])
              FilledButton.tonalIcon(
                onPressed: () =>
                    w.go(kind, title, kind == 'record' ? {'week': true} : {}),
                icon: Icon(icon),
                label: Text(title),
              ),
          ],
        ),
        if (pinned.isNotEmpty) ...[
          const SizedBox(height: 16),
          Text('固定歌单', style: theme.textTheme.titleLarge),
          const SizedBox(height: 10),
          CatalogGrid(items: pinned, kind: 'playlist'),
        ],
        if (profile != null)
          for (final mine in [true, false]) ...[
            const SizedBox(height: 24),
            Row(
              children: [
                Expanded(
                  child: Text(
                    mine ? '创建的歌单' : '收藏的歌单',
                    style: theme.textTheme.titleLarge,
                  ),
                ),
                if (mine)
                  TextButton.icon(
                    onPressed: () => editList(context, s),
                    label: const Text('新建歌单'),
                    icon: const Icon(Icons.add_rounded),
                  ),
              ],
            ),
            const SizedBox(height: 10),
            CatalogGrid(
              items: s.lists
                  .where(
                    (p) =>
                        p['favorites'] != true && (p['owner'] == s.id) == mine,
                  )
                  .toList(),
              kind: 'playlist',
              loading: s.syncing,
            ),
          ],
      ],
    );
  }
}

class CatalogGrid extends StatelessWidget {
  const CatalogGrid({
    super.key,
    required this.items,
    required this.kind,
    this.loading = false,
  });
  final List<Json> items;
  final String kind;
  final bool loading;
  @override
  Widget build(BuildContext context) {
    if (items.isEmpty) return loading ? const Busy() : const Notice('暂无内容');
    final w = Workspace.of(context);
    final scale = MediaQuery.textScalerOf(context).scale(15) / 15;
    return LayoutBuilder(
      builder: (context, box) {
        final count = (box.maxWidth / (168 * scale)).floor().clamp(1, 8);
        final width = (box.maxWidth - 16 * (count - 1)) / count;
        return Wrap(
          spacing: 16,
          runSpacing: 18,
          children: [
            for (final p in items)
              SizedBox(
                width: width,
                child: InkWell(
                  borderRadius: BorderRadius.circular(18),
                  onTap: () =>
                      w.go(kind, p['title'], {'id': p['id'], 'item': p}),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Artwork(
                        p['cover'],
                        playlistId: kind == 'playlist' ? p['id'] : null,
                        size: width,
                        radius:
                            kind == 'artist' &&
                                Prefs.of(context).get('squareArtist') == false
                            ? width / 2
                            : 18,
                      ),
                      const SizedBox(height: 7),
                      Text(
                        p['title'],
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: Theme.of(context).textTheme.titleSmall,
                      ),
                      if (p['size'] != null || p['by'] != null)
                        Text(
                          p['size'] != null ? '${p['size']} 首' : p['by'],
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: Theme.of(context).textTheme.bodySmall,
                        ),
                    ],
                  ),
                ),
              ),
          ],
        );
      },
    );
  }
}

Future<bool> editList(
  BuildContext context,
  Session session, {
  Json? item,
  String? description,
}) async {
  final title = TextEditingController(text: item?['title']);
  final note = TextEditingController(text: description);
  bool hidden = false;
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => StatefulBuilder(
      builder: (context, set) => AlertDialog(
        title: Text(item == null ? '新建歌单' : '编辑歌单'),
        scrollable: true,
        content: SizedBox(
          width: 360,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: title,
                autofocus: true,
                onChanged: (_) => set(() {}),
                decoration: const InputDecoration(labelText: '歌单名称'),
              ),
              if (item == null)
                SwitchListTile(
                  value: hidden,
                  onChanged: (v) => set(() => hidden = v),
                  title: const Text('设为隐私歌单'),
                )
              else
                TextField(
                  controller: note,
                  maxLines: 3,
                  decoration: const InputDecoration(labelText: '简介'),
                ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: title.text.trim().isEmpty
                ? null
                : () => Navigator.pop(context, true),
            child: const Text('保存'),
          ),
        ],
      ),
    ),
  );
  if (ok != true || !context.mounted) return false;
  return perform(context, () async {
    if (item == null) {
      await session.change('create', {
        'name': title.text.trim(),
        'private': hidden,
        'draft': DateTime.now().microsecondsSinceEpoch.toString(),
      });
    } else {
      await session.change('edit', {
        'id': item['id'],
        'name': title.text.trim(),
        'description': note.text,
      });
    }
    await session.refresh();
  });
}

class _LikedShelf extends StatelessWidget {
  const _LikedShelf(this.list);
  final Json? list;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final s = w.session;
    final c = Theme.of(context).colorScheme;
    const origin = PlaySource('likes', '我喜欢的音乐');
    final playing = w.player.playing && w.player.owns(origin);
    return Material(
      color: c.primaryFixedDim,
      clipBehavior: Clip.antiAlias,
      borderRadius: const BorderRadius.only(
        topLeft: Radius.circular(26),
        topRight: Radius.circular(110),
        bottomLeft: Radius.circular(70),
        bottomRight: Radius.circular(26),
      ),
      child: InkWell(
        onTap: () => w.go('likes', '我喜欢的音乐'),
        child: SizedBox(
          height: 258,
          child: Stack(
            children: [
              if (s.favorites.isNotEmpty)
                Positioned(
                  top: -94,
                  bottom: -94,
                  right: 20,
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      for (final t in s.favorites.take(3))
                        Padding(
                          padding: const EdgeInsets.symmetric(vertical: 4),
                          child: Artwork(t.cover, size: 140, radius: 18),
                        ),
                    ],
                  ),
                ),
              Positioned.fill(
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    gradient: LinearGradient(
                      colors: [
                        c.primaryFixedDim,
                        c.primaryFixedDim.withValues(alpha: 0),
                      ],
                      stops: const [.44, .83],
                    ),
                  ),
                ),
              ),
              Positioned.fill(
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(24, 0, 48, 0),
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Icon(
                            Icons.favorite_rounded,
                            color: c.onPrimaryFixed,
                            size: 19,
                          ),
                          const SizedBox(width: 7),
                          Text(
                            '${s.liked.length} 首',
                            style: TextStyle(color: c.onPrimaryFixed),
                          ),
                        ],
                      ),
                      const SizedBox(height: 12),
                      Text(
                        '我喜欢的音乐',
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 28,
                          fontWeight: FontWeight.w900,
                          color: c.onPrimaryFixed,
                        ),
                      ),
                      const SizedBox(height: 18),
                      Row(
                        children: [
                          IconButton.filled(
                            tooltip: playing ? '暂停喜欢的音乐' : '播放喜欢的音乐',
                            style: IconButton.styleFrom(
                              minimumSize: const Size.square(54),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(19),
                              ),
                            ),
                            onPressed: s.favorites.isEmpty
                                ? null
                                : () =>
                                      w.player.fromSource(origin, s.favorites),
                            icon: Icon(
                              playing
                                  ? Icons.pause_rounded
                                  : Icons.play_arrow_rounded,
                            ),
                          ),
                          if (list != null && s.favorites.isNotEmpty)
                            IconButton(
                              tooltip: '心动模式',
                              color: c.onPrimaryFixed,
                              icon: const Icon(Icons.favorite_border_rounded),
                              onPressed: () => w.go('smart', '心动模式', {
                                'playlist': list!['id'],
                                'song': s.favorites.first.id,
                              }),
                            ),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _LocalOverview extends StatefulWidget {
  const _LocalOverview();
  @override
  State<_LocalOverview> createState() => _OverviewState();
}

class _OverviewState extends State<_LocalOverview> {
  int tab = 2, week = 0;
  Future<Object?>? cloud;
  static const sections = ['云盘', '本地音乐', '听歌统计'];
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final c = Theme.of(context).colorScheme;
    final p = Prefs.of(context);
    void open() => w.go(
      ['cloud', 'local', 'record'][tab],
      sections[tab],
      tab == 2 ? {'week': true} : {},
    );
    final now = DateTime.now();
    final days = List.generate(
      7,
      (i) => DateTime(
        now.year,
        now.month,
        now.day - now.weekday + 1 + i - week * 7,
      ),
    );
    final totals = days.map(p.seconds).toList();
    final seconds = totals.fold<int>(0, (a, b) => a + b);
    final peak = totals.fold<int>(1, (a, b) => a > b ? a : b);
    String label(int n) => n >= 3600
        ? '${n ~/ 3600} 小时 ${n ~/ 60 % 60} 分钟'
        : n >= 60
        ? '${n ~/ 60} 分钟'
        : '$n 秒';
    String date(DateTime d) => '${d.month}/${d.day}';
    Widget preview(List<Track> rows) => rows.isEmpty
        ? const Center(child: Text('暂无歌曲'))
        : ListView.builder(
            itemCount: rows.length,
            itemBuilder: (_, i) {
              final t = rows[i];
              return ListTile(
                dense: true,
                leading: Artwork(t.cover, size: 32, radius: 8),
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
                onTap: () => w.player.fromSource(
                  PlaySource(tab == 0 ? 'cloud' : 'local', sections[tab]),
                  rows,
                  at: i,
                ),
              );
            },
          );
    return Container(
      height: 258,
      padding: const EdgeInsets.fromLTRB(14, 12, 14, 16),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(26),
        color: c.surfaceContainerLow,
      ),
      child: Column(
        children: [
          Row(
            children: [
              for (final (i, name) in sections.indexed)
                Expanded(
                  child: TextButton(
                    style: TextButton.styleFrom(
                      padding: EdgeInsets.zero,
                      backgroundColor: tab == i ? c.primary : null,
                      foregroundColor: tab == i
                          ? c.onPrimary
                          : c.onSurfaceVariant,
                    ),
                    onPressed: () {
                      if (tab == i) {
                        open();
                      } else {
                        setState(() {
                          tab = i;
                          if (i == 0) cloud ??= library('cloud');
                        });
                      }
                    },
                    child: Text(
                      name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                ),
              IconButton(
                tooltip: '打开${sections[tab]}',
                onPressed: open,
                icon: const Icon(Icons.arrow_forward_rounded),
              ),
            ],
          ),
          if (tab == 2) ...[
            Row(
              children: [
                Flexible(
                  child: Text(
                    '${date(days.first)} – ${date(days.last)}',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
                IconButton(
                  tooltip: '上一周',
                  onPressed: () => setState(() => week++),
                  icon: const Icon(Icons.chevron_left_rounded),
                ),
                IconButton(
                  tooltip: '下一周',
                  onPressed: week == 0 ? null : () => setState(() => week--),
                  icon: const Icon(Icons.chevron_right_rounded),
                ),
                Expanded(
                  child: Text(
                    label(seconds),
                    textAlign: TextAlign.end,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontSize: 19,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
              ],
            ),
            Expanded(
              child: Row(
                children: [
                  for (final (i, n) in totals.indexed)
                    Expanded(
                      child: Tooltip(
                        message: '${date(days[i])}  ${label(n)}',
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.end,
                          children: [
                            Flexible(
                              child: FractionallySizedBox(
                                heightFactor: .045 + .78 * n / peak,
                                child: Container(
                                  width: n > 0 ? 18 : 5,
                                  decoration: BoxDecoration(
                                    color: c.primary.withValues(
                                      alpha: i == now.weekday - 1 && week == 0
                                          ? 1
                                          : .50,
                                    ),
                                    borderRadius: BorderRadius.circular(20),
                                  ),
                                ),
                              ),
                            ),
                            const SizedBox(height: 8),
                            Text(
                              i == now.weekday - 1 && week == 0
                                  ? '今天'
                                  : '一二三四五六日'[i],
                              style: const TextStyle(fontSize: 12),
                            ),
                          ],
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ] else if (tab == 1)
            Expanded(
              child: w.local.isEmpty
                  ? Center(
                      child: TextButton(
                        onPressed: open,
                        child: const Text('导入本地音乐'),
                      ),
                    )
                  : preview(w.local),
            )
          else
            Expanded(
              child: FutureBuilder(
                future: cloud,
                builder: (_, snap) {
                  if (snap.hasError) {
                    return Notice(
                      '云盘加载失败',
                      action: '重试',
                      onTap: () => setState(() => cloud = library('cloud')),
                    );
                  }
                  if (!snap.hasData) return const Busy();
                  final data = snap.data as Json;
                  return preview(
                    tracks([
                      for (final row in data['tracks'])
                        {...row as Json, 'cloud': true},
                    ]),
                  );
                },
              ),
            ),
        ],
      ),
    );
  }
}
