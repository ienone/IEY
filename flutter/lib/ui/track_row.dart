import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/player.dart';
import 'actions.dart';
import 'design.dart';
import 'moving_label.dart';
import 'workspace.dart';

/// Shared by CMP's TrackRow, CompactTrackRow and album / artist DetailTrack.
enum RowStyle { track, preview, album, artist }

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
  final menu = GlobalKey<PopupMenuButtonState<String>>();
  bool hover = false, focus = false;
  void actions() => menu.currentState?.showButtonMenu();

  @override
  Widget build(BuildContext context) {
    final p = Workspace.of(context).player;
    final i = widget.index, rows = widget.rows, source = widget.origin;
    final song = rows[i], current = p.currentRow(source, rows, i);
    final playing = current && p.playing;
    final theme = Theme.of(context), c = theme.colorScheme;
    final scale = MediaQuery.textScalerOf(context).scale(14) / 14;
    final album = widget.style == RowStyle.album;
    final artist = widget.style == RowStyle.artist;
    final ranking = widget.plays != null;
    final preview = widget.style == RowStyle.preview || ranking;
    final last = widget.last ?? i == rows.length - 1;
    final shape = artist
        ? BorderRadius.circular(14)
        : preview && !ranking
        ? BorderRadius.circular(4)
        : BorderRadius.vertical(
            top: Radius.circular((widget.first ?? i == 0) ? 20 : 4),
            bottom: Radius.circular(last ? 20 : 4),
          );
    final minor = theme.textTheme.bodySmall?.copyWith(
      color: c.onSurfaceVariant,
    );
    final title = theme.textTheme.titleMedium?.copyWith(
      fontWeight: FontWeight.w600,
      color: current ? c.onSecondaryContainer : c.onSurface,
    );
    final imageSize = album
        ? 42.0
        : artist
        ? 52.0
        : 40.0;
    final cue = (hover || focus) && !preview;
    return Semantics(
      selected: current,
      child: Padding(
        padding: const EdgeInsets.only(bottom: 2),
        child: Material(
          color: current
              ? c.secondaryContainer
              : artist
              ? Colors.transparent
              : c.surfaceContainer,
          borderRadius: shape,
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            onHover: (value) => setState(() => hover = value),
            onFocusChange: (value) {
              if (mounted) setState(() => focus = value);
            },
            onTap: widget.onChoose ?? () => p.fromSource(source, rows, at: i),
            onLongPress: actions,
            onSecondaryTap: actions,
            child: LayoutBuilder(
              builder: (context, box) {
                final compact = box.maxWidth < (artist ? 438 * scale : 550);
                final wide =
                    !ranking &&
                    widget.style == RowStyle.track &&
                    box.maxWidth >= widget.wideAt * scale.clamp(1, 2);
                final ranked =
                    ranking ||
                    !compact && (artist || album || widget.ordinal != null);
                final stackTime = !ranking && !compact && !wide && scale > 1.25;
                final subtitle = widget.subtitle ?? song.artist;
                final duration = Text(
                  timeLabel(song.duration),
                  style: theme.textTheme.labelLarge?.copyWith(
                    color: c.onSurfaceVariant,
                  ),
                  textAlign: TextAlign.end,
                );
                final name = MovingLabel(
                  song.title,
                  hoverOnly: true,
                  style: title,
                  maxLines: (compact && !preview || stackTime)
                      ? (scale >= 1.65 ? 4 : 2)
                      : 1,
                );
                return Container(
                  constraints: BoxConstraints(
                    minHeight: artist
                        ? 72
                        : album || preview
                        ? 56
                        : 64,
                  ),
                  padding: EdgeInsets.fromLTRB(10, 6, compact ? 4 : 10, 6),
                  child: Row(
                    spacing: compact ? 8 : 12,
                    children: [
                      if (ranked)
                        SizedBox(
                          width: 28,
                          child: (artist && current || album && playing)
                              ? Icon(
                                  Icons.equalizer_rounded,
                                  size: 18,
                                  color: c.primary,
                                )
                              : Text(
                                  '${widget.ordinal ?? i + 1}',
                                  style: minor,
                                  textAlign: TextAlign.center,
                                ),
                        ),
                      Stack(
                        alignment: Alignment.center,
                        children: [
                          Artwork(
                            song.cover ?? widget.fallbackCover,
                            size: compact && artist ? 44 : imageSize,
                            radius: 10,
                          ),
                          if (cue)
                            Container(
                              width: compact && artist ? 44 : imageSize,
                              height: compact && artist ? 44 : imageSize,
                              alignment: Alignment.center,
                              decoration: BoxDecoration(
                                color: Colors.black45,
                                borderRadius: BorderRadius.circular(10),
                              ),
                              child: Icon(
                                playing && p.owns(source)
                                    ? Icons.pause_rounded
                                    : Icons.play_arrow_rounded,
                                color: Colors.white,
                                size: 24,
                              ),
                            )
                          else if (current && (!ranked || !album && !artist))
                            Positioned(
                              right: 0,
                              bottom: 0,
                              child: CircleAvatar(
                                radius: 10,
                                backgroundColor: c.primary,
                                child: Icon(
                                  playing
                                      ? Icons.equalizer_rounded
                                      : Icons.pause_rounded,
                                  size: 14,
                                  color: c.onPrimary,
                                ),
                              ),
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
                                  Expanded(flex: widget.titleFlex, child: name),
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
                                    Text('${widget.plays} 次', style: minor),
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
                                style: theme.textTheme.labelMedium?.copyWith(
                                  color: c.tertiary,
                                ),
                              ),
                          ],
                        ),
                      ),
                      if (widget.label case final String label)
                        Text(label, style: minor),
                      if (!ranking &&
                          (!compact || preview && box.maxWidth > 370) &&
                          !stackTime &&
                          song.duration > 0)
                        SizedBox(
                          width: (wide ? 56 : 42) * scale,
                          child: duration,
                        ),
                      if (song.id != null)
                        Heart(song, withCount: box.maxWidth >= 390),
                      SongActions(
                        song: song,
                        index: i,
                        refresh: widget.refresh,
                        menuKey: menu,
                      ),
                    ],
                  ),
                );
              },
            ),
          ),
        ),
      ),
    );
  }
}
