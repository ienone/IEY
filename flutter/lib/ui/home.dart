import 'dart:math' as math;
import 'dart:ui' show ImageFilter;

import 'package:material_ui/material_ui.dart';

import '../core/browse.dart';
import '../core/catalog.dart';
import '../core/daily.dart';
import '../core/native.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'actions.dart';
import 'art_ink.dart';
import 'design.dart';
import 'library.dart';
import 'login.dart';
import 'moving_label.dart';
import 'playlist_deck.dart';
import 'radio.dart';
import 'shelf.dart';
import 'workspace.dart';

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
    final w = Workspace.of(context);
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
    final p = Workspace.of(context).player;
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
            child: AnimatedScale(
              duration: MediaQuery.disableAnimationsOf(context)
                  ? Duration.zero
                  : const Duration(milliseconds: 180),
              scale: active ? 1 : 0,
              child: ClipPath(
                clipper: ShapeBorderClipper(
                  shape: MaterialShapeBorder(
                    shape: MaterialShapes.cookie7Sided,
                  ),
                ),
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
          child: Artwork(song.cover, size: fullWidth, radius: 0),
        );
        final alpha = ((box.maxWidth - 64) / 44).clamp(0.0, 1.0);
        return Stack(
          fit: StackFit.expand,
          children: [
            image,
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
                  child: image,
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
    final w = Workspace.of(context);
    final guest = w.session.id == null;
    final heading = guest ? '推荐新歌' : '今日推荐';
    final source = PlaySource('daily', heading);
    final pins = w.session.pinned(Prefs.of(context).pins);
    return LayoutBuilder(
      builder: (context, box) {
        final side = box.maxWidth >= 800 ? 32.0 : 18.0;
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
