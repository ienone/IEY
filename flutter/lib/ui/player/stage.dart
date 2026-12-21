import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/preferences.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/theme.dart';
import '../discovery/artist_link.dart';
import '../shell/window_header.dart';
import '../shell/workspace.dart';
import 'lyrics.dart';
import 'player_tools.dart';
import 'seek_bar.dart';
import 'spectrum.dart';

export '../../core/lyrics.dart' show lyricIndex;
export '../settings/playback_options.dart' show qualities;
export 'lyrics.dart' show Lyrics;

/// The terminal layout is independent of the opening fraction. A short,
/// landscape window puts transport beside the sleeve, not below the fold.
class StageLayout {
  StageLayout(BuildContext context, Size size, bool pinned) {
    final prefs = Prefs.of(context);
    final w = size.width, h = size.height;
    final scale = MediaQuery.textScalerOf(context).scale(16) / 16;
    landscape = w >= 600 && h <= 540 && w >= h * 1.35;
    short = h < 660;
    final tools = prefs.get('showTools') != false;
    credits = tools && prefs.get('credits') != false;
    split =
        !pinned &&
        !landscape &&
        w >= 780 &&
        (prefs.get('side') != false || !tools);
    canFocus = !split && !pinned;
    spectrum =
        prefs.get('spectrum') == true &&
        !MediaQuery.disableAnimationsOf(context);
    final stageWidth = landscape
        ? math.min(w - 48, 1000.0)
        : split
        ? math.min(w, 1240.0)
        : w;
    final lane = landscape
        ? (stageWidth - 28) * .45
        : split
        ? (stageWidth - 64) / 2
        : w;
    final margin = split ? 40.0 : 64.0;
    final gap = short ? 6.0 : 16.0;
    titleLines = scale > 1.25 ? 3 : 2;
    final font = landscape || scale > 1.25 ? 24.0 : 32.0;
    titleSize = font;
    final player = Workspace.listening(context).player;
    final song = player.track;
    final title = song?.title ?? '';
    final titleWidth = landscape
        ? math.min(stageWidth - lane - 28, 452.0)
        : math.min(lane - 40, 380.0);
    final measure = TextPainter(
      text: TextSpan(
        text: title,
        style: Theme.of(context).textTheme.headlineLarge?.copyWith(
          fontSize: font,
          fontWeight: player.playing ? FontWeight.w700 : FontWeight.w500,
          height: 1.25,
        ),
      ),
      textDirection: Directionality.of(context),
      maxLines: titleLines,
      textScaler: MediaQuery.textScalerOf(context),
    )..layout(maxWidth: math.max(1, titleWidth - 20));
    final titleHeight = math.max(48.0, measure.height.ceilToDouble() + 4);
    measure.dispose();
    final controlHeight =
        titleHeight +
        (credits ? math.max(48.0, 40 * scale) : 0) +
        (spectrum ? 26 : 0) +
        48 +
        16 * scale +
        (short ? 4 : 18) +
        80;
    final artSize = landscape
        ? math.min(414.0, math.min(lane, h - 84))
        : [
            lane - 48,
            h * .46,
            math.max(64.0, h - controlHeight - gap - 2 * margin),
            split ? 472.0 : 414.0,
          ].reduce(math.min);
    final width = landscape
        ? titleWidth
        : math.min(lane - 40, math.max(380.0, artSize));
    final free = w - width - lane;
    final inset = split ? (free - math.min(free / 3, 160.0)) / 2 : 0.0;
    final left = split
        ? inset + (width - artSize) / 2
        : (w - stageWidth + lane - artSize) / 2;
    final top = landscape
        ? (h - artSize) / 2
        : math.max(margin, (h - artSize - controlHeight - gap) / 2);
    art = Rect.fromLTWH(left, top, artSize, artSize);
    final lyricMargin = math.max(64.0, math.min(h * .075, 96.0));
    lyrics = split
        ? Rect.fromLTWH(
            w - inset - lane,
            lyricMargin,
            lane,
            h - lyricMargin * 2,
          )
        : art;
    final controlsX = landscape
        ? (w - stageWidth) / 2 +
              lane +
              28 +
              (stageWidth - lane - 28 - width) / 2
        : art.center.dx - width / 2;
    final controlsY = landscape
        ? math.max(64.0, (h - controlHeight) / 2)
        : art.bottom + gap;
    final room = math.min(controlHeight, h - controlsY - 12);
    controls = Rect.fromLTWH(controlsX, controlsY, width, room);
    play = Rect.fromCenter(
      center: Offset(controls.center.dx, controls.bottom - 40),
      width: 80,
      height: 80,
    );
    maxTools = split ? w / 2 : w - 120;
  }
  late final bool split, landscape, canFocus, credits, spectrum, short;
  late final double maxTools, titleSize;
  late final int titleLines;
  late final Rect art, controls, lyrics, play;
}

