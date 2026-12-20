import 'dart:math' as math;

import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/personal.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../account/login.dart';
import '../account/login_cover.dart';
import '../design/action_button.dart';
import '../design/art_ink.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../design/motion.dart';
import '../design/scrolling_bars.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../discovery/catalog_tiles.dart';
import '../player/transport.dart';
import '../shell/workspace.dart';
import 'cloud_tools.dart';
import 'collection_frame.dart';
import 'listening_stats.dart';
import 'profile.dart';
import 'saved_media.dart';
import 'track_row.dart';
import 'track_tools.dart';

enum _Source {
  cloud('云盘', 'cloud', '音乐云盘'),
  local('本地音乐', 'local', '本地音乐'),
  stats('听歌统计', 'record', '听歌统计');

  const _Source(this.label, this.route, this.title);
  final String label, route, title;
}

class _LibraryVisit {
  _Source source = _Source.stats;
  int? cover;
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
    final w = Workspace.listening(context), s = w.session;
    final profile = s.profile, guest = profile == null;
    final t = Theme.of(context), c = t.colorScheme;
    final prefs = Prefs.of(context);
    final recent = guest
        ? prefs.plays.merge(const [], w.local).songs
        : const <Track>[];
    return LayoutBuilder(
      builder: (context, box) {
        final gap = box.maxWidth >= 930 ? 16.0 : 24.0;
        Widget content(
          GlobalKey? slot,
          double gutter, {
          ListenerFacts? facts,
          Color? tint,
        }) {
          final spacing = EdgeInsets.symmetric(horizontal: gutter);
          return CustomScrollView(
            controller: scroll,
            key: const PageStorageKey('mine'),
            slivers: [
              SliverToBoxAdapter(
                child: SizedBox(height: math.min(gap, gutter)),
              ),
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
                                      opacity: overAccount || focusAccount
                                          ? 1
                                          : 0,
                                      duration:
                                          MediaQuery.disableAnimationsOf(
                                            context,
                                          )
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
                  child: Padding(
                    padding: spacing,
                    child: const _PlaylistShelf(),
                  ),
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

        if (guest) {
          final gutter = PageInsets.gutter(context, box.maxWidth);
          return Stack(
            fit: StackFit.expand,
            children: [
              guestHeader.track(content(null, gutter)),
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
              content: (slot, gutter) =>
                  content(slot, gutter, facts: snap.data, tint: photo?.seed),
            ),
          ),
        );
      },
    );
  }
}

class _Collections extends StatelessWidget {
  const _Collections(this.visit);
  final _LibraryVisit visit;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final guest = w.session.id == null;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    return LayoutBuilder(
      builder: (context, box) {
        final stacked = box.maxWidth < 660 * scale;
        final left = (box.maxWidth - 24) * .44;
        final favorite = guest
            ? const LoginCover(title: '我的音乐空间', subtitle: '同步喜欢的音乐和歌单')
            : _Favorites(visit, stacked);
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
    final w = Workspace.listening(context),
        s = w.session,
        t = Theme.of(context);
    final source = widget.visit.source;
    Widget preview(List<Track> rows, String? detail) {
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
                    source == _Source.stats ? {'week': true} : const {},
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
                      : preview(cloud.songs, cloudSpace(cloud));
                },
              ),
              _Source.local => preview(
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
    final w = Workspace.listening(context), s = w.session;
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

class _Favorites extends StatefulWidget {
  const _Favorites(this.visit, this.stacked);
  final _LibraryVisit visit;
  final bool stacked;
  @override
  State<_Favorites> createState() => _FavoriteState();
}

class _FavoriteState extends State<_Favorites> {
  bool pressed = false, hover = false;
  List<Track>? previous;
  List<String> covers = const [];
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context), s = w.session;
    final t = Theme.of(context), c = t.colorScheme;
    const origin = PlaySource('likes', '我喜欢的音乐');
    final resume = w.player.owns(origin), playing = resume && w.player.playing;
    final songs = s.favorites;
    if (previous != songs) {
      previous = songs;
      covers = songs
          .map((s) => s.cover)
          .whereType<String>()
          .where((v) => v.isNotEmpty)
          .toSet()
          .toList();
    }
    final compact = widget.stacked;
    final ink = compact ? c.onPrimary : c.onPrimaryContainer;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    final reduced = MediaQuery.disableAnimationsOf(context);
    void play() => w.player.fromSource(origin, songs);
    final shape = compact
        ? const BorderRadius.horizontal(
            left: Radius.circular(32),
            right: Radius.circular(120),
          )
        : const BorderRadius.only(
            topLeft: Radius.circular(28),
            topRight: Radius.circular(112),
            bottomLeft: Radius.circular(64),
            bottomRight: Radius.circular(28),
          );
    return Material(
      color: compact ? c.primary : c.primaryContainer,
      borderRadius: shape,
      clipBehavior: Clip.antiAlias,
      child: ArtInk(
        artworkUrl: covers.firstOrNull,
        onTap: () => w.go('likes', origin.title),
        onHover: (v) => setState(() => hover = v),
        onHighlightChanged: (v) {
          if (mounted) setState(() => pressed = v);
        },
        child: LayoutBuilder(
          builder: (context, box) {
            final width = box.maxWidth;
            final art = compact
                ? math.min(
                    math.min(width * .4, 188.0),
                    math.max(64.0, width - 104 - 60 * scale),
                  )
                : math.min(width * .43, box.maxHeight * .55);
            final large = compact
                ? width - art >= 245 * scale
                : width - art - 58 >= 100 * scale;
            final title = large
                ? t.textTheme.headlineLarge
                : compact
                ? t.textTheme.titleLarge
                : t.textTheme.headlineSmall;
            final caption = Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: compact ? 5 : 12,
              children: [
                Row(
                  spacing: 6,
                  children: [
                    Icon(Glyph.heart, size: compact ? 14 : 18, color: ink),
                    if (s.liked.isNotEmpty)
                      Text(
                        '${s.liked.length} 首',
                        style: t.textTheme.labelLarge?.copyWith(color: ink),
                      ),
                  ],
                ),
                Text(
                  origin.title,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: title?.copyWith(
                    color: ink,
                    fontWeight: compact ? FontWeight.bold : FontWeight.w900,
                  ),
                ),
                if (songs.isEmpty)
                  Text(
                    s.syncing ? '正在加载' : s.syncError ?? '收藏的歌曲会出现在这里',
                    style: t.textTheme.bodySmall?.copyWith(color: ink),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  )
                else if (compact)
                  CollectionPlayback(
                    play: play,
                    resume: resume,
                    playing: playing,
                    tonal: true,
                  )
                else
                  Padding(
                    padding: const EdgeInsets.only(top: 12),
                    child: PlaybackToggle(
                      playing: playing,
                      label: playing ? '暂停我喜欢的音乐' : '播放我喜欢的音乐',
                      toggle: play,
                      sectionSize: 56,
                    ),
                  ),
              ],
            );
            if (compact) {
              return Padding(
                padding: const EdgeInsets.fromLTRB(20, 8, 8, 8),
                child: Row(
                  spacing: 4,
                  children: [
                    Expanded(child: caption),
                    SpringValue(
                      target: reduced
                          ? 0
                          : pressed
                          ? -5
                          : hover
                          ? 4
                          : 0,
                      spring: Springs.expressiveFastSpatial,
                      builder: (_, tilt, child) => Transform.rotate(
                        angle: tilt * math.pi / 180,
                        child: child,
                      ),
                      child: SizedBox.square(
                        dimension: art,
                        child: Material(
                          color: c.primaryContainer,
                          shape: MaterialShapeBorder(
                            shape: MaterialShapes.clover4Leaf,
                          ),
                          clipBehavior: Clip.antiAlias,
                          child: _Clover(covers.take(4).toList(), art),
                        ),
                      ),
                    ),
                  ],
                ),
              );
            }
            return Stack(
              alignment: Alignment.centerLeft,
              children: [
                Positioned(
                  top: 0,
                  bottom: 0,
                  right: 26,
                  width: art,
                  child: covers.isEmpty
                      ? Icon(Glyph.heart, size: art * .48, color: ink)
                      : _FavoriteStrip(
                          covers,
                          art,
                          box.maxHeight,
                          widget.visit,
                          key: ValueKey((
                            art,
                            box.maxHeight,
                            covers.length >= 3,
                          )),
                        ),
                ),
                Padding(
                  padding: EdgeInsets.only(left: 28, right: art + 30),
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerLeft,
                    child: SizedBox(width: width - art - 58, child: caption),
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}

class _Clover extends StatelessWidget {
  const _Clover(this.covers, this.size);
  final List<String> covers;
  final double size;
  @override
  Widget build(BuildContext context) {
    if (covers.isEmpty) {
      return Icon(
        Glyph.heart,
        size: size * .42,
        color: Theme.of(context).colorScheme.onPrimaryContainer,
      );
    }
    if (covers.length == 1) return Artwork(covers.first, size: size, radius: 0);
    final mid = covers.length ~/ 2;
    return Row(
      spacing: 2,
      children: [
        for (final half in [covers.take(mid), covers.skip(mid)])
          Expanded(
            child: Column(
              spacing: 2,
              children: [
                for (final url in half)
                  Expanded(
                    child: SizedBox.expand(
                      child: Artwork(url, size: size, radius: 0),
                    ),
                  ),
              ],
            ),
          ),
      ],
    );
  }
}

class _FavoriteStrip extends StatefulWidget {
  const _FavoriteStrip(
    this.covers,
    this.side,
    this.height,
    this.visit, {
    super.key,
  });
  final List<String> covers;
  final double side, height;
  final _LibraryVisit visit;
  @override
  State<_FavoriteStrip> createState() => _StripState();
}

class _StripState extends State<_FavoriteStrip> {
  late final pages = PageController(
    viewportFraction: (widget.side + 8) / widget.height,
    initialPage: (widget.visit.cover ?? (widget.covers.length >= 3 ? 1 : 0))
        .clamp(0, widget.covers.length - 1),
    keepPage: false,
  );
  @override
  void dispose() {
    pages.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => PageView.builder(
    scrollBehavior: ScrollConfiguration.of(context)
        .copyWith(dragDevices: PointerDeviceKind.values.toSet()),
    scrollDirection: Axis.vertical,
    controller: pages,
    itemCount: widget.covers.length,
    onPageChanged: (i) => widget.visit.cover = i,
    itemBuilder: (_, i) =>
        Center(child: Artwork(widget.covers[i], size: widget.side, radius: 18)),
  );
}
