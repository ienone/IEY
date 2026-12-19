import 'dart:ui' show ImageFilter;

import 'package:material_ui/material_ui.dart';
// Replace the path adapter when material_ui exports a polygon clipper.
// ignore: implementation_imports
import 'package:material_ui/src/shapes/rounded_polygon.dart'
    show RoundedPolygonInternals;

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import '../core/preferences.dart';
import '../core/player.dart';
import 'actions.dart';
import 'design.dart';
import 'library.dart';
import 'collection.dart';
import 'workspace.dart';

class Sidebar extends StatelessWidget {
  const Sidebar({
    super.key,
    required this.wide,
    required this.roots,
    required this.selected,
    required this.visit,
    required this.session,
    required this.settings,
  });
  final bool wide;
  static double widthOf(BuildContext context, bool wide) =>
      !wide || Prefs.of(context).get('compactRail') == true ? 84 : 224;
  final List<Destination> roots;
  final Destination selected;
  final ValueChanged<Destination> visit;
  final Session session;
  final VoidCallback settings;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final compact = !wide || p.get('compactRail') == true;
    final c = Theme.of(context).colorScheme;
    final pinned = p.pins;
    final lists = {for (final row in session.lists) row['id']: row};
    final ids = {
      ...pinned,
      ...session.lists
          .where((r) => r['owner'] == session.id && r['favorites'] != true)
          .map((r) => r['id'] as int),
    };
    Widget row(
      String label,
      Widget icon,
      bool active,
      VoidCallback go, {
      bool list = false,
    }) => Tooltip(
      message: label,
      child: Material(
        color: active ? c.secondaryContainer : Colors.transparent,
        borderRadius: BorderRadius.circular(list ? 18 : 32),
        child: InkWell(
          borderRadius: BorderRadius.circular(list ? 18 : 32),
          onTap: go,
          child: Container(
            padding: EdgeInsets.symmetric(
              horizontal: compact
                  ? 0
                  : list
                  ? 12
                  : 16,
            ),
            height: list ? 48 : 56,
            child: Row(
              mainAxisAlignment: compact
                  ? MainAxisAlignment.center
                  : MainAxisAlignment.start,
              children: [
                IconTheme(
                  data: IconThemeData(
                    size: 23,
                    color: active ? c.onSecondaryContainer : c.onSurfaceVariant,
                  ),
                  child: icon,
                ),
                if (!compact) ...[
                  SizedBox(width: list ? 9 : 12),
                  Expanded(
                    child: Text(
                      label,
                      maxLines: list ? 2 : 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontWeight: FontWeight.w600,
                        fontSize: 14,
                        color: active
                            ? c.onSecondaryContainer
                            : c.onSurfaceVariant,
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
    return SizedBox(
      width: widthOf(context, wide),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 0, 14, 14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SizedBox(height: MediaQuery.sizeOf(context).height > 630 ? 62 : 35),
            if (wide)
              Align(
                alignment: compact ? Alignment.center : Alignment.centerLeft,
                child: IconButton(
                  tooltip: compact ? '展开导航' : '收起导航',
                  onPressed: () => p.set('compactRail', !compact),
                  icon: Icon(
                    compact
                        ? Icons.view_sidebar_outlined
                        : Icons.view_sidebar_rounded,
                  ),
                ),
              ),
            const SizedBox(height: 6),
            for (final (i, icon) in [
              Icons.home_rounded,
              Icons.explore_outlined,
              Icons.person_outline_rounded,
              if (session.id == null) Icons.queue_music_rounded,
            ].indexed)
              row(
                roots[i].title,
                Icon(icon),
                selected.kind == roots[i].kind,
                () => visit(roots[i]),
              ),
            Expanded(
              child: ListView(
                padding: EdgeInsets.zero,
                children: [
                  if (ids.isNotEmpty && !compact)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(12, 22, 0, 10),
                      child: Text(
                        '我的歌单',
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                          color: c.onSurfaceVariant,
                        ),
                      ),
                    ),
                  for (final id in ids)
                    if (lists[id] case final item?)
                      row(
                        item['title'],
                        Artwork(
                          item['cover'],
                          size: 32,
                          radius: 6,
                          playlistId: id,
                        ),
                        selected.kind == 'playlist' &&
                            selected.args['id'] == id,
                        () => visit(
                          Destination('playlist', item['title'], {
                            'id': id,
                            'item': item,
                          }),
                        ),
                        list: true,
                      ),
                ],
              ),
            ),
            row(
              '设置',
              const Icon(Icons.settings_outlined),
              selected.kind == 'settings',
              settings,
            ),
          ],
        ),
      ),
    );
  }
}

class ShelfTitle extends StatelessWidget {
  const ShelfTitle(
    this.text,
    this.open, {
    super.key,
    this.trailing,
    this.play,
    this.prominent = false,
    this.playing = false,
  });
  final String text;
  final VoidCallback open;
  final Widget? trailing;
  final VoidCallback? play;
  final bool prominent, playing;
  @override
  Widget build(BuildContext context) => SizedBox(
    height: 52,
    child: Row(
      children: [
        Expanded(
          child: Align(
            alignment: Alignment.centerLeft,
            child: InkWell(
              onTap: open,
              borderRadius: BorderRadius.circular(12),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Flexible(
                    child: Text(
                      text,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: prominent ? 24 : 21,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                  ),
                  const SizedBox(width: 6),
                  const Icon(Icons.arrow_forward_rounded, size: 18),
                ],
              ),
            ),
          ),
        ),
        ?trailing,
        if (play != null)
          IconButton.filled(
            tooltip: playing ? '暂停$text' : '播放$text',
            style: IconButton.styleFrom(
              minimumSize: Size.square(prominent ? 48 : 40),
              backgroundColor: prominent
                  ? null
                  : Theme.of(context).colorScheme.surfaceContainerHigh,
              foregroundColor: prominent
                  ? null
                  : Theme.of(context).colorScheme.primary,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(16),
              ),
            ),
            onPressed: play,
            icon: Icon(
              playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
            ),
          ),
      ],
    ),
  );
}

class RecentMusic extends StatefulWidget {
  const RecentMusic({super.key, this.preview = false});
  final bool preview;
  @override
  State<RecentMusic> createState() => _RecentMusicState();
}

class _RecentMusicState extends State<RecentMusic> {
  late Future<Object?> remote = library('recent');
  void refresh() => setState(() => remote = library('recent'));

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    return FutureBuilder(
      future: remote,
      builder: (context, snap) {
        final rows = Prefs.of(context)
            .mergedRecent((snap.data as List?)?.cast<Json>() ?? const []);
        final empty = snap.hasError
            ? Notice('无法加载最近播放', action: '重试', onTap: refresh)
            : snap.hasData
            ? const Notice('暂无最近播放')
            : const Busy();
        if (!widget.preview) {
          return TrackList(
            title: '最近播放',
            rows: rows,
            player: w.player,
            refresh: refresh,
            empty: empty,
          );
        }
        return Column(
          children: [
            ShelfTitle(
              '最近播放',
              () => w.go('recent', '最近播放'),
              play: rows.isEmpty
                  ? null
                  : () => w.player.fromSource(
                      const PlaySource('recent', '最近播放'),
                      rows,
                    ),
              playing:
                  w.player.playing &&
                  w.player.owns(const PlaySource('recent', '最近播放')),
            ),
            const SizedBox(height: 6),
            if (rows.isEmpty)
              SizedBox(height: 230, child: empty)
            else
              SongPreview(rows, 'recent', '最近播放'),
          ],
        );
      },
    );
  }
}

