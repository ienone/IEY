import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/native.dart';
import '../core/player.dart';
import 'actions.dart';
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
    if (track == null) return Notice('队列为空', action: '返回', onTap: w.back);
    final theme = Theme.of(context);
    return LayoutBuilder(
      builder: (context, box) {
        final compact = box.maxWidth < 680 || box.maxHeight < 380;
        final size = compact
            ? 64.0
            : (box.maxHeight - 195).clamp(120.0, box.maxWidth * .37);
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
            Text(track.artist, maxLines: 1, overflow: TextOverflow.ellipsis),
            if (!compact) const SizedBox(height: 12),
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                if (track.id != null) ...[
                  Heart(track),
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
                  IconButton(
                    tooltip: '查看评论',
                    onPressed: () =>
                        w.go('comments', track.title, {'id': track.id}),
                    icon: const Icon(Icons.chat_bubble_outline_rounded),
                  ),
                ],
                IconButton(
                  tooltip: '音效与设置',
                  onPressed: () => audioSettings(context, player),
                  icon: const Icon(Icons.tune_rounded),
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
        final lyrics = _Lyrics(
          key: ObjectKey(track),
          id: track.id,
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
                  children: [cover, const SizedBox(height: 16), info],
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

class _Lyrics extends StatefulWidget {
  const _Lyrics({super.key, required this.id, required this.player});
  final int? id;
  final Player player;
  @override
  State<_Lyrics> createState() => _LyricsState();
}

class _LyricsState extends State<_Lyrics> {
  final scroll = ScrollController();
  Timer? resume;
  List<Json> lines = [];
  int active = -1;
  bool loaded = false;
  double extent = 90;
  @override
  void initState() {
    super.initState();
    widget.player.clock.addListener(tick);
    fetch();
  }

  Future<void> fetch() async {
    try {
      if (widget.id != null) {
        final rows = await library('lyrics', {'id': widget.id}) as List;
        lines = rows
            .cast<Json>()
            .where((l) => l['text'].toString().trim().isNotEmpty)
            .toList();
      }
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
    final current = lyricIndex(lines, time);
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
    if (lines.isEmpty) return const Notice('暂无歌词');
    final theme = Theme.of(context);
    extent = MediaQuery.textScalerOf(context).scale(98);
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
                !MediaQuery.disableAnimationsOf(context) &&
                words.isNotEmpty &&
                words.map((w) => w[2]).join() == line['text'];
            final style = theme.textTheme.titleLarge?.copyWith(
              color: selected
                  ? theme.colorScheme.primary
                  : theme.colorScheme.onSurfaceVariant.withValues(alpha: .66),
              fontWeight: selected ? FontWeight.w800 : FontWeight.w500,
            );
            return InkWell(
              borderRadius: BorderRadius.circular(16),
              onTap: () {
                resume?.cancel();
                resume = null;
                widget.player.seek(line['ms']);
              },
              child: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                crossAxisAlignment: CrossAxisAlignment.start,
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
                                style: word[0] <= clock.position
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
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: style,
                      ),
                    )
                  else
                    Text(
                      line['text'],
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: style,
                    ),
                  if (auxiliary != null && auxiliary.isNotEmpty)
                    Text(
                      auxiliary,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                ],
              ),
            );
          },
        ),
      ),
    );
  }
}

Future<void> audioSettings(
  BuildContext context,
  Player player,
) => showDialog<void>(
  context: context,
  builder: (context) => StatefulBuilder(
    builder: (context, set) {
      const qualities = {
        'standard': '标准',
        'higher': '较高',
        'exhigh': '极高',
        'lossless': '无损',
        'hires': 'Hi-Res',
      };
      return AlertDialog(
        scrollable: true,
        title: const Text('音效与设置'),
        content: SizedBox(
          width: 420,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text('播放音质（下一首生效）'),
              Wrap(
                spacing: 6,
                children: [
                  for (final q in qualities.entries)
                    ChoiceChip(
                      label: Text(q.value),
                      selected: q.key == player.quality,
                      onSelected: (_) => set(() => player.setQuality(q.key)),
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
                player.stopAt == null
                    ? '定时关闭'
                    : '将在 ${TimeOfDay.fromDateTime(player.stopAt!).format(context)} 暂停',
              ),
              Wrap(
                children: [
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
