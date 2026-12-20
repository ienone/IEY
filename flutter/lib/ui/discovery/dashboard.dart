import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../account/login.dart';
import '../design/art_ink.dart';
import '../design/artwork_theme.dart' show artworkSeeds;
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/palette.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../library/actions.dart';
import '../library/track_list.dart';
import '../player/radio.dart';
import '../shell/workspace.dart';
import 'playlist_deck.dart';

class RecentMusic extends StatefulWidget {
  const RecentMusic({super.key, this.radio = false});
  final bool radio;
  @override
  State<RecentMusic> createState() => _RecentMusicState();
}

class _RecentMusicState extends State<RecentMusic> {
  Future<List<Json>>? remote;
  void refresh() {
    final session = Workspace.of(context).session;
    setState(() => remote = session.recent(refresh: true));
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    return FutureBuilder(
      future: remote ??= w.session.recent(),
      builder: (context, snap) {
        final entries = Prefs.of(context).history(snap.data ?? const []);
        final rows = entries.songs;
        final empty = snap.hasError
            ? Notice('无法加载最近播放', action: '重试', onTap: refresh)
            : snap.hasData
            ? const Notice('暂无最近播放')
            : const Busy();
        if (!widget.radio) {
          return TrackList(
            title: '最近播放',
            rows: rows,
            days: entries.days,
            player: w.player,
            refresh: refresh,
            empty: empty,
          );
        }
        final history = Column(
          children: [
            ShelfTitle(
              '最近播放',
              () => w.go('recent', '最近播放'),
              tonal: true,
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
        return LayoutBuilder(
          builder: (_, box) {
            final scale = math.max(
              1.0,
              MediaQuery.textScalerOf(context).scale(14) / 14,
            );
            final sideBySide = box.maxWidth >= 650 * scale && rows.length >= 3;
            final radio = RadioShelf(
              height: sideBySide
                  ? math.max(
                      194.0,
                      math.min(4, rows.length) *
                          (59.5 + math.max(0, scale - 1) * 36),
                    )
                  : 224,
            );
            if (sideBySide) {
              return Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(flex: 43, child: radio),
                  const SizedBox(width: 20),
                  Expanded(flex: 57, child: history),
                ],
              );
            }
            return Column(
              children: [radio, const SizedBox(height: 30), history],
            );
          },
        );
      },
    );
  }
}

class _DailyCard extends StatelessWidget {
  const _DailyCard(this.rows, this.index, this.focus, this.width, this.origin);
  final FocusNode focus;
  final double width;
  final List<Track> rows;
  final int index;
  final PlaySource origin;
  @override
  Widget build(BuildContext context) {
    final p = Workspace.listening(context).player;
    final colors = Theme.of(context).colorScheme;
    final song = rows[index];
    final active = p.currentRow(origin, rows, index);
    final playing = active && p.owns(origin) && p.playing;
    return SongMenuRegion(
      song: song,
      focusNode: focus,
      onTap: () => p.fromSource(origin, rows, at: index),
      child: Stack(
        fit: StackFit.expand,
        children: [
          _HeroCover(song, width),
          Positioned(
            top: 8,
            right: 8,
            child: SpringProgress(
              active: active,
              spring: Springs.expressiveFastSpatial,
              rebound: true,
              builder: (_, t, child) =>
                  Transform.scale(scale: math.max(0, t), child: child),
              child: ClipPath(
                clipper: ShapeBorderClipper(
                  shape: MaterialShapeBorder(
                    shape: MaterialShapes.cookie7Sided,
                  ),
                ),
                child: ColoredBox(
                  color: colors.tertiary,
                  child: SizedBox.square(
                    dimension: 30,
                    child: Icon(
                      playing ? Glyph.pause : Glyph.play,
                      size: 16,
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

// Effects.kt artworkScrim. Keep the actual artwork seed, not its theme's
// primary role, so white captions stay readable on very light photographs.
class _CaptionShade extends StatelessWidget {
  const _CaptionShade(this.url);
  final String? url;

  static double _smooth(double t) => t * t * (3 - 2 * t);
  static LinearGradient gradient(Color tint) => LinearGradient(
    begin: Alignment.topCenter,
    end: Alignment.bottomCenter,
    stops: [for (var i = 0; i <= 32; i++) .26 + .74 * i / 32],
    colors: [
      for (var i = 0; i <= 32; i++)
        tint.withValues(alpha: tint.a * _smooth(i / 32)),
    ],
  );

  @override
  Widget build(BuildContext context) {
    final prefs = Prefs.of(context);
    final preset = prefs.appPalette;
    return FutureBuilder(
      key: ValueKey(url),
      future: artworkSeeds(url),
      builder: (_, snap) {
        final seeds = snap.data;
        final colors =
            (seeds == null || seeds.isEmpty
                    ? [prefs.themeSeed, ?preset?.second, ?preset?.third]
                    : seeds)
                .map(Color.new);
        final light = colors.map((c) => c.computeLuminance()).reduce(math.max);
        final tint = mixColor(
          Colors.black,
          colors.first,
          .14,
        ).withValues(alpha: .69 + .16 * light);
        return DecoratedBox(
          decoration: BoxDecoration(gradient: gradient(tint)),
        );
      },
    );
  }
}

class _HeroCover extends StatelessWidget {
  const _HeroCover(this.song, this.fullWidth);
  final double fullWidth;
  final Track song;
  @override
  Widget build(BuildContext context) => Semantics(
    label: '${song.title}，${song.artist}',
    button: true,
    excludeSemantics: true,
    child: LayoutBuilder(
      builder: (context, box) {
        final short = box.maxHeight < 160;
        final image = OverflowBox(
          minWidth: fullWidth,
          maxWidth: fullWidth,
          child: Artwork(song.cover, size: fullWidth, radius: 0, caption: true),
        );
        final alpha = ((box.maxWidth - 64) / 44).clamp(0.0, 1.0);
        return Stack(
          fit: StackFit.expand,
          children: [
            image,
            _CaptionShade(song.cover),
            if (alpha > 0)
              Positioned(
                left: 16,
                width: math.max(1, fullWidth - 32),
                bottom: 12,
                child: Opacity(
                  opacity: alpha,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      MovingLabel(
                        song.title,
                        hoverOnly: true,
                        maxLines: short ? 1 : 2,
                        style: TextStyle(
                          fontSize: short ? 24 : 32,
                          height: short ? 28 / 24 : 36 / 32,
                          fontWeight: FontWeight.w900,
                          color: Colors.white,
                        ),
                      ),
                      MovingLabel(
                        song.artist,
                        hoverOnly: true,
                        style: Theme.of(context).textTheme.labelMedium
                            ?.copyWith(color: Colors.white),
                      ),
                    ],
                  ),
                ),
              ),
          ],
        );
      },
    ),
  );
}

class Dashboard extends StatefulWidget {
  const Dashboard({
    super.key,
    required this.feed,
    required this.daily,
    required this.retry,
  });
  final DiscoverFeed feed;
  final Future<DailyEdition> daily;
  final VoidCallback retry;
  @override
  State<Dashboard> createState() => _DashboardState();
}

class _DashboardState extends State<Dashboard> {
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final guest = w.session.id == null;
    final heading = guest ? '推荐新歌' : '今日推荐';
    final source = PlaySource('daily', heading);
    final pins = w.session.pinned(Prefs.of(context).pins);
    return LayoutBuilder(
      builder: (context, box) {
        final viewport = MediaQuery.sizeOf(context).width;
        final side = viewport >= 840
            ? 32.0
            : viewport >= 600
            ? 24.0
            : 18.0;
        final top = box.maxHeight < 308 ? 12.0 : 24.0;
        final width = box.maxWidth - side * 2;
        final height = (box.maxHeight - top - 68).clamp(112.0, 216.0);
        final weights = width < 520
            ? [82, 18]
            : width < 800
            ? [38, 38, 24]
            : [38, 38, 14, 10];
        return ListView(
          key: PageStorageKey(('home', w.session.id)),
          padding: EdgeInsets.fromLTRB(
            side,
            top,
            side,
            36 + PageInsets.bottom(context),
          ),
          children: [
            if (w.session.error case final error?)
              Notice(error, action: '重试', onTap: w.session.restore),
            FutureBuilder(
              future: widget.daily,
              builder: (context, snap) {
                final rows = snap.data?.songs ?? const <Track>[];
                return Column(
                  children: [
                    ShelfTitle(
                      heading,
                      () => w.go('daily', guest ? heading : '每日推荐'),
                      prominent: true,
                      trailing: guest
                          ? TextButton(
                              onPressed: () => login(context, w.session),
                              child: Text(width < 400 ? '登录' : '登录看每日推荐'),
                            )
                          : null,
                      play: rows.isEmpty
                          ? null
                          : () => w.player.fromSource(source, rows),
                      playing: w.player.playing && w.player.owns(source),
                    ),
                    const SizedBox(height: 8),
                    SizedBox(
                      height: height,
                      child: snap.hasError
                          ? Notice(
                              '暂时无法加载推荐',
                              action: '重试',
                              onTap: widget.retry,
                            )
                          : !snap.hasData
                          ? const Busy()
                          : rows.isEmpty
                          ? const Notice('今天暂无推荐')
                          : ShelfStrip(
                              key: const PageStorageKey('daily'),
                              weights: weights,
                              length: rows.length,
                              builder: (_, index, node) => _DailyCard(
                                rows,
                                index,
                                node,
                                width * weights.first / 100 - 8,
                                source,
                              ),
                            ),
                    ),
                  ],
                );
              },
            ),
            if (pins.isNotEmpty) ...[
              const SizedBox(height: 18),
              ShelfTitle('已固定', () => w.go('userplaylists', '我的歌单')),
              SizedBox(
                height: math.max(
                  60,
                  MediaQuery.textScalerOf(context).scale(40) + 16,
                ),
                child: ShelfStrip(
                  key: const PageStorageKey('pinned'),
                  itemExtent: 200,
                  length: pins.length,
                  builder: (context, index, node) {
                    final list = pins[index];
                    return Padding(
                      padding: const EdgeInsets.only(right: 8),
                      child: Material(
                        color: Theme.of(context)
                            .colorScheme
                            .surfaceContainerHigh,
                        borderRadius: BorderRadius.circular(16),
                        clipBehavior: Clip.antiAlias,
                        child: ArtInk(
                          artworkUrl: list['cover'],
                          focusNode: node,
                          onTap: () => w.go('playlist', list['title'], {
                            'id': list['id'],
                            'item': list,
                          }),
                          child: Padding(
                            padding: const EdgeInsets.all(8),
                            child: Row(
                              spacing: 10,
                              children: [
                                Artwork(
                                  list['cover'],
                                  playlistId: list['id'],
                                  size: 44,
                                  radius: 8,
                                ),
                                Expanded(
                                  child: MovingLabel(
                                    list['title'],
                                    maxLines: 2,
                                    hoverOnly: true,
                                    style: Theme.of(context)
                                        .textTheme
                                        .titleSmall,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    );
                  },
                ),
              ),
            ],
            const SizedBox(height: 20),
            const RecentMusic(key: ValueKey('historyAndRadio'), radio: true),
            const SizedBox(height: 20),
            Builder(
              builder: (context) => FutureBuilder(
                future: widget.feed.recommended(),
                builder: (_, snap) {
                  if (snap.hasError) {
                    return Notice(
                      '推荐歌单加载失败',
                      action: '重试',
                      onTap: () => setState(
                        () => widget.feed.recommended(refresh: true),
                      ),
                    );
                  }
                  if (!snap.hasData) {
                    return const SizedBox(height: 200, child: Busy());
                  }
                  final items = snap.data!;
                  if (items.isEmpty) return const Notice('暂无推荐歌单');
                  return PlaylistDeck(
                    key: PageStorageKey(('deck', w.session.id)),
                    items: items,
                  );
                },
              ),
            ),
          ],
        );
      },
    );
  }
}
