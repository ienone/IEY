import 'dart:math' as math;

import 'package:flutter/scheduler.dart';
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/native.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'actions.dart';
import 'design.dart';
import 'lyrics.dart';
import 'transport.dart';
import 'workspace.dart';

export '../core/lyrics.dart' show lyricIndex;
export 'lyrics.dart' show Lyrics;

class Stage extends StatefulWidget {
  const Stage({super.key, this.sidebarLyrics = false});
  final bool sidebarLyrics;
  @override
  State<Stage> createState() => _StageState();
}

class _StageState extends State<Stage> {
  bool? focus;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final player = w.player;
    final track = player.track;
    final prefs = Prefs.of(context);
    if (track == null) return Notice('队列为空', action: '返回', onTap: w.back);
    final theme = Theme.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final split =
            !widget.sidebarLyrics &&
            box.maxWidth >= 780 &&
            box.maxHeight > 460 &&
            (prefs.get('side') != false || prefs.get('showTools') == false);
        final compact = !split;
        final showLyrics =
            !widget.sidebarLyrics &&
            !split &&
            (focus ?? prefs.get('openOnLyrics') == true);
        final reduced = MediaQuery.disableAnimationsOf(context);
        final controls = Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (track.id != null)
              MenuAnchor(
                builder: (_, control, _) => IconButton(
                  tooltip: '歌词显示',
                  icon: const Icon(Icons.translate_rounded),
                  onPressed: control.isOpen ? control.close : control.open,
                ),
                menuChildren: [
                  CheckboxMenuButton(
                    value: player.translations,
                    onChanged: (v) => player.setDetails(translation: v),
                    child: const Text('显示译文'),
                  ),
                  CheckboxMenuButton(
                    value: player.romanization,
                    onChanged: (v) => player.setDetails(reading: v),
                    child: const Text('显示音译'),
                  ),
                ],
              ),
            IconButton(
              tooltip: '歌词时间',
              icon: const Icon(Icons.timer_outlined),
              onPressed: () => adjustLyrics(context, track),
            ),
          ],
        );
        final info = Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              track.title,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: theme.textTheme.titleLarge?.copyWith(
                fontWeight: FontWeight.bold,
              ),
            ),
            if (prefs.get('credits') != false)
              Text(
                [
                  track.artist,
                  track.album,
                ].where((v) => v.isNotEmpty).join('  '),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
            if (!compact) const SizedBox(height: 12),
            Wrap(
              alignment: WrapAlignment.center,
              children: [
                if (prefs.get('showTools') != false)
                  for (final tool in prefs.playerTools)
                    switch (tool) {
                      'favorite' when track.id != null => Heart(track),
                      'comments' when track.id != null => IconButton(
                        tooltip: '查看评论',
                        icon: const Icon(Icons.chat_bubble_outline_rounded),
                        onPressed: () =>
                            w.go('comments', track.title, {'id': track.id}),
                      ),
                      'queue' => IconButton(
                        tooltip: '待播队列',
                        icon: const Icon(Icons.queue_music_rounded),
                        onPressed: w.queue,
                      ),
                      'together' when w.session.id != null => IconButton(
                        tooltip: '发起一起听',
                        icon: const Icon(Icons.headphones_rounded),
                        onPressed: w.together,
                      ),
                      'settings' => IconButton(
                        tooltip: '播放器显示',
                        icon: const Icon(Icons.display_settings_outlined),
                        onPressed: () => w.go('settings', '设置'),
                      ),
                      'volume' => MenuAnchor(
                        builder: (_, control, _) => IconButton(
                          tooltip: '播放器音量',
                          icon: const Icon(Icons.volume_up_rounded),
                          onPressed: control.isOpen
                              ? control.close
                              : control.open,
                        ),
                        menuChildren: [VolumeMenu(player)],
                      ),
                      'timer' => PopupMenuButton<int>(
                        tooltip: '定时关闭',
                        icon: const Icon(Icons.bedtime_outlined),
                        itemBuilder: (_) => [
                          for (final v in [0, 15, 30, 45, 60])
                            PopupMenuItem(
                              value: v,
                              child: Text(v == 0 ? '取消定时' : '$v 分钟'),
                            ),
                        ],
                        onSelected: player.sleep,
                      ),
                      'quality' => TextButton(
                        onPressed: () => audioSettings(context, player),
                        child: Text(
                          qualities[player.format['quality'] ??
                                  player.quality] ??
                              '音质',
                        ),
                      ),
                      _ => const SizedBox.shrink(),
                    },
                controls,
                IconButton(
                  tooltip: '音效与设置',
                  onPressed: () => audioSettings(context, player),
                  icon: const Icon(Icons.tune_rounded),
                ),
                SongActions(song: track, index: player.index, playback: true),
              ],
            ),
          ],
        );
        final lyrics = Lyrics(
          key: ObjectKey(track),
          track: track,
          player: player,
          compact: compact,
        );
        final spectrum = prefs.get('spectrum') != false && !reduced;
        final art = Padding(
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Flexible(
                child: LayoutBuilder(
                  builder: (context, space) {
                    final size = math.min(space.maxHeight, space.maxWidth);
                    final cover = Artwork(
                      track.cover,
                      size: size,
                      radius: math.min(22, size * .08),
                    );
                    return split || widget.sidebarLyrics
                        ? cover
                        : Tooltip(
                            message: '点按封面查看歌词',
                            child: InkWell(
                              borderRadius: BorderRadius.circular(22),
                              onTap: () => setState(() => focus = true),
                              child: cover,
                            ),
                          );
                  },
                ),
              ),
              if (spectrum)
                SizedBox(
                  height: 30,
                  child: player.playing ? const _Spectrum() : null,
                ),
              const SizedBox(height: 12),
              ConstrainedBox(
                constraints: BoxConstraints(
                  maxHeight: math.max(0, box.maxHeight - 118),
                ),
                child: SingleChildScrollView(child: info),
              ),
            ],
          ),
        );
        if (split) {
          return Row(
            children: [
              Expanded(flex: 5, child: art),
              Expanded(flex: 6, child: lyrics),
            ],
          );
        }
        return AnimatedSwitcher(
          duration: reduced ? Duration.zero : const Duration(milliseconds: 230),
          child: !showLyrics
              ? art
              : Column(
                  children: [
                    Row(
                      children: [
                        IconButton(
                          tooltip: '显示封面',
                          icon: const Icon(Icons.album_outlined),
                          onPressed: () => setState(() => focus = false),
                        ),
                        Expanded(
                          child: Text(
                            track.title,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: theme.textTheme.titleMedium,
                          ),
                        ),
                        controls,
                      ],
                    ),
                    Expanded(child: lyrics),
                  ],
                ),
        );
      },
    );
  }
}

