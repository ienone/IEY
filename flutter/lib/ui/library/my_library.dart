import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/personal.dart';
import '../../core/preferences.dart';
import '../account/login.dart';
import '../account/login_cover.dart';
import '../design/action_button.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../design/scrolling_bars.dart';
import '../design/shelf.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../discovery/catalog_tiles.dart';
import '../shell/workspace.dart';
import 'cloud_tools.dart';
import 'collection_frame.dart';
import 'favorites_shelf.dart';
import 'listening_stats.dart';
import 'profile.dart';
import 'saved_media.dart';
import 'track_row.dart';

enum _Source {
  cloud('云盘', 'cloud', '音乐云盘'),
  local('本地音乐', 'local', '本地音乐'),
  stats('听歌统计', 'record', '听歌统计');

  const _Source(this.label, this.route, this.title);
  final String label, route, title;
}

class _LibraryVisit {
  _Source source = _Source.stats;
  final favorites = FavoriteCoverState();
}

class Collection extends StatefulWidget {
  const Collection({super.key});
  @override
  State<Collection> createState() => _CollectionState();
}

class _CollectionState extends State<Collection> {
  final scroll = ScrollController();
  late final guestHeader = HeaderProgress(scroll);
  bool overAccount = false, focusAccount = false;
  late final visit = context
      .getInheritedWidgetOfExactType<Workspace>()!
      .entry!
      .remember(_LibraryVisit.new);

  @override
  void dispose() {
    guestHeader.dispose();
    scroll.dispose();
    super.dispose();
  }

