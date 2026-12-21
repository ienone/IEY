import 'dart:math' as math;

import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/player.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../player/transport.dart';
import '../shell/workspace.dart';
import 'track_tools.dart';

class FavoriteCoverState {
  int? cover;
}

class FavoritesShelf extends StatefulWidget {
  const FavoritesShelf(this.visit, this.stacked, {super.key});
  final FavoriteCoverState visit;
  final bool stacked;
  @override
  State<FavoritesShelf> createState() => _FavoriteState();
}

class _FavoriteState extends State<FavoritesShelf> {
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
    final scale = layoutTextScale(context);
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
      child: IeyInk(
        artwork: true,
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
  final FavoriteCoverState visit;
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