class Dashboard extends StatefulWidget {
  const Dashboard({super.key, required this.daily, required this.retry});
  final Future<List<Track>> daily;
  final VoidCallback retry;
  @override
  State<Dashboard> createState() => _DashboardState();
}

class _DashboardState extends State<Dashboard> {
  late Future<Object?> recommended = library('recommended');
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final width = box.maxWidth;
        final wide =
            width >= 776 && MediaQuery.textScalerOf(context).scale(14) < 17;
        final radio = const _RadioShelf(key: ValueKey('radio'));
        const history = RecentMusic(preview: true);
        return ListView(
          key: const PageStorageKey('dashboard'),
          padding: EdgeInsets.fromLTRB(wide ? 32 : 18, 18, wide ? 32 : 18, 36),
          children: [
            FutureBuilder(
              future: widget.daily,
              builder: (_, snap) {
                final rows = snap.data ?? [];
                return Column(
                  children: [
                    ShelfTitle(
                      '今日推荐',
                      () => w.go('daily', '今日推荐'),
                      prominent: true,
                      play: rows.isEmpty
                          ? null
                          : () => w.player.fromSource(
                              const PlaySource('daily', '今日推荐'),
                              rows,
                            ),
                      playing:
                          w.player.playing &&
                          w.player.owns(const PlaySource('daily', '今日推荐')),
                    ),
                    const SizedBox(height: 4),
                    SizedBox(
                      height: (width * .216).clamp(156.0, 216.0),
                      child: snap.hasError
                          ? Notice(
                              '无法读取每日推荐',
                              action: '重试',
                              onTap: widget.retry,
                            )
                          : !snap.hasData
                          ? const Busy()
                          : rows.isEmpty
                          ? const Notice('今天暂无推荐')
                          : CarouselView.weighted(
                              flexWeights: width >= 890
                                  ? [10, 10, 6, 4]
                                  : width >= 615
                                  ? [10, 10, 5]
                                  : [9, 4],
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(20),
                              ),
                              padding: const EdgeInsets.all(4),
                              itemSnapping: true,
                              enableSplash: false,
                              children: [
                                for (int i = 0; i < rows.length; i++)
                                  _DailyCard(rows, i),
                              ],
                            ),
                    ),
                  ],
                );
              },
            ),
            const SizedBox(height: 14),
            if (wide)
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(flex: 43, child: radio),
                  const SizedBox(width: 20),
                  Expanded(flex: 57, child: history),
                ],
              )
            else ...[
              radio,
              const SizedBox(height: 12),
              history,
            ],
            const SizedBox(height: 16),
            FutureBuilder(
              future: recommended,
              builder: (_, snap) {
                if (snap.hasError) {
                  return Notice(
                    '无法读取推荐歌单',
                    action: '重试',
                    onTap: () =>
                        setState(() => recommended = library('recommended')),
                  );
                }
                final items = (snap.data as List?)?.cast<Json>() ?? [];
                if (items.isEmpty) return const SizedBox.shrink();
                return _PlaylistPreview(items);
              },
            ),
          ],
        );
      },
    );
  }
}