const qualities = {
  'standard': '标准',
  'higher': '较高',
  'exhigh': '极高',
  'lossless': '无损',
  'hires': 'Hi-Res',
  'jyeffect': '高清环绕声',
  'sky': '沉浸环绕声',
  'vivid': '臻音',
  'jymaster': '超清母带',
};
Future<void> audioSettings(
  BuildContext context,
  Player player,
) => showDialog<void>(
  context: context,
  builder: (context) => StatefulBuilder(
    builder: (context, set) {
      return AlertDialog(
        scrollable: true,
        title: const Text('音效与设置'),
        content: SizedBox(
          width: 420,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (player.format.isNotEmpty)
                Text(
                  [
                    '正在播放',
                    if (player.trial) '试听',
                    ?qualities[player.format['quality']],
                    ?player.format['codec'],
                    if (player.format['hz'] case int n) '${n / 1000} kHz',
                    if (player.format['bps'] case int b)
                      '${(b / 1000).round()} kbps',
                    if (player.format['bytes'] case int size)
                      '${(size / 1048576).toStringAsFixed(1)} MB',
                  ].join('  '),
                ),
              const Text('播放音质'),
              Wrap(
                spacing: 6,
                children: [
                  for (final q in qualities.entries)
                    ChoiceChip(
                      label: Text(q.value),
                      selected: q.key == player.quality,
                      onSelected: player.busy
                          ? null
                          : (_) async {
                              final result = player.setQuality(q.key);
                              set(() {});
                              final note = await result;
                              if (!context.mounted) return;
                              set(() {});
                              if (note != null) message(context, note);
                            },
                    ),
                ],
              ),
              const SizedBox(height: 16),
              const Text('均衡器'),
              for (final (i, label) in const [
                '60 Hz',
                '230 Hz',
                '910 Hz',
                '3.6 kHz',
                '14 kHz',
                '平衡',
              ].indexed)
                Row(
                  children: [
                    SizedBox(width: 60, child: Text(label)),
                    Expanded(
                      child: Slider(
                        value: (i == 5 ? player.balance : player.bands[i])
                            .toDouble(),
                        min: i == 5 ? -100 : -12,
                        max: i == 5 ? 100 : 12,
                        divisions: i == 5 ? 100 : 24,
                        onChanged: (v) => set(() {
                          if (i == 5) {
                            player.balance = v.round();
                          } else {
                            player.bands[i] = v.round();
                          }
                        }),
                        onChangeEnd: (_) => perform(context, player.applyEq),
                      ),
                    ),
                    SizedBox(
                      width: 44,
                      child: Text(
                        '${i == 5 ? player.balance : player.bands[i]}',
                      ),
                    ),
                  ],
                ),
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                title: const Text('记住在线队列和播放进度'),
                value: player.remember,
                onChanged: (v) => set(() => player.setRemember(v)),
              ),
              Text(
                player.sleepAfterSong
                    ? '本首结束后暂停'
                    : player.stopAt == null
                    ? '定时关闭'
                    : '将在 ${TimeOfDay.fromDateTime(player.stopAt!).format(context)} 暂停',
              ),
              Wrap(
                children: [
                  if (player.track != null)
                    TextButton(
                      onPressed: () => set(player.afterSong),
                      child: const Text('本首结束'),
                    ),
                  for (final m in [0, 15, 30, 45, 60])
                    TextButton(
                      onPressed: () => set(() => player.sleep(m)),
                      child: Text(m == 0 ? '关闭' : '$m 分钟'),
                    ),
                ],
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () {
              set(() {
                player.bands.fillRange(0, 5, 0);
                player.balance = 0;
              });
              perform(context, player.applyEq);
            },
            child: const Text('重置音效'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('完成'),
          ),
        ],
      );
    },
  ),
);

