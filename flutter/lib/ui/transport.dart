import 'package:material_ui/material_ui.dart';

import '../core/player.dart';
import 'design.dart';
import 'actions.dart';
import 'workspace.dart';
import 'seek_bar.dart';

class PlayerBar extends StatelessWidget {
  const PlayerBar({super.key, required this.player, required this.showQueue});
  final Player player;
  final VoidCallback showQueue;
  @override
  Widget build(BuildContext context) {
    final song = player.track!;
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    return Material(
      color: Color.alphaBlend(
        colors.primary.withValues(alpha: .1),
        colors.surfaceContainer,
      ),
      borderRadius: BorderRadius.circular(32),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 10, 12, 10),
        child: LayoutBuilder(
          builder: (context, box) {
            final narrow =
                box.maxWidth < 740 ||
                MediaQuery.textScalerOf(context).scale(14) > 18;
            final progress = PlaybackSeekBar(
              key: ValueKey(player.selection),
              clock: player.clock,
              playing: player.playing,
              onSeek: player.canScrub ? player.seek : null,
            );
            return Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Row(
                  children: [
                    Tooltip(
                      message: '打开播放器',
                      child: InkWell(
                        onTap: () {
                          final w = Workspace.of(context);
                          if (w.page.kind == 'stage') {
                            w.back();
                          } else {
                            w.go('stage', song.title);
                          }
                        },
                        child: Artwork(song.cover, size: 48, radius: 14),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      flex: 3,
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            song.title,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: theme.textTheme.titleMedium,
                          ),
                          InkWell(
                            onTap: song.artistId == null
                                ? null
                                : () => Workspace.of(context).go(
                                    'artist',
                                    song.artist,
                                    {'id': song.artistId},
                                  ),
                            child: Text(
                              player.error ??
                                  (player.trial
                                      ? '试听  ${song.artist}'
                                      : song.artist),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: theme.textTheme.bodyMedium?.copyWith(
                                color: player.error != null
                                    ? colors.error
                                    : colors.onSurfaceVariant,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                    if (!narrow && song.id != null) Heart(song),
                    if (!narrow) ...[
                      const SizedBox(width: 12),
                      Expanded(flex: 5, child: progress),
                      const SizedBox(width: 12),
                    ],
                    IconButton(
                      tooltip: const [
                        '列表循环',
                        '单曲循环',
                        '随机播放',
                        '顺序播放',
                      ][player.mode],
                      onPressed: player.cycle,
                      icon: Icon(
                        const [
                          Icons.repeat_rounded,
                          Icons.repeat_one_rounded,
                          Icons.shuffle_rounded,
                          Icons.arrow_forward_rounded,
                        ][player.mode],
                      ),
                    ),
                    IconButton(
                      tooltip: '上一首',
                      onPressed: player.roomSelect != null
                          ? null
                          : () => player.step(-1),
                      icon: const Icon(Icons.skip_previous_rounded),
                    ),
                    IconButton.filled(
                      tooltip: player.error != null
                          ? '重新播放'
                          : player.playing
                          ? '暂停'
                          : '播放',
                      style: IconButton.styleFrom(
                        fixedSize: const Size.square(50),
                        shape: player.playing
                            ? MaterialShapeBorder(
                                shape: MaterialShapes.cookie12Sided,
                              )
                            : RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(16),
                              ),
                      ),
                      onPressed: player.busy ? null : player.toggle,
                      icon: player.busy
                          ? const SizedBox.square(dimension: 28, child: Busy())
                          : Icon(
                              player.playing
                                  ? Icons.pause_rounded
                                  : Icons.play_arrow_rounded,
                              size: 29,
                            ),
                    ),
                    IconButton(
                      tooltip: '下一首',
                      onPressed: player.roomSelect != null
                          ? null
                          : () => player.step(1),
                      icon: const Icon(Icons.skip_next_rounded),
                    ),
                    MenuAnchor(
                      builder: (context, controller, child) => IconButton(
                        tooltip: '音量',
                        icon: Icon(
                          player.volume == 0
                              ? Icons.volume_off_rounded
                              : Icons.volume_up_rounded,
                        ),
                        onPressed: controller.isOpen
                            ? controller.close
                            : controller.open,
                      ),
                      menuChildren: [VolumeMenu(player)],
                    ),
                    IconButton(
                      tooltip: '查看队列',
                      onPressed: showQueue,
                      icon: const Icon(Icons.queue_music_rounded),
                    ),
                    if (!narrow)
                      SongActions(
                        song: song,
                        index: player.index,
                        playback: true,
                      ),
                  ],
                ),
                if (narrow) progress,
              ],
            );
          },
        ),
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
