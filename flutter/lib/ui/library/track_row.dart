import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/artwork_theme.dart' show TrackTone;
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';
import 'actions.dart';
import 'song_cover.dart';

/// These layouts share track actions and differ in which metadata they show.
enum RowStyle { track, preview, sample, album, artist }

class TrackRow extends StatefulWidget {
  const TrackRow(
    this.rows,
    this.index,
    this.origin, {
    super.key,
    this.style = RowStyle.track,
    this.last,
    this.onChoose,
    this.refresh,
    this.ordinal,
    this.plays,
    this.subtitle,
    this.reason,
    this.headline,
    this.label,
    this.fallbackCover,
    this.wideAt = 840,
    this.titleFlex = 49,
    this.first,
  });
  final List<Track> rows;
  final int index;
  final int? ordinal, plays;
  final PlaySource origin;
  final RowStyle style;
  final bool? first, last;
  final int titleFlex;
  final String? subtitle, reason, label, fallbackCover;
  final double wideAt;
  final Widget Function(Widget title)? headline;
  final VoidCallback? onChoose, refresh;

  @override
  State<TrackRow> createState() => _RowState();
}

class _RowState extends State<TrackRow> {
  final menu = GlobalKey<SongActionState>();
  final clicks = MouseClickSequence();
  bool hover = false, focus = false, menuOpen = false;
  void actions() => menu.currentState?.open();

