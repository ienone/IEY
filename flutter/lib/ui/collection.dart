import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/native.dart';
import 'design.dart';
import 'workspace.dart';
import 'login.dart';

class HomeShortcuts extends StatelessWidget {
  const HomeShortcuts({super.key});
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: Align(
        alignment: Alignment.centerLeft,
        child: Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            for (final (kind, label, icon) in [
              ('likes', '我喜欢的音乐', Icons.favorite_rounded),
              ('recent', '最近播放', Icons.history_rounded),
              ('fm', '私人 FM', Icons.radio_rounded),
              ('recommended', '推荐歌单', Icons.auto_awesome_rounded),
            ])
              FilledButton.tonalIcon(
                onPressed: () => w.go(kind, label),
                icon: Icon(icon),
                label: Text(label),
              ),
          ],
        ),
      ),
    );
  }
}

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
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return ListView(
      key: const PageStorageKey('mine'),
      padding: const EdgeInsets.all(24),
      children: [
        if (profile == null)
          Notice('登录后查看私人音乐库', action: '登录', onTap: () => login(context, s))
        else ...[
          Row(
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
                      style: theme.textTheme.headlineSmall,
                    ),
                    FutureBuilder(
                      future: details ??= library('profile'),
                      builder: (context, snap) {
                        final d = snap.data as Json?;
                        if (d == null) return const SizedBox();
                        return Wrap(
                          spacing: 18,
                          children: [
                            if (d['level'] != null) Text('Lv. ${d['level']}'),
                            if (d['songs'] != null) Text('听过 ${d['songs']} 首'),
                            if (d['follows'] != null)
                              Text('关注 ${d['follows']}'),
                            if (d['fans'] != null) Text('粉丝 ${d['fans']}'),
                          ],
                        );
                      },
                    ),
                  ],
                ),
              ),
              IconButton(
                tooltip: '刷新音乐库',
                onPressed: s.syncing ? null : s.refresh,
                icon: const Icon(Icons.refresh_rounded),
              ),
              TextButton(
                onPressed: () async {
                  if (await confirm(
                        context,
                        '退出登录？',
                        '仅移除 IEY Flutter 本机的登录信息，保留原版 IEY 的登录状态。',
                      ) &&
                      context.mounted) {
                    await perform(context, s.logout);
                  }
                },
                child: const Text('退出登录'),
              ),
            ],
          ),
          const SizedBox(height: 20),
          Material(
            color: colors.primaryContainer,
            shape: const RoundedRectangleBorder(
              borderRadius: BorderRadius.horizontal(
                left: Radius.circular(24),
                right: Radius.circular(65),
              ),
            ),
            clipBehavior: Clip.antiAlias,
            child: InkWell(
              onTap: () => w.go('likes', '我喜欢的音乐'),
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Row(
                  children: [
                    Artwork(
                      s.favorites.firstOrNull?.cover,
                      size: 88,
                      radius: 22,
                    ),
                    const SizedBox(width: 18),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '我喜欢的音乐',
                            style: theme.textTheme.titleLarge?.copyWith(
                              color: colors.onPrimaryContainer,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          Text(
                            '${s.liked.length} 首',
                            style: TextStyle(color: colors.onPrimaryContainer),
                          ),
                        ],
                      ),
                    ),
                    if (favorites != null && s.favorites.isNotEmpty)
                      IconButton(
                        tooltip: '心动模式',
                        icon: const Icon(Icons.favorite_border_rounded),
                        onPressed: () => w.go('smart', '心动模式', {
                          'playlist': favorites['id'],
                          'song': s.favorites.first.id,
                        }),
                      ),
                    IconButton.filled(
                      tooltip: '播放喜欢的音乐',
                      onPressed: s.favorites.isEmpty
                          ? null
                          : () => w.player.select(s.favorites, 0),
                      icon: const Icon(Icons.play_arrow_rounded),
                    ),
                  ],
                ),
              ),
            ),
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
              ('local', '本地音乐', Icons.library_music_rounded),
              if (profile != null) ...[
                ('recent', '最近播放', Icons.history_rounded),
                ('cloud', '音乐云盘', Icons.cloud_rounded),
                ('record', '听歌统计', Icons.bar_chart_rounded),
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
        final count = (box.maxWidth / (160 * scale)).floor().clamp(2, 8);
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
                        size: width,
                        radius: kind == 'artist' ? width / 2 : 18,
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