  Widget accountMenu(Workspace w) {
    final s = w.session;
    Future<void> choose(String value) async {
      switch (value) {
        case 'logout':
          if (await confirm(
                context,
                '退出登录？',
                "将在这台设备上退出「${s.profile?['name'] ?? '当前账号'}」并停止播放。",
              ) &&
              mounted) {
            await perform(context, s.logout);
          }
        case 'refresh':
          s.refresh(reloadLibrary: true);
        case 'recent':
          w.go('recent', '最近播放');
        case 'local_history':
          w.go('local_history', '本机播放记录');
        case 'dates':
          w.go('dates', '往期推荐');
      }
    }

    const entries = {
      'recent': '最近播放',
      'local_history': '本机播放记录',
      'dates': '往期推荐',
      'refresh': '刷新音乐库',
      'logout': '退出登录',
    };
    final colors = Theme.of(context).colorScheme;
    return IeyMenuAnchor(
      menuChildren: [
        for (final entry in entries.entries)
          MenuItemButton(
            onPressed: entry.key == 'refresh' && s.syncing
                ? null
                : () => choose(entry.key),
            child: Text(entry.value),
          ),
      ],
      builder: (_, menu, _) => ActionButton(
        tooltip: '账户选项',
        icon: const Icon(Glyph.more),
        ink: colors.onSurface,
        fill: colors.surfaceContainerHighest.withValues(alpha: .84),
        onPressed: menu.isOpen ? menu.close : menu.open,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), s = w.session;
    final profile = s.profile, guest = profile == null;
    final t = Theme.of(context), c = t.colorScheme;
    return LayoutBuilder(
      builder: (context, box) {
        final gap = box.maxWidth >= 930 ? 16.0 : 24.0;
        if (guest) {
          final gutter = PageInsets.gutter(context, box.maxWidth);
          return Stack(
            fit: StackFit.expand,
            children: [
              guestHeader.track(_content(null, gutter, gap)),
              Positioned(
                top: 0,
                left: 0,
                right: 0,
                child: IgnorePointer(
                  child: ValueListenableBuilder(
                    valueListenable: guestHeader,
                    builder: (_, p, child) => Container(
                      height: 56,
                      color: scrollTint(
                        c,
                        .32,
                      ).withValues(alpha: scrollEase(p * 2)),
                      padding: EdgeInsets.symmetric(horizontal: gutter),
                      alignment: Alignment.centerLeft,
                      child: ArrivingTitle(
                        scrollEase((p - .16) / .72),
                        child: child!,
                      ),
                    ),
                    child: Text('我的', style: t.textTheme.titleMedium),
                  ),
                ),
              ),
            ],
          );
        }
        return FutureBuilder(
          future: s.music.profile(),
          builder: (_, snap) => CoverTheme.photo(
            url: snap.data?.background,
            photoBuilder: (_, photo) => CollectionFrame(
              controller: scroll,
              overlay: true,
              cover: null,
              title: profile['name'],
              barColor: photo?.toolbar,
              emblem: AccountAvatar(
                profile['avatar'],
                size: 164,
                border: c.onSurface.withValues(alpha: .72),
              ),
              content: (slot, gutter) => _content(
                slot,
                gutter,
                gap,
                facts: snap.data,
                tint: photo?.seed,
              ),
            ),
          ),
        );
      },
    );
  }

  Widget _content(
    GlobalKey? slot,
    double gutter,
    double gap, {
    ListenerFacts? facts,
    Color? tint,
  }) {
    final w = Workspace.of(context), s = w.session;
    final guest = s.profile == null;
    final recent = guest
        ? Prefs.of(context).plays.merge(const [], w.local).songs
        : const <Track>[];
    final spacing = EdgeInsets.symmetric(horizontal: gutter);
    return CustomScrollView(
      controller: scroll,
      key: const PageStorageKey('mine'),
      slivers: [
        SliverToBoxAdapter(child: SizedBox(height: math.min(gap, gutter))),
        if (!guest)
          SliverToBoxAdapter(
            child: Padding(
              padding: spacing,
              child: Column(
                children: [
                  MouseRegion(
                    onEnter: (_) => setState(() => overAccount = true),
                    onExit: (_) => setState(() => overAccount = false),
                    child: Focus(
                      canRequestFocus: false,
                      onFocusChange: (v) {
                        if (mounted) setState(() => focusAccount = v);
                      },
                      child: Stack(
                        children: [
                          ProfileCover(slot!, facts, scroll, tint: tint),
                          Positioned(
                            top: 10,
                            right: 10,
                            child: IgnorePointer(
                              ignoring: !overAccount && !focusAccount,
                              child: AnimatedOpacity(
                                opacity: overAccount || focusAccount ? 1 : 0,
                                duration:
                                    MediaQuery.disableAnimationsOf(context)
                                    ? Duration.zero
                                    : const Duration(milliseconds: 140),
                                child: accountMenu(w),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                  if (s.syncError != null)
                    Notice(s.syncError!, action: '重试', onTap: s.refresh),
                  SizedBox(height: gap),
                ],
              ),
            ),
          ),
        SliverToBoxAdapter(
          child: Padding(
            key: guest ? guestHeader.first : null,
            padding: spacing,
            child: _Collections(visit),
          ),
        ),
        if (guest && recent.isNotEmpty)
          SliverToBoxAdapter(
            child: Padding(
              padding: spacing,
              child: Column(
                children: [
                  SizedBox(height: gap),
                  ShelfTitle('最近播放', () => w.go('recent', '最近播放')),
                  SongPreview(recent, 'recent', '最近播放'),
                ],
              ),
            ),
          ),
        if (!guest) ...[
          SliverToBoxAdapter(
            child: Padding(padding: spacing, child: const _PlaylistShelf()),
          ),
          for (final media in SavedMedia.values)
            SliverToBoxAdapter(
              child: Padding(
                padding: EdgeInsets.fromLTRB(
                  gutter,
                  media == SavedMedia.artists ? gap : 10,
                  gutter,
                  0,
                ),
                child: SavedShelf(media),
              ),
            ),
        ],
        SliverToBoxAdapter(
          child: SizedBox(height: gutter + PageInsets.bottom(context)),
        ),
      ],
    );
  }
}

class _Collections extends StatelessWidget {
  const _Collections(this.visit);
  final _LibraryVisit visit;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final guest = w.session.id == null;
    final scale = layoutTextScale(context);
    return LayoutBuilder(
      builder: (context, box) {
        final stacked = box.maxWidth < 660 * scale;
        final left = (box.maxWidth - 24) * .44;
        final favorite = guest
            ? const LoginCover(title: '我的音乐空间', subtitle: '同步喜欢的音乐和歌单')
            : FavoritesShelf(visit.favorites, stacked);
        final panel = _Sources(visit);
        if (stacked) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            spacing: 16,
            children: [favorite, panel],
          );
        }
        return Stack(
          children: [
            Padding(
              padding: EdgeInsets.only(left: left + 24),
              child: panel,
            ),
            Positioned(
              top: 0,
              bottom: 0,
              left: 0,
              width: left,
              child: favorite,
            ),
          ],
        );
      },
    );
  }
}

class _Sources extends StatefulWidget {
  const _Sources(this.visit);
  final _LibraryVisit visit;
  @override
  State<_Sources> createState() => _SourceState();
}

class _SourceState extends State<_Sources> {
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), s = w.session, t = Theme.of(context);
    final source = widget.visit.source;
    return Material(
      color: t.colorScheme.surfaceContainer,
      borderRadius: BorderRadius.circular(28),
      child: Container(
        constraints: const BoxConstraints(minHeight: 252),
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              spacing: 12,
              children: [
                Expanded(
                  child: ConnectedChoices(
                    choices: {
                      for (final item in _Source.values) item: item.label,
                    },
                    selected: source,
                    onSelect: (next) {
                      if (next == _Source.cloud && s.id == null) {
                        login(context, s);
                        return;
                      }
                      setState(() => widget.visit.source = next);
                    },
                  ),
                ),
                QuietIconButton(
                  size: 44,
                  iconSize: 21,
                  tooltip: '打开${source.label}',
                  icon: const Icon(Glyph.forward),
                  onPressed: () => w.go(
                    source.route,
                    source.title,
                    source == _Source.stats ? const ListenPeriod(true) : null,
                  ),
                ),
              ],
            ),
            switch (source) {
              _Source.stats => const ListeningWeek(compact: true),
              _Source.cloud => FutureBuilder(
                future: s.music.cloud(),
                builder: (context, snap) {
                  final cloud = snap.data;
                  if (snap.hasError) {
                    return Notice(
                      '云盘读取失败',
                      action: '重试',
                      onTap: () => setState(s.music.invalidateCloud),
                    );
                  }
                  return cloud == null
                      ? const Busy()
                      : _SourcePreview(source, cloud.songs, cloudSpace(cloud));
                },
              ),
              _Source.local => _SourcePreview(
                source,
                w.local,
                w.local.isEmpty
                    ? null
                    : listeningDuration(
                        w.local.fold<int>(0, (sum, t) => sum + t.duration) ~/
                            1000,
                      ),
              ),
            },
          ],
        ),
      ),
    );
  }
}