class Stage extends StatelessWidget {
  const Stage({
    super.key,
    required this.layout,
    required this.focusLyrics,
    required this.transport,
    required this.onCover,
    required this.close,
  });
  final StageLayout layout;
  final bool focusLyrics;
  final Widget transport;
  final VoidCallback onCover, close;
  @override
  Widget build(BuildContext context) {
    final player = Workspace.listening(context).player;
    final track = player.track!;
    final compact = !layout.split;
    return Stack(
      children: [
        Positioned(
          top: 0,
          left: 0,
          right: 0,
          height: WindowHeader.height,
          child: WindowHeader(
            platform: Prefs.of(context).platform,
            back: close,
          ),
        ),
        Positioned.fromRect(
          rect: layout.controls,
          child: _Controls(layout, track, transport),
        ),
        if (layout.split || layout.canFocus)
          Positioned.fromRect(
            rect: layout.lyrics,
            child: SpringProgress(
              active: layout.split || focusLyrics,
              builder: (context, t, child) => t == 0
                  ? const SizedBox.shrink()
                  : IgnorePointer(
                      ignoring: !layout.split && !focusLyrics,
                      child: Opacity(opacity: t, child: child),
                    ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (compact)
                    QuietIconButton(
                      tooltip: '显示封面',
                      onPressed: onCover,
                      icon: const Icon(Glyph.cover),
                    ),
                  Expanded(
                    child: Lyrics(
                      key: ObjectKey(track),
                      track: track,
                      player: player,
                      compact: compact,
                    ),
                  ),
                ],
              ),
            ),
          ),
        Positioned(
          top: 6,
          right: 16,
          child: PlayerTools(width: layout.maxTools, close: close),
        ),
      ],
    );
  }
}

class _Controls extends StatelessWidget {
  const _Controls(this.layout, this.song, this.transport);
  final Widget transport;
  final StageLayout layout;
  final Track song;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final player = w.player;
    final theme = Theme.of(context);
    Widget credit(String text, int? id, bool artist) => Flexible(
      child: Tooltip(
        message: id == null
            ? text
            : artist
            ? '查看歌手'
            : '查看专辑',
        child: IeyInk(
          region: InkRegion.inline,
          onTap: id == null
              ? null
              : artist
              ? () => openArtist(context, song)
              : () => w.go('album', text, {'id': id}),
          child: ConstrainedBox(
            constraints: const BoxConstraints(minWidth: 32),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              spacing: 6,
              children: [
                if (artist && id != null)
                  ArtistPortrait(w.session.music.portrait(id))
                else if (!artist && song.cover != null)
                  Artwork(song.cover, size: 26, radius: 5, decodePixels: 96)
                else
                  Icon(artist ? Glyph.profile : Glyph.cover, size: 16),
                Flexible(
                  child: MovingLabel(
                    text,
                    hoverOnly: true,
                    maxLines: 2,
                    style: theme.textTheme.bodyMedium?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
    final details = Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        if (layout.spectrum)
          SizedBox(
            height: 26,
            child: player.playing
                ? LiveSpectrum(sample: player.spectrum)
                : null,
          ),
        Tooltip(
          message: '歌曲详情',
          child: IeyInk(
            onTap: () => w.go('details', song.title, {'song': song}),
            borderRadius: BorderRadius.circular(16),
            child: ConstrainedBox(
              constraints: const BoxConstraints(minWidth: 48, minHeight: 48),
              child: Center(
                widthFactor: 1,
                heightFactor: 1,
                child: Padding(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 10,
                    vertical: 2,
                  ),
                  child: MovingLabel(
                    song.title,
                    textAlign: TextAlign.center,
                    maxLines: layout.titleLines,
                    style: theme.textTheme.headlineLarge?.copyWith(
                      fontSize: layout.titleSize,
                      height: 1.25,
                      fontWeight: player.playing
                          ? FontWeight.w700
                          : FontWeight.w500,
                      color: player.playing
                          ? theme.colorScheme.primary
                          : theme.colorScheme.onSurface,
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
        if (layout.credits)
          ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 48),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              spacing: 8,
              children: [
                if (song.artist.isNotEmpty)
                  credit(song.artist, song.artistId, true),
                if (song.album.isNotEmpty)
                  credit(song.album, song.albumId, false),
              ],
            ),
          ),
        if (player.error != null)
          Text(
            player.error!,
            style: TextStyle(color: theme.colorScheme.error),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
        SizedBox(height: layout.short ? 2 : 10),
        PlaybackSeekBar(
          key: ValueKey(player.selection),
          expanded: true,
          clock: player.clock,
          playing: player.playing,
          onSeek: player.canScrub ? player.seek : null,
        ),
      ],
    );
    return Column(
      children: [
        Expanded(
          child: Center(
            child: SingleChildScrollView(primary: false, child: details),
          ),
        ),
        SizedBox(height: layout.short ? 2 : 8),
        SizedBox(height: 80, child: transport),
      ],
    );
  }
}
