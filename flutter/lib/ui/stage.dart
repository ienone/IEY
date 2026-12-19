import 'dart:async';
import 'dart:io';
import 'dart:ui' show ImageFilter;

import 'package:flutter/services.dart';
import 'package:flutter/scheduler.dart';
import 'package:file_selector/file_selector.dart';

import '../core/preferences.dart';
import '../core/catalog.dart';

import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/native.dart';
import '../core/player.dart';
import 'actions.dart';
import 'transport.dart';
import 'design.dart';
import 'workspace.dart';

int lyricIndex(List<Json> lines, int position) {
  var low = 0, high = lines.length;
  while (low < high) {
    final mid = (low + high) ~/ 2;
    if (lines[mid]['ms'] <= position) {
      low = mid + 1;
    } else {
      high = mid;
    }
  }
  return low - 1;
}

class Stage extends StatelessWidget {
  const Stage({super.key});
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
        final compact =
            prefs.get('side') == false ||
            box.maxWidth < 710 ||
            box.maxHeight < 460 ||
            MediaQuery.textScalerOf(context).scale(14) > 17;
        final size = compact
            ? 64.0
            : (box.maxHeight - 295).clamp(120.0, box.maxWidth * .37);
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
                if (track.id != null) ...[
                  PopupMenuButton<String>(
                    tooltip: '歌词显示',
                    icon: const Icon(Icons.translate_rounded),
                    initialValue: player.subtitle,
                    onSelected: player.selectSubtitle,
                    itemBuilder: (_) => const [
                      PopupMenuItem(value: 'original', child: Text('仅原文')),
                      PopupMenuItem(value: 'translation', child: Text('原文与翻译')),
                      PopupMenuItem(
                        value: 'romanization',
                        child: Text('原文与音译'),
                      ),
                    ],
                  ),
                ],
                IconButton(
                  tooltip: '音效与设置',
                  onPressed: () => audioSettings(context, player),
                  icon: const Icon(Icons.tune_rounded),
                ),
                IconButton(
                  tooltip: '歌词时间',
                  icon: const Icon(Icons.timer_outlined),
                  onPressed: () => adjustLyrics(context, track),
                ),
                SongActions(song: track, index: player.index),
              ],
            ),
          ],
        );
        final cover = Artwork(
          track.cover,
          size: size,
          radius: compact ? 18 : 36,
        );
        final lyrics = Lyrics(
          key: ObjectKey(track),
          track: track,
          player: player,
        );
        if (compact) {
          return Column(
            children: [
              Padding(
                padding: const EdgeInsets.all(12),
                child: Row(
                  children: [
                    cover,
                    Expanded(child: info),
                  ],
                ),
              ),
              Expanded(child: lyrics),
            ],
          );
        }
        return Row(
          children: [
            Expanded(
              flex: 5,
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    cover,
                    if (prefs.get('spectrum') != false &&
                        player.playing &&
                        !MediaQuery.disableAnimationsOf(context))
                      const _Spectrum(),
                    const SizedBox(height: 12),
                    info,
                  ],
                ),
              ),
            ),
            Expanded(flex: 6, child: lyrics),
          ],
        );
      },
    );
  }
}

class Lyrics extends StatefulWidget {
  const Lyrics({super.key, required this.track, required this.player});
  final Track track;
  final Player player;
  @override
  State<Lyrics> createState() => LyricsState();
}

