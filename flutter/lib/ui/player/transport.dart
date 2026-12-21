import 'dart:math' as math;

import 'package:flutter/foundation.dart' show ValueListenable;
import 'package:material_ui/material_ui.dart';

import '../../core/player.dart';
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/slider_feedback.dart';
import '../design/theme.dart';
import '../discovery/artist_link.dart';
import '../library/actions.dart';
import '../shell/workspace.dart';
import 'seek_bar.dart';

// The same slot is occupied by the travelling button throughout the gesture.
class PlayerBar extends StatelessWidget {
  const PlayerBar({super.key, required this.player, required this.roomy});
  final Player player;
  final bool roomy;

  // Width to the right of the play key, including the padding and gaps.
  static double afterPlay(bool roomy) => 12 + (roomy ? 4 * 56.0 : 3 * 50.0);

  @override
  Widget build(BuildContext context) {
    final song = player.track!;
    final w = Workspace.listening(context);
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final title = Padding(
      padding: const EdgeInsets.only(left: 8),
      child: MovingLabel(
        song.title,
        style: theme.textTheme.titleMedium?.copyWith(
          fontWeight: roomy ? FontWeight.w600 : null,
        ),
      ),
    );
    final artist = IeyInk(
      onTap: song.artists.isEmpty ? null : () => openArtist(context, song),
      borderRadius: BorderRadius.circular(24),
      child: ConstrainedBox(
        constraints: const BoxConstraints(minWidth: 48, minHeight: 32),
        child: Align(
          widthFactor: 1,
          heightFactor: 1,
          alignment: Alignment.centerLeft,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 9),
            child: MovingLabel(
              player.error ??
                  (player.trial ? '试听  ${song.artist}' : song.artist),
              style: theme.textTheme.bodySmall?.copyWith(
                color: player.error != null ? colors.error : colors.primary,
              ),
            ),
          ),
        ),
      ),
    );
    final like = song.id != null ? Heart(song, player: true) : null;
    final labels = Column(
      mainAxisAlignment: MainAxisAlignment.center,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [title, artist],
    );
    // Measure both timestamps and the like button first. The remaining
    // width goes to the labels and wave in a 1 to 1.15 ratio.
    final progress = PlaybackSeekBar(
      key: ValueKey(player.selection),
      clock: player.clock,
      playing: player.playing,
      showTimes: roomy,
      onSeek: player.canScrub ? player.seek : null,
      inlineLayout: roomy
          ? (elapsed, wave, total) => Row(
              spacing: 8,
              children: [
                Expanded(flex: 20, child: labels),
                ?like,
                elapsed,
                Expanded(flex: 23, child: wave),
                total,
              ],
            )
          : null,
    );
    Widget slot(Widget child) =>
        SizedBox.square(dimension: 48, child: Center(child: child));
    return Padding(
      padding: const EdgeInsets.only(left: 83, right: 12),
      child: Row(
        spacing: roomy ? 8 : 2,
        children: [
          Expanded(
            child: roomy
                ? progress
                : Padding(
                    padding: const EdgeInsets.only(right: 6),
                    child: Column(
                      mainAxisAlignment: MainAxisAlignment.center,
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        title,
                        SizedBox(
                          height: 32,
                          child: LayoutBuilder(
                            builder: (context, box) => Row(
                              spacing: 6,
                              children: [
                                ConstrainedBox(
                                  constraints: BoxConstraints(
                                    maxWidth: box.maxWidth * .42,
                                  ),
                                  child: artist,
                                ),
                                Expanded(child: progress),
                              ],
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
          ),
          if (roomy)
            slot(
              QuietIconButton(
                tooltip: '上一首',
                onPressed: player.roomSelect != null
                    ? null
                    : () => player.step(-1),
                icon: const Icon(Glyph.previous),
              ),
            ),
          const SizedBox.square(dimension: 48),
          slot(
            QuietIconButton(
              tooltip: player.roomSelect == null ? '下一首' : '请求切歌',
              onPressed: () => player.step(1),
              icon: const Icon(Glyph.next),
            ),
          ),
          slot(VolumeButton(player)),
          if (roomy)
            slot(
              QuietIconButton(
                tooltip: '待播队列',
                onPressed: w.queue,
                icon: const Icon(Glyph.queue),
              ),
            ),
          slot(
            SongActions(
              song: song,
              origin: roomy ? SongMenuOrigin.dock : SongMenuOrigin.narrowDock,
            ),
          ),
        ],
      ),
    );
  }
}

class VolumeButton extends StatelessWidget {
  const VolumeButton(this.player, {super.key});
  final Player player;
  @override
  Widget build(BuildContext context) => IeyMenuAnchor(
    builder: (context, controller, child) => QuietIconButton(
      tooltip: '音量',
      icon: Icon(player.volume == 0 ? Glyph.muted : Glyph.volume),
      onPressed: controller.isOpen ? controller.close : controller.open,
    ),
    menuChildren: [VolumeMenu(player)],
  );
}

class PlaybackToggle extends StatefulWidget {
  const PlaybackToggle({
    super.key,
    required this.playing,
    required this.toggle,
    this.busy = false,
    this.retry = false,
    this.radio = false,
    this.sectionSize,
    this.tonal = false,
    this.clock,
    this.label,
  });
  final bool playing, busy, retry, radio, tonal;
  final double? sectionSize;
  final String? label;
  final VoidCallback? toggle;
  final ValueListenable<Clock>? clock;

  @override
  State<PlaybackToggle> createState() => _PlaybackToggleState();
}

class _PlaybackToggleState extends State<PlaybackToggle>
    with SingleTickerProviderStateMixin {
  // One cycle of sin(0.3 * elapsedSeconds). The queue shows progress on
  // a stationary outline and needs no decorative frames.
  late final phase = AnimationController(
    vsync: this,
    duration: const Duration(microseconds: 20943951),
  );
  bool reduced = false, pressed = false;
  void sync() {
    final active =
        widget.playing &&
        !widget.radio &&
        !reduced &&
        widget.clock == null &&
        widget.sectionSize == null;
    if (active && !phase.isAnimating) phase.repeat();
    if (!active && phase.isAnimating) phase.stop();
    if (reduced) phase.value = 0;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    sync();
  }

  @override
  void didUpdateWidget(PlaybackToggle old) {
    super.didUpdateWidget(old);
    if (widget.toggle == null || widget.busy) pressed = false;
    sync();
  }

  @override
  void dispose() {
    phase.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final radio = widget.radio, playing = widget.playing;
    final size = widget.sectionSize ?? (radio ? 72.0 : 48.0);
    final label =
        widget.label ??
        (radio
            ? (playing ? '暂停私人 FM' : '播放私人 FM')
            : widget.retry
            ? '重新播放'
            : playing
            ? '暂停'
            : '播放');
    final enabled = !widget.busy && widget.toggle != null;
    final icon = widget.busy
        ? const SizedBox.square(dimension: 24, child: Busy())
        : Icon(playing ? Glyph.pause : Glyph.play, size: size * .42);
    final start = MaterialShapeBorder(
      shape: radio ? MaterialShapes.cookie12Sided : MaterialShapes.square,
    );
    final end = MaterialShapeBorder(
      shape: radio ? MaterialShapes.softBurst : MaterialShapes.cookie12Sided,
    );
    return SpringProgress(
      active: pressed,
      spring: Springs.expressiveFastSpatial,
      rebound: true,
      builder: (context, t, child) => Transform.scale(
        scale: 1 - .05 * t,
        transformHitTests: false,
        child: child,
      ),
      child: RepaintBoundary(
        child: SpringProgress(
          active: playing,
          spring: widget.clock == null && !radio && widget.sectionSize == null
              ? Springs.expressiveDefaultSpatial
              : Springs.expressiveFastSpatial,
          builder: (context, t, _) {
            final shape = OutlinedBorder.lerp(start, end, t)!;
            final mix = radio ? t : 0.0;
            final fill = widget.tonal
                ? colors.surfaceContainerHigh
                : mixColor(colors.primary, colors.tertiary, mix);
            final ink = widget.tonal
                ? colors.onSurfaceVariant
                : mixColor(colors.onPrimary, colors.onTertiary, mix);
            double angle() =>
                math.sin(2 * math.pi * phase.value) * math.pi / 20 * t;
            return AnimatedBuilder(
              animation: phase,
              builder: (context, child) =>
                  Transform.rotate(angle: angle(), child: child),
              child: CustomPaint(
                foregroundPainter: widget.clock == null
                    ? null
                    : _KeyProgress(widget.clock!, shape, colors.onPrimary),
                child: Tooltip(
                  message: label,
                  child: Semantics(
                    button: true,
                    enabled: enabled,
                    child: IeyInk(
                      accent: colors.onSurface,
                      customBorder: shape,
                      onHighlightChanged: (value) {
                        if (pressed != value) setState(() => pressed = value);
                      },
                      onTap: enabled ? widget.toggle : null,
                      child: Container(
                        width: size,
                        height: size,
                        alignment: Alignment.center,
                        decoration: ShapeDecoration(shape: shape, color: fill),
                        child: AnimatedBuilder(
                          animation: phase,
                          builder: (context, child) =>
                              Transform.rotate(angle: -angle(), child: child),
                          child: IconTheme.merge(
                            data: IconThemeData(color: ink),
                            child: icon,
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            );
          },
        ),
      ),
    );
  }
}

class _KeyProgress extends CustomPainter {
  _KeyProgress(this.clock, this.shape, this.ink) : super(repaint: clock);
  final ValueListenable<Clock> clock;
  final OutlinedBorder shape;
  final Color ink;
  @override
  void paint(Canvas canvas, Size size) {
    final time = clock.value;
    if (time.duration <= 0) return;
    final path = shape.getOuterPath((Offset.zero & size).deflate(3));
    final stroke = Paint()
      ..style = PaintingStyle.stroke
      ..strokeCap = StrokeCap.round
      ..strokeWidth = 2
      ..color = ink.withValues(alpha: .23);
    canvas.drawPath(path, stroke);
    final portion = (time.position / time.duration).clamp(0.0, 1.0);
    if (portion == 0) return;
    final edge = path.computeMetrics(forceClosed: true).first;
    canvas.drawPath(
      edge.extractPath(0, edge.length * portion),
      stroke..color = ink,
    );
  }

  @override
  bool shouldRepaint(_KeyProgress old) =>
      old.clock != clock || old.shape != shape || old.ink != ink;
}

class VolumeMenu extends StatefulWidget {
  const VolumeMenu(this.player, {super.key});
  static const width = 228.0;
  final Player player;
  @override
  State<VolumeMenu> createState() => _VolumeMenuState();
}

class _VolumeMenuState extends State<VolumeMenu> {
  Player get player => widget.player;
  double? beforeDrag;

  @override
  Widget build(BuildContext context) => SizedBox(
    width: VolumeMenu.width,
    child: ListenableBuilder(
      listenable: player,
      builder: (context, _) {
        final muted = player.volume == 0;
        final percent = '${(player.volume * 100).round()}%';
        final theme = Theme.of(context);
        return Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(18, 6, 16, 0),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text('音量', style: theme.textTheme.titleSmall),
                  Text(
                    percent,
                    style: theme.textTheme.labelLarge?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                      fontFeatures: const [FontFeature.tabularFigures()],
                    ),
                  ),
                ],
              ),
            ),
            Padding(
              padding: const EdgeInsets.only(left: 4, right: 4),
              child: Row(
                children: [
                  QuietIconButton(
                    tooltip: muted ? '取消静音' : '静音',
                    onPressed: player.toggleMute,
                    icon: Icon(muted ? Glyph.muted : Glyph.volume),
                  ),
                  Expanded(
                    child: Semantics(
                      label: '播放音量',
                      child: SliderFeedback(
                        child: Slider(
                          autofocus: true,
                          value: player.volume,
                          onChangeStart: (_) =>
                              beforeDrag = player.audibleVolume,
                          onChanged: (v) =>
                              player.setVolume(v, beforeDrag: beforeDrag),
                          onChangeEnd: (_) => beforeDrag = null,
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ],
        );
      },
    ),
  );
}
