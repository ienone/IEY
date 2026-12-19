import 'package:material_ui/material_ui.dart';

import '../core/player.dart';
import 'design.dart';
import 'moving_label.dart';
import 'actions.dart';
import 'artist_link.dart';
import 'workspace.dart';
import 'seek_bar.dart';

// The same slot is occupied by the travelling button throughout the gesture.
class PlayerBar extends StatelessWidget {
  const PlayerBar({super.key, required this.player, required this.roomy});
  final Player player;
  final bool roomy;

  // Width to the right of the play key, including the padding and gaps.
  static double afterPlay(bool roomy) => 12 + 4 * (48 + (roomy ? 8.0 : 2.0));

  @override
  Widget build(BuildContext context) {
    final song = player.track!;
    final w = Workspace.of(context);
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final progress = PlaybackSeekBar(
      key: ValueKey(player.selection),
      clock: player.clock,
      playing: player.playing,
      showTimes: roomy,
      onSeek: player.canScrub ? player.seek : null,
    );
    final artist = InkWell(
      onTap: song.artistId == null ? null : () => openArtist(context, song),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
        child: MovingLabel(
          player.error ?? (player.trial ? '试听  ${song.artist}' : song.artist),
          style: theme.textTheme.bodySmall?.copyWith(
            color: player.error != null ? colors.error : colors.primary,
          ),
        ),
      ),
    );
    Widget slot(Widget child) =>
        SizedBox.square(dimension: 48, child: Center(child: child));
    return Padding(
      padding: const EdgeInsets.only(left: 83, right: 12),
      child: Row(
        spacing: roomy ? 8 : 2,
        children: [
          Expanded(
            flex: 20,
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Padding(
                  padding: const EdgeInsets.only(left: 8),
                  child: MovingLabel(
                    song.title,
                    style: theme.textTheme.titleMedium?.copyWith(
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                if (roomy)
                  artist
                else
                  SizedBox(
                    height: 30,
                    child: Row(
                      children: [
                        Flexible(flex: 42, child: artist),
                        Expanded(flex: 58, child: progress),
                      ],
                    ),
                  ),
              ],
            ),
          ),
          if (roomy) ...[
            if (song.id != null) Heart(song, player: true),
            Expanded(flex: 23, child: progress),
            slot(
              IconButton(
                tooltip: '上一首',
                onPressed: player.roomSelect != null
                    ? null
                    : () => player.step(-1),
                icon: const Icon(Icons.skip_previous_rounded),
              ),
            ),
          ],
          const SizedBox.square(dimension: 48),
          slot(
            IconButton(
              tooltip: player.roomSelect == null ? '下一首' : '请求切歌',
              onPressed: () => player.step(1),
              icon: const Icon(Icons.skip_next_rounded),
            ),
          ),
          slot(VolumeButton(player)),
          slot(
            IconButton(
              tooltip: '查看队列',
              onPressed: w.queue,
              icon: const Icon(Icons.queue_music_rounded),
            ),
          ),
          slot(SongActions(song: song, index: player.index, playback: true)),
        ],
      ),
    );
  }
}

class VolumeButton extends StatelessWidget {
  const VolumeButton(this.player, {super.key});
  final Player player;
  @override
  Widget build(BuildContext context) => MenuAnchor(
    builder: (context, controller, child) => IconButton(
      tooltip: '音量',
      icon: Icon(
        player.volume == 0 ? Icons.volume_off_rounded : Icons.volume_up_rounded,
      ),
      onPressed: controller.isOpen ? controller.close : controller.open,
    ),
    menuChildren: [VolumeMenu(player)],
  );
}

class PlaybackToggle extends StatelessWidget {
  const PlaybackToggle({
    super.key,
    required this.playing,
    required this.toggle,
    this.busy = false,
    this.retry = false,
    this.radio = false,
    this.label,
  });
  final bool playing, busy, retry, radio;
  final String? label;
  final VoidCallback? toggle;
  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return IconButton.filled(
      tooltip:
          label ??
          (radio
              ? (playing ? '暂停私人 FM' : '播放私人 FM')
              : retry
              ? '重新播放'
              : playing
              ? '暂停'
              : '播放'),
      style: IconButton.styleFrom(
        fixedSize: Size.square(radio ? 72 : 48),
        backgroundColor: radio && playing ? colors.tertiary : null,
        foregroundColor: radio && playing ? colors.onTertiary : null,
        padding: EdgeInsets.zero,
        animationDuration: MediaQuery.disableAnimationsOf(context)
            ? Duration.zero
            : const Duration(milliseconds: 300),
        shape: MaterialShapeBorder(
          shape: radio
              ? playing
                    ? MaterialShapes.softBurst
                    : MaterialShapes.cookie12Sided
              : playing
              ? MaterialShapes.cookie12Sided
              : MaterialShapes.square,
        ),
      ),
      onPressed: busy ? null : toggle,
      icon: busy
          ? const SizedBox.square(dimension: 24, child: Busy())
          : Icon(
              playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
              size: radio ? 36 : 23,
            ),
    );
  }
}

class VolumeMenu extends StatefulWidget {
  const VolumeMenu(this.player, {super.key});
  final Player player;
  @override
  State<VolumeMenu> createState() => _VolumeState();
}

class _VolumeState extends State<VolumeMenu> {
  late double level = widget.player.volume;
  @override
  Widget build(BuildContext context) => SizedBox(
    width: 190,
    child: Slider(
      value: level,
      label: '${(level * 100).round()}%',
      onChanged: (v) => setState(() => level = v),
      onChangeEnd: widget.player.setVolume,
    ),
  );
}
