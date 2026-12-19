import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'workspace.dart';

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