Future<void> adjustLyrics(BuildContext context, Track song) => showDialog<void>(
  context: context,
  builder: (context) {
    final p = Prefs.of(context);
    final offset = p.offset(song);
    return AlertDialog(
      title: const Text('歌词时间'),
      content: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            offset == 0
                ? '原始时间'
                : '${offset > 0 ? '提前' : '延后'} ${(offset.abs() / 1000).toStringAsFixed(1)} 秒',
          ),
          Wrap(
            children: [
              TextButton(
                onPressed: offset >= 15000
                    ? null
                    : () => p.adjust(song, (offset + 200).clamp(-15000, 15000)),
                child: const Text('提前 0.2 秒'),
              ),
              TextButton(
                onPressed: offset <= -15000
                    ? null
                    : () => p.adjust(song, (offset - 200).clamp(-15000, 15000)),
                child: const Text('延后 0.2 秒'),
              ),
            ],
          ),
        ],
      ),
      actions: [
        TextButton(onPressed: () => p.adjust(song, 0), child: const Text('重置')),
        FilledButton(
          onPressed: () => Navigator.pop(context),
          child: const Text('完成'),
        ),
      ],
    );
  },
);

class _Spectrum extends StatefulWidget {
  const _Spectrum();
  @override
  State<_Spectrum> createState() => _SpectrumState();
}

class _SpectrumState extends State<_Spectrum>
    with SingleTickerProviderStateMixin {
  final levels = ValueNotifier<List<int>>([]);
  Duration last = Duration.zero;
  late final Ticker ticker = createTicker((now) {
    if (now - last >= const Duration(milliseconds: 40) &&
        WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed) {
      last = now;
      levels.value = readSpectrum();
    }
  });
  @override
  void initState() {
    super.initState();
    ticker.start();
  }

  @override
  void dispose() {
    ticker.dispose();
    levels.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => RepaintBoundary(
    child: CustomPaint(
      size: const Size(204, 30),
      painter: _Bars(levels, Theme.of(context).colorScheme.primary),
    ),
  );
}

class _Bars extends CustomPainter {
  _Bars(this.levels, this.color) : super(repaint: levels);
  final ValueNotifier<List<int>> levels;
  final Color color;
  @override
  void paint(Canvas canvas, Size size) {
    final bars = levels.value;
    if (bars.isEmpty) return;
    final w = size.width / bars.length;
    final pen = Paint()
      ..color = color
      ..strokeWidth = w * .58
      ..strokeCap = StrokeCap.round;
    for (final (i, level) in bars.indexed) {
      final x = (i + .5) * w;
      final y = size.height - 3;
      canvas.drawLine(Offset(x, y), Offset(x, y - (y - 3) * level / 255), pen);
    }
  }

  @override
  bool shouldRepaint(_Bars old) => color != old.color || old.levels != levels;
}