class LyricsState extends State<Lyrics> {
  final scroll = ScrollController();
  Timer? resume;
  List<Json> lines = [];
  int active = -1;
  bool loaded = false;
  double extent = 90;
  int offset = 0;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final prefs = Prefs.of(context);
    final next = prefs.offset(widget.track);
    final height = MediaQuery.textScalerOf(context)
        .scale(100.0 * (prefs.get('size') ?? 1.0));
    if (offset != next || extent != height) {
      offset = next;
      extent = height;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) tick(force: true);
      });
    }
  }

  @override
  void initState() {
    super.initState();
    widget.player.clock.addListener(tick);
    fetch();
  }

  Future<void> fetch([String? path]) async {
    try {
      final id = widget.track.id;
      final rows =
          (id != null
                  ? await library(
                      widget.track.cloud ? 'cloud_lyrics' : 'lyrics',
                      {'id': id},
                    )
                  : await library('lrc', {
                      'source': await File(
                        path ??
                            widget.track.path!.replaceFirst(
                              RegExp(r'\.[^.]+$'),
                              '.lrc',
                            ),
                      ).readAsString(),
                    }))
              as List;
      lines = rows
          .cast<Json>()
          .where((l) => l['text'].toString().trim().isNotEmpty)
          .toList();
    } catch (_) {
      lines = [];
    }
    if (!mounted) return;
    setState(() => loaded = true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) tick(force: true);
    });
  }

  void tick({bool force = false}) {
    if (lines.isEmpty) return;
    final time = widget.player.clock.value.position;
    final current = lyricIndex(lines, time + offset);
    if (!force && active == current) return;
    setState(() => active = current);
    if (!scroll.hasClients || resume != null) return;
    final target = (extent * active).clamp(
      0.0,
      scroll.position.maxScrollExtent,
    );
    if (force || MediaQuery.disableAnimationsOf(context)) {
      scroll.jumpTo(target);
    } else {
      scroll.animateTo(
        target,
        duration: const Duration(milliseconds: 320),
        curve: Curves.easeOutCubic,
      );
    }
  }

  @override
  void dispose() {
    resume?.cancel();
    widget.player.clock.removeListener(tick);
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (!loaded) return const Busy();
    if (lines.isEmpty) {
      return widget.track.path == null
          ? const Notice('暂无歌词')
          : Notice(
              '未找到同名歌词',
              action: '打开 LRC',
              onTap: () async {
                final file = await openFile(
                  acceptedTypeGroups: [
                    const XTypeGroup(label: '歌词', extensions: ['lrc']),
                  ],
                );
                if (mounted && file != null) await fetch(file.path);
              },
            );
    }
    final theme = Theme.of(context);
    final p = Prefs.of(context);
    final align = p.get('align') ?? 1;
    final alignment = [
      TextAlign.left,
      TextAlign.center,
      TextAlign.right,
    ][align];
    return LayoutBuilder(
      builder: (context, box) => NotificationListener<UserScrollNotification>(
        onNotification: (event) {
          resume?.cancel();
          resume = Timer(const Duration(seconds: 4), () {
            resume = null;
            tick(force: true);
          });
          return false;
        },
        child: ListView.builder(
          controller: scroll,
          itemExtent: extent,
          padding: EdgeInsets.symmetric(
            vertical: ((box.maxHeight - extent) / 2).clamp(0, box.maxHeight),
            horizontal: 16,
          ),
          itemCount: lines.length,
          itemBuilder: (context, i) {
            final line = lines[i];
            final selected = i == active;
            final auxiliary = line[widget.player.subtitle] as String?;
            final words = (line['words'] as List).cast<List>();
            final timed =
                selected &&
                p.get("word") != false &&
                !MediaQuery.disableAnimationsOf(context) &&
                words.isNotEmpty &&
                words.map((w) => w[2]).join() == line['text'];
            final style = theme.textTheme.titleLarge?.copyWith(
              fontSize: 22.0 * (p.get("size") ?? 1.0),
              height: 1.18,
              color: selected
                  ? theme.colorScheme.primary
                  : theme.colorScheme.onSurfaceVariant.withValues(alpha: .66),
              fontWeight: selected ? FontWeight.w800 : FontWeight.w500,
            );
            return InkWell(
              borderRadius: BorderRadius.circular(16),
              onLongPress: () =>
                  copyLines(context, lines, i, widget.player.subtitle),
              onSecondaryTap: () =>
                  copyLines(context, lines, i, widget.player.subtitle),
              onTap: () {
                resume?.cancel();
                resume = null;
                widget.player.seek((line['ms'] as int) - offset);
              },
              child: ImageFiltered(
                enabled:
                    p.get("blur") != false &&
                    active >= 0 &&
                    (i - active).abs() > 1,
                imageFilter: ImageFilter.blur(sigmaX: 1.6, sigmaY: 1.6),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  crossAxisAlignment: [
                    CrossAxisAlignment.start,
                    CrossAxisAlignment.center,
                    CrossAxisAlignment.end,
                  ][align],
                  children: [
                    if (timed)
                      ValueListenableBuilder(
                        valueListenable: widget.player.clock,
                        builder: (_, clock, _) => Text.rich(
                          TextSpan(
                            children: [
                              for (final word in words)
                                TextSpan(
                                  text: word[2] as String,
                                  style: word[0] <= clock.position + offset
                                      ? null
                                      : TextStyle(
                                          color: theme
                                              .colorScheme
                                              .onSurfaceVariant
                                              .withValues(alpha: .6),
                                        ),
                                ),
                            ],
                          ),
                          textAlign: alignment,
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: style,
                        ),
                      )
                    else
                      Text(
                        line['text'],
                        textAlign: alignment,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: style,
                      ),
                    if (auxiliary != null && auxiliary.isNotEmpty)
                      Text(
                        auxiliary,
                        textAlign: alignment,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                  ],
                ),
              ),
            );
          },
        ),
      ),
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
                onPressed: () => p.adjust(song, offset + 100),
                child: const Text('提前 0.1 秒'),
              ),
              TextButton(
                onPressed: () => p.adjust(song, offset - 100),
                child: const Text('延后 0.1 秒'),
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

Future<void> copyLines(
  BuildContext context,
  List<Json> lines,
  int index,
  String subtitle,
) async {
  final chosen = {index};
  final scroll = ScrollController(
    initialScrollOffset: ((index - 2).clamp(0, lines.length)) * 72.0,
  );
  String text(int i) => [
    lines[i]['text'],
    if ((lines[i][subtitle] ?? '') != '') lines[i][subtitle],
  ].join('\n');
  final result = await showDialog<String>(
    context: context,
    builder: (context) => StatefulBuilder(
      builder: (context, set) => AlertDialog(
        title: Text('已选 ${chosen.length} 行'),
        content: SizedBox(
          width: 440,
          height: 350,
          child: ListView.builder(
            controller: scroll,
            itemExtent: 72,
            itemCount: lines.length,
            itemBuilder: (_, i) => CheckboxListTile(
              value: chosen.contains(i),
              onChanged: (v) => set(() {
                if (v == true) {
                  chosen.add(i);
                } else {
                  chosen.remove(i);
                }
              }),
              title: Text(
                text(i),
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: chosen.isEmpty
                ? null
                : () => Navigator.pop(
                    context,
                    (chosen.toList()..sort()).map(text).join('\n'),
                  ),
            child: const Text('复制歌词'),
          ),
        ],
      ),
    ),
  );
  scroll.dispose();
  if (result != null) {
    await Clipboard.setData(ClipboardData(text: result));
    if (context.mounted) message(context, '已复制歌词');
  }
}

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