  @override
  Widget build(BuildContext context) {
    final p = Workspace.listening(context).player;
    final i = widget.index, rows = widget.rows, source = widget.origin;
    final song = rows[i], current = p.currentRow(source, rows, i);
    final playing = current && p.playing;
    final theme = Theme.of(context), c = theme.colorScheme;
    final scale = bodyTextScale(context);
    final screen = MediaQuery.sizeOf(context).width;
    final rowHeight = screen < 600
        ? 64.0
        : screen < 840
        ? 58.0
        : 56.0;
    final album = widget.style == RowStyle.album;
    final artist = widget.style == RowStyle.artist;
    final ranking = widget.plays != null;
    final sample = widget.style == RowStyle.sample;
    final preview = widget.style == RowStyle.preview || sample || ranking;
    final segmented = widget.style == RowStyle.track && !ranking;
    final detail = artist || album;
    final last = widget.last ?? i == rows.length - 1;
    final endRadius = album || ranking ? 20.0 : 16.0;
    final shape = artist
        ? BorderRadius.circular(14)
        : preview && !ranking
        ? BorderRadius.circular(sample ? 10 : 12)
        : BorderRadius.vertical(
            top: Radius.circular((widget.first ?? i == 0) ? endRadius : 4),
            bottom: Radius.circular(last ? endRadius : 4),
          );
    final useTrackTheme = current && Prefs.of(context).ambient != AmbientMode.off;
    return TrackTone(
      menuOpen || useTrackTheme ? song.cover ?? widget.fallbackCover : null,
      builder: (coverTheme, accent) {
        final palette = useTrackTheme ? coverTheme : c;
        final surface = palette.surfaceContainer;
        final base = current
            ? selectionSurface(surface, palette.primary)
            : artist || preview && !ranking
            ? Colors.transparent
            : c.surfaceContainer;
        final minor = theme.textTheme.bodySmall?.copyWith(
          color: c.onSurfaceVariant,
        );
        final title = theme.textTheme.titleMedium?.copyWith(
          fontWeight: current ? FontWeight.w700 : FontWeight.w500,
          color: current ? palette.primary : c.onSurface,
        );
        final imageSize = album
            ? 42.0
            : artist
            ? 52.0
            : 40.0;
        final cue = (hover || focus) && segmented && !menuOpen;
        return SongMenuKeys(
          open: actions,
          child: Semantics(
            selected: current,
            child: Padding(
              padding: EdgeInsets.only(bottom: preview && !ranking ? 0 : 2),
              child: Material(
                color: menuOpen && segmented
                    ? mixColor(base, accent, current ? .15 : .26)
                    : base,
                animationDuration:
                    !segmented || MediaQuery.disableAnimationsOf(context)
                    ? Duration.zero
                    : MotionCurve.fastEffects.duration,
                borderRadius: shape,
                clipBehavior: Clip.antiAlias,
                child: IeyInk(
                  artwork: true,
                  segmented: segmented,
                  mouseClicks: clicks,
                  borderRadius: shape,
                  accent: menuOpen || useTrackTheme ? accent : null,
                  artworkUrl: song.cover ?? widget.fallbackCover,
                  onHover: (value) => setState(() => hover = value),
                  onFocusChange: (value) {
                    if (mounted) setState(() => focus = value);
                  },
                  onTap:
                      widget.onChoose ??
                      () => p.fromSource(source, rows, at: i),
                  onLongPress: actions,
                  onSecondaryTapUp: (e) =>
                      menu.currentState?.open(e.globalPosition),
                  child: LayoutBuilder(
                    builder: (context, box) {
                      final compact =
                          screen < 600 ||
                          box.maxWidth <
                              (artist ? 398 : 370) * scale.clamp(1.0, 1.3);
                      final wide =
                          segmented &&
                          box.maxWidth >= widget.wideAt * scale.clamp(1, 2);
                      final ranked =
                          ranking ||
                          !compact &&
                              (artist || album || widget.ordinal != null);
                      final stackTime =
                          segmented && !compact && !wide && scale > 1.25;
                      final subtitle = widget.subtitle ?? song.artist;
                      final duration = Text(
                        timeLabel(song.duration),
                        style: minor?.copyWith(
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                        textAlign: TextAlign.end,
                      );
                      final name = MovingLabel(
                        song.title,
                        hoverOnly: !current,
                        style: title,
                        maxLines: sample
                            ? 2
                            : (compact && !preview || stackTime)
                            ? (scale >= 1.65 ? 4 : 2)
                            : 1,
                      );
                      final gap = preview
                          ? 8.0
                          : compact
                          ? 8.0
                          : album
                          ? 14.0
                          : artist
                          ? 10.0
                          : 12.0;
                      final vertical = preview
                          ? 4.0
                          : detail || scale > 1.05
                          ? 6.0
                          : 0.0;
                      final inset = compact && scale > 1.2 ? 4.0 : 10.0;
                      return Container(
                        constraints: BoxConstraints(
                          minHeight: artist
                              ? 72
                              : (preview || album ? 56 : rowHeight),
                        ),
                        padding: EdgeInsets.fromLTRB(
                          detail && !compact
                              ? gap
                              : segmented
                              ? inset
                              : 10,
                          vertical,
                          segmented
                              ? inset
                              : compact || preview
                              ? 4
                              : gap,
                          vertical,
                        ),
                        child: Row(
                          spacing: gap,
                          children: [
                            Row(
                              spacing: album || artist ? gap : 8,
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                if (ranked)
                                  SizedBox(
                                    width: album
                                        ? 24
                                        : artist
                                        ? 20
                                        : 23,
                                    child: artist && current
                                        ? Center(
                                            child: TrackSignal(
                                              playing: playing,
                                            ),
                                          )
                                        : album && playing
                                        ? Icon(
                                            Glyph.stats,
                                            size: 18,
                                            color: palette.primary,
                                          )
                                        : Text(
                                            '${widget.ordinal ?? i + 1}',
                                            textAlign: TextAlign.center,
                                            style:
                                                (segmented
                                                        ? theme
                                                              .textTheme
                                                              .labelMedium
                                                        : theme
                                                              .textTheme
                                                              .labelLarge)
                                                    ?.copyWith(
                                                      color: current && !ranking
                                                          ? palette.primary
                                                          : c.onSurfaceVariant,
                                                    ),
                                          ),
                                  ),
                                SongCover(
                                  song.cover ?? widget.fallbackCover,
                                  size: compact && artist ? 44 : imageSize,
                                  current: current,
                                  playing: playing,
                                  pauseOnTap: p.owns(source),
                                  preview: preview || artist || album
                                      ? null
                                      : cue,
                                  signal:
                                      !preview &&
                                      (!ranked || !album && !artist),
                                ),
                              ],
                            ),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  if (wide && widget.headline != null)
                                    widget.headline!(name)
                                  else if (wide)
                                    Row(
                                      spacing: 12,
                                      children: [
                                        Expanded(
                                          flex: widget.titleFlex,
                                          child: name,
                                        ),
                                        Expanded(
                                          flex: 100 - widget.titleFlex,
                                          child: MovingLabel(
                                            subtitle,
                                            style: minor,
                                            hoverOnly: true,
                                          ),
                                        ),
                                      ],
                                    )
                                  else ...[
                                    name,
                                    if ((widget.plays ?? 0) > 0)
                                      Row(
                                        spacing: 8,
                                        children: [
                                          Flexible(
                                            child: MovingLabel(
                                              subtitle,
                                              hoverOnly: true,
                                              style: minor,
                                            ),
                                          ),
                                          Text(
                                            '${widget.plays} 次',
                                            style: minor,
                                          ),
                                        ],
                                      )
                                    else if (subtitle.isNotEmpty)
                                      MovingLabel(
                                        subtitle,
                                        hoverOnly: true,
                                        style: minor,
                                      ),
                                    if (stackTime) duration,
                                  ],
                                  if (widget.reason case final String reason)
                                    Text(
                                      reason,
                                      maxLines: 2,
                                      overflow: TextOverflow.ellipsis,
                                      style: theme.textTheme.labelMedium
                                          ?.copyWith(color: c.tertiary),
                                    ),
                                ],
                              ),
                            ),
                            if (widget.label case final String label)
                              Text(label, style: minor),
                            if ((widget.style == RowStyle.preview ||
                                    !preview && !compact && !stackTime) &&
                                song.duration > 0)
                              if (segmented)
                                ConstrainedBox(
                                  constraints: BoxConstraints(
                                    minWidth: wide ? 56 : 38,
                                  ),
                                  child: duration,
                                )
                              else
                                duration,
                            Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                if (song.id != null)
                                  Heart(song, withCount: true)
                                else if (p.roomSelect == null && !current)
                                  QuietIconButton(
                                    tooltip: '下一首播放',
                                    onPressed: () =>
                                        p.enqueue(song, next: true),
                                    icon: const Icon(
                                      Icons.playlist_play_rounded,
                                    ),
                                  )
                                else
                                  const SizedBox(width: 48),
                                SizedBox.square(
                                  dimension: 48,
                                  child: SongActions(
                                    song: song,
                                    onOpen: (v) {
                                      if (mounted) setState(() => menuOpen = v);
                                    },
                                    refresh: widget.refresh,
                                    key: menu,
                                  ),
                                ),
                              ],
                            ),
                          ],
                        ),
                      );
                    },
                  ),
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}