class _PlaylistShelf extends StatelessWidget {
  const _PlaylistShelf();
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), s = w.session;
    final lists = s.ordered(Prefs.of(context).pins);
    return Column(
      spacing: 6,
      children: [
        const SizedBox(height: 10),
        ShelfTitle('我的歌单', () => w.go('userplaylists', '我的歌单')),
        if (lists.isEmpty)
          s.syncing
              ? const Busy()
              : Notice(s.syncError ?? '还没有歌单', action: '刷新', onTap: s.refresh)
        else
          LayoutBuilder(
            builder: (context, box) {
              final side = ((box.maxWidth - 28) / 2.15).clamp(112.0, 160.0);
              return SizedBox(
                height: side + MediaQuery.textScalerOf(context).scale(84),
                child: ShelfStrip(
                  key: const PageStorageKey('library-playlists'),
                  length: lists.length,
                  itemExtent: side + 12,
                  builder: (_, i, node) => Padding(
                    padding: const EdgeInsets.only(right: 12),
                    child: Align(
                      alignment: Alignment.topCenter,
                      child: CatalogTile(
                        lists[i],
                        'playlist',
                        focusNode: node,
                        library: true,
                      ),
                    ),
                  ),
                ),
              );
            },
          ),
      ],
    );
  }
}

class _SourcePreview extends StatelessWidget {
  const _SourcePreview(this.source, this.rows, this.detail);
  final _Source source;
  final List<Track> rows;
  final String? detail;

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context);
    final cloud = source == _Source.cloud;
    final count = rows.isNotEmpty
        ? '${rows.length} 首'
        : cloud
        ? '云盘里还没有歌曲'
        : '还没有本地音乐';
    return Column(
      children: [
        ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 48),
          child: Row(
            children: [
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  [count, ?detail].join('　'),
                  style: t.textTheme.bodyMedium?.copyWith(
                    color: t.colorScheme.onSurfaceVariant,
                  ),
                ),
              ),
              if (!cloud)
                TextButton(onPressed: w.files, child: const Text('添加音乐')),
            ],
          ),
        ),
        if (rows.isNotEmpty)
          SongPreview(
            rows,
            source.route,
            source.title,
            style: RowStyle.preview,
            limit: 3,
          ),
      ],
    );
  }
}