class _DailyCard extends StatelessWidget {
  const _DailyCard(this.rows, this.index);
  final List<Track> rows;
  final int index;
  static const origin = PlaySource('daily', '今日推荐');
  @override
  Widget build(BuildContext context) {
    final p = Workspace.of(context).player;
    final colors = Theme.of(context).colorScheme;
    final song = rows[index];
    final active = p.currentRow(origin, rows, index);
    final playing = active && p.owns(origin) && p.playing;
    return SongMenuRegion(
      song: song,
      index: index,
      onTap: () => p.fromSource(origin, rows, at: index),
      child: Stack(
        fit: StackFit.expand,
        children: [
          _HeroCover(song),
          Positioned(
            top: 8,
            right: 8,
            child: AnimatedScale(
              duration: MediaQuery.disableAnimationsOf(context)
                  ? Duration.zero
                  : const Duration(milliseconds: 180),
              scale: active ? 1 : 0,
              child: ClipPath(
                clipper: const _Sun(),
                child: ColoredBox(
                  color: colors.tertiary,
                  child: SizedBox.square(
                    dimension: 32,
                    child: Icon(
                      playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
                      size: 18,
                      color: colors.onTertiary,
                    ),
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _HeroCover extends StatelessWidget {
  const _HeroCover(this.song);
  final Track song;
  @override
  Widget build(BuildContext context) => Semantics(
    label: '${song.title}，${song.artist}',
    button: true,
    child: Stack(
      fit: StackFit.expand,
      children: [
        Artwork(song.cover, size: 332, radius: 0),
        Positioned.fill(
          child: ShaderMask(
            shaderCallback: (bounds) => const LinearGradient(
              begin: Alignment.topCenter,
              end: Alignment.bottomCenter,
              colors: [Colors.transparent, Colors.black],
              stops: [.28, .94],
            ).createShader(bounds),
            blendMode: BlendMode.dstIn,
            child: ImageFiltered(
              imageFilter: ImageFilter.blur(sigmaX: 5, sigmaY: 5),
              child: Artwork(song.cover, size: 332, radius: 0),
            ),
          ),
        ),
        const DecoratedBox(
          decoration: BoxDecoration(
            gradient: LinearGradient(
              begin: Alignment.topCenter,
              end: Alignment.bottomCenter,
              colors: [Colors.transparent, Color(0xc8000000)],
              stops: [.32, 1],
            ),
          ),
        ),
        Positioned(
          left: 15,
          bottom: 13,
          child: SizedBox(
            width: 310,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  song.title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    fontSize: 29,
                    height: 1.22,
                    fontWeight: FontWeight.w900,
                    color: Colors.white,
                  ),
                ),
                Text(
                  song.artist,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                    color: Colors.white,
                  ),
                ),
              ],
            ),
          ),
        ),
      ],
    ),
  );
}

class SongPreview extends StatelessWidget {
  const SongPreview(
    this.rows,
    this.kind,
    this.title, {
    super.key,
    this.args = const {},
    this.limit = 4,
    this.remaining = const [],
  });
  final List<Track> rows;
  final int limit;
  final List<int> remaining;
  final String kind, title;
  final Json args;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final c = Theme.of(context).colorScheme;
    final origin = PlaySource(kind, title, args);
    return ClipRRect(
      borderRadius: BorderRadius.circular(18),
      child: Column(
        children: [
          for (final (i, song) in rows.take(limit).indexed)
            Padding(
              padding: const EdgeInsets.only(bottom: 2),
              child: Material(
                color: w.player.currentRow(origin, rows, i)
                    ? c.secondaryContainer
                    : c.surfaceContainerLow,
                borderRadius: BorderRadius.circular(4),
                child: SongMenuRegion(
                  song: song,
                  index: i,
                  onTap: () => w.player.fromSource(
                    origin,
                    rows,
                    at: i,
                    remaining: remaining,
                  ),
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 56),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 5,
                    ),
                    child: Row(
                      children: [
                        Artwork(song.cover, size: 38, radius: 10),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                song.title,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(
                                  fontSize: 16,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                              Text(
                                song.artist,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 13,
                                  color: c.onSurfaceVariant,
                                ),
                              ),
                            ],
                          ),
                        ),
                        Text(
                          timeLabel(song.duration),
                          style: TextStyle(
                            color: c.onSurfaceVariant,
                            fontSize: 13,
                          ),
                        ),
                        const SizedBox(width: 8),
                        Heart(song, withCount: true),
                        SongActions(song: song, index: i),
                      ],
                    ),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

class _RadioShelf extends StatefulWidget {
  const _RadioShelf({super.key});
  @override
  State<_RadioShelf> createState() => _RadioState();
}

class _RadioState extends State<_RadioShelf> {
  String mode = 'default';
  static const modes = {
    'default': '默认',
    'FAMILIAR': '熟悉',
    'EXPLORE': '探索',
    'EXERCISE': '运动',
    'FOCUS': '专注',
    'NIGHT_EMO': '深夜',
  };
  late Future<List<Track>> batch = fetch();
  Future<List<Track>> fetch() => library('fm', {'mode': mode}).then(tracks);
  void tune(String key) => setState(() {
    mode = key;
    batch = fetch();
  });
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final p = w.player;
    final active =
        p.source?.kind == 'fm' &&
        p.source?.args['mode'] == mode &&
        p.track != null;
    return Column(
      children: [
        Row(
          children: [
            Expanded(
              child: InkWell(
                onTap: () => w.go('fm', '私人 FM', {'mode': mode}),
                child: const Text(
                  '私人 FM',
                  style: TextStyle(fontWeight: FontWeight.w800, fontSize: 21),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
            ),
            TextButton.icon(
              onPressed: () => w.go('likes', '我喜欢的音乐'),
              icon: const Icon(Icons.favorite_rounded, size: 18),
              label: const Text('我喜欢的音乐'),
            ),
          ],
        ).withHeight(52),
        const SizedBox(height: 6),
        SizedBox(
          height: 230,
          child: FutureBuilder(
            future: batch,
            builder: (_, snap) {
              final rows = active ? p.queue : snap.data;
              if (!active && (snap.hasError || rows?.isEmpty == true)) {
                return Notice(
                  '私人 FM 加载失败',
                  action: '重试',
                  onTap: () => tune(mode),
                );
              }
              if (rows == null) return const Busy();
              final song = active ? p.track! : rows.first;
              void play() => active
                  ? p.toggle()
                  : p.fromSource(
                      PlaySource('fm', '私人 FM', {'mode': mode}),
                      rows,
                      at: 0,
                    );
              void skip() {
                if (active) {
                  p.step(1);
                } else if (rows.length > 1) {
                  setState(() => batch = Future.value(rows.skip(1).toList()));
                } else {
                  tune(mode);
                }
              }

              return CoverTheme(
                url: song.cover,
                child: Builder(
                  builder: (context) {
                    final c = Theme.of(context).colorScheme;
                    return Material(
                      color: c.primaryContainer,
                      borderRadius: BorderRadius.circular(22),
                      clipBehavior: Clip.antiAlias,
                      child: Stack(
                        children: [
                          Positioned.fill(
                            child: InkWell(
                              onTap: play,
                              child: Padding(
                                padding: const EdgeInsets.fromLTRB(
                                  17,
                                  34,
                                  23,
                                  62,
                                ),
                                child: Row(
                                  children: [
                                    Artwork(song.cover, size: 86, radius: 19),
                                    const SizedBox(width: 15),
                                    Expanded(
                                      child: Column(
                                        mainAxisSize: MainAxisSize.min,
                                        crossAxisAlignment:
                                            CrossAxisAlignment.start,
                                        children: [
                                          Text(
                                            song.title,
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: TextStyle(
                                              fontSize: 22,
                                              fontWeight: FontWeight.w800,
                                              color: c.onPrimaryContainer,
                                            ),
                                          ),
                                          const SizedBox(height: 10),
                                          Text(
                                            song.artist,
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: TextStyle(
                                              fontSize: 15,
                                              color: c.onPrimaryContainer,
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                          ),
                          Positioned(
                            top: 9,
                            right: 11,
                            child: ClipPath(
                              clipper: const _Sun(),
                              child: IconButton.filled(
                                style: IconButton.styleFrom(
                                  fixedSize: const Size.square(58),
                                  shape: const RoundedRectangleBorder(),
                                ),
                                tooltip: active && p.playing
                                    ? '暂停私人 FM'
                                    : '播放私人 FM',
                                onPressed: play,
                                icon: Icon(
                                  active && p.playing
                                      ? Icons.pause_rounded
                                      : Icons.play_arrow_rounded,
                                ),
                              ),
                            ),
                          ),
                          Positioned(
                            left: 14,
                            right: 12,
                            bottom: 12,
                            child: Row(
                              children: [
                                PopupMenuButton<String>(
                                  tooltip: '调频  ${modes[mode]}',
                                  initialValue: mode,
                                  onSelected: tune,
                                  itemBuilder: (_) => [
                                    for (final m in modes.entries)
                                      PopupMenuItem(
                                        value: m.key,
                                        child: Text(m.value),
                                      ),
                                  ],
                                  icon: const Icon(Icons.tune_rounded),
                                ),
                                const Spacer(),
                                Heart(song),
                                IconButton(
                                  tooltip: '丢弃 FM 曲目',
                                  icon: const Icon(
                                    Icons.delete_outline_rounded,
                                  ),
                                  onPressed: () async {
                                    if (!await confirm(
                                          context,
                                          '丢弃 FM 曲目？',
                                          song.title,
                                        ) ||
                                        !context.mounted) {
                                      return;
                                    }
                                    await perform(context, () async {
                                      await w.session.change('trash', {
                                        'id': song.id,
                                        'seconds': active
                                            ? p.clock.value.position ~/ 1000
                                            : 0,
                                      });
                                      if (!mounted) return;
                                      if (active) {
                                        await p.discard(song.id!);
                                      } else {
                                        skip();
                                      }
                                    });
                                  },
                                ),
                                IconButton(
                                  tooltip: '下一首 FM',
                                  onPressed: skip,
                                  icon: const Icon(Icons.skip_next_rounded),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}

extension on Widget {
  Widget withHeight(double height) => SizedBox(height: height, child: this);
}

class _Sun extends CustomClipper<Path> {
  const _Sun();
  @override
  Path getClip(Size size) => MaterialShapes.sunny
      .normalized()
      .toPath()
      .transform(Matrix4.diagonal3Values(size.width, size.height, 1).storage);
  @override
  bool shouldReclip(_Sun old) => false;
}

class _PlaylistPreview extends StatefulWidget {
  const _PlaylistPreview(this.items);
  final List<Json> items;
  @override
  State<_PlaylistPreview> createState() => _PreviewState();
}

class _PreviewState extends State<_PlaylistPreview> {
  int index = 0;
  Json get item => widget.items[index];
  Json get args => {'id': item['id'], 'item': item};
  Future<Json> fetch() async =>
      await library('playlist', {'id': item['id'], 'offset': 0}) as Json;
  late Future<Json> preview = fetch();
  void move(int d) => setState(() {
    index = (index + d) % widget.items.length;
    preview = fetch();
  });
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    return FutureBuilder(
      key: ValueKey(index),
      future: preview,
      builder: (_, snap) {
        final rows = snap.hasData
            ? tracks(snap.data!['tracks'])
            : const <Track>[];
        final remaining = (snap.data?['ids'] as List? ?? const [])
            .skip(100)
            .cast<int>()
            .toList();
        final origin = PlaySource('playlist', item['title'], args);
        void open() => w.go('playlist', item['title'], args);
        return Column(
          children: [
            ShelfTitle(
              '推荐歌单',
              () => w.go('recommended', '推荐歌单'),
              play: rows.isEmpty
                  ? null
                  : () =>
                        w.player.fromSource(origin, rows, remaining: remaining),
              playing: w.player.playing && w.player.owns(origin),
            ),
            const SizedBox(height: 8),
            LayoutBuilder(
              builder: (_, box) {
                final art = Column(
                  children: [
                    SizedBox(
                      height: 188,
                      child: Stack(
                        alignment: Alignment.center,
                        children: [
                          for (final d in [-1, 1])
                            Positioned(
                              left: d < 0 ? 4 : null,
                              right: d > 0 ? 4 : null,
                              child: InkWell(
                                onTap: () => move(d),
                                child: Artwork(
                                  widget.items[(index + d) %
                                      widget.items.length]['cover'],
                                  playlistId:
                                      widget.items[(index + d) %
                                          widget.items.length]['id'],
                                  size: 124,
                                  radius: 18,
                                ),
                              ),
                            ),
                          InkWell(
                            onTap: open,
                            child: Artwork(
                              item['cover'],
                              playlistId: item['id'],
                              size: 184,
                              radius: 22,
                            ),
                          ),
                        ],
                      ),
                    ),
                    Row(
                      children: [
                        IconButton(
                          tooltip: '上一张歌单',
                          onPressed: () => move(-1),
                          icon: const Icon(Icons.chevron_left_rounded),
                        ),
                        Expanded(
                          child: InkWell(
                            onTap: open,
                            child: Text(
                              item['title'],
                              maxLines: 2,
                              textAlign: TextAlign.center,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(
                                fontSize: 16,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          ),
                        ),
                        IconButton(
                          tooltip: '下一张歌单',
                          onPressed: () => move(1),
                          icon: const Icon(Icons.chevron_right_rounded),
                        ),
                      ],
                    ),
                  ],
                );
                final list = snap.hasError
                    ? Notice('无法加载歌单', action: '重试', onTap: () => move(0))
                    : !snap.hasData
                    ? const Busy()
                    : SongPreview(
                        rows,
                        'playlist',
                        item['title'],
                        args: args,
                        limit: 5,
                        remaining: remaining,
                      );
                return box.maxWidth >= 712
                    ? Row(
                        children: [
                          Expanded(flex: 43, child: art),
                          const SizedBox(width: 20),
                          Expanded(flex: 57, child: list),
                        ],
                      )
                    : Column(children: [art, list]);
              },
            ),
          ],
        );
      },
    );
  }
}

class Discovery extends StatefulWidget {
  const Discovery(this.charts, this.retry, {super.key});
  final Future<List<Chart>> charts;
  final VoidCallback retry;
  @override
  State<Discovery> createState() => _DiscoveryState();
}

class _DiscoveryState extends State<Discovery> {
  late Future<List<Track>> songs = library('new', {'region': 0}).then(tracks);
  late Future<Object?> lists = library('discover', {
    'category': '全部',
    'offset': 0,
  });
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    return ListView(
      key: const PageStorageKey('discovery'),
      padding: const EdgeInsets.fromLTRB(26, 24, 26, 38),
      children: [
        const Text(
          '发现',
          style: TextStyle(fontSize: 28, fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 18),
        Charts(
          future: widget.charts,
          retry: widget.retry,
          open: (c) => w.go('playlist', c.title, {'id': c.id}),
        ),
        ShelfTitle('歌单广场', () => w.go('discover', '歌单广场', {'category': '全部'})),
        FutureBuilder(
          future: lists,
          builder: (_, snap) => snap.hasError
              ? Notice(
                  '歌单加载失败',
                  action: '重试',
                  onTap: () => setState(
                    () => lists = library('discover', {
                      'category': '全部',
                      'offset': 0,
                    }),
                  ),
                )
              : !snap.hasData
              ? const Busy()
              : CatalogGrid(
                  items: (snap.data as List).cast<Json>().take(5).toList(),
                  kind: 'playlist',
                ),
        ),
        const SizedBox(height: 18),
        ShelfTitle('推荐新歌', () => w.go('new', '推荐新歌', {'region': 0})),
        FutureBuilder(
          future: songs,
          builder: (_, snap) => snap.hasError
              ? Notice(
                  '新歌加载失败',
                  action: '重试',
                  onTap: () => setState(
                    () => songs = library('new', {'region': 0}).then(tracks),
                  ),
                )
              : !snap.hasData
              ? const Busy()
              : SongPreview(
                  snap.data!,
                  'new',
                  '推荐新歌',
                  args: const {'region': 0},
                  limit: 10,
                ),
        ),
      ],
    );
  }
}
