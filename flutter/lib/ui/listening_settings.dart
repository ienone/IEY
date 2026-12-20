import 'dart:ui' show ImageFilter;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:material_ui/material_ui.dart';

import 'slider_feedback.dart';

import 'detail_options.dart';

import '../core/preferences.dart';
import '../core/player.dart';
import 'workspace.dart';
import 'design.dart';
import 'playback_options.dart';
import 'player_tool_editor.dart';
import 'settings_group.dart';

const lyricAlignment = {0: '左对齐', 1: '居中', 2: '右对齐'};
final lyricSizes = {.84: '小', 1.0: '标准', 1.24: '大'};
const _start = {0: '首页', 1: '发现', 2: '我的', 3: '播放队列'};
String playbackSummary(Preferences p, Player player) =>
    '${_start[p.get('startup') ?? 0]}　${qualities[player.quality]}';

class PlaybackSettings extends StatelessWidget {
  const PlaybackSettings(this.player, {super.key});
  final Player player;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    return Column(
      children: [
        SettingsGroup('启动', [
          p.choices('startup', '启动时打开', _start),
          SettingSwitch(
            '记住上次播放',
            player.remember,
            player.setRemember,
            detail: '在本机保存队列与进度',
          ),
          if (player.remember) p.toggle('auto', '启动时继续播放', false),
        ]),
        SettingsGroup('均衡器', [EqualizerControls(player)], joined: true),
        SettingsGroup('播放', [
          SettingMenu(
            '首选音质',
            qualities,
            player.quality,
            player.preferQuality,
            detail: '从下一首歌开始生效',
          ),
        ]),
      ],
    );
  }
}

class EqualizerControls extends StatefulWidget {
  const EqualizerControls(this.player, {super.key});
  final Player player;
  @override
  State<EqualizerControls> createState() => _EqState();
}

class _EqState extends State<EqualizerControls> {
  static const presets = {
    '原声': [0, 0, 0, 0, 0],
    '低音': [5, 2, 0, 0, 0],
    '人声': [-2, 0, 3, 2, 0],
    '明亮': [0, 0, 1, 3, 4],
  };
  @override
  Widget build(BuildContext context) {
    final player = widget.player;
    void apply(List<int> bands, {bool reset = false}) {
      setState(() {
        if (reset) player.balance = 0;
        player.bands.setAll(0, bands);
      });
      perform(context, player.applyEq);
    }

    Widget adjust(int i, String name) {
      final balance = i == 5;
      final value = balance ? player.balance : player.bands[i];
      final label = !balance
          ? '$value dB'
          : value == 0
          ? '居中'
          : value < 0
          ? '左 ${-value}'
          : '右 $value';
      return Row(
        children: [
          SizedBox(width: 64, child: Text(name)),
          Expanded(
            child: Semantics(
              label: name,
              child: SliderFeedback(
                child: Slider(
                  value: value.toDouble(),
                  min: balance ? -100 : -12,
                  max: balance ? 100 : 12,
                  semanticFormatterCallback: (_) => label,
                  onChanged: (v) {
                    if (v.round() == value) return;
                    setState(() {
                      if (balance) {
                        player.balance = v.round();
                      } else {
                        player.bands[i] = v.round();
                      }
                    });
                    perform(context, player.applyEq);
                  },
                ),
              ),
            ),
          ),
          SizedBox(width: 60, child: Text(label)),
        ],
      );
    }

    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 8,
            children: [
              for (final e in presets.entries)
                FilterChip(
                  label: Text(e.key),
                  selected: listEquals(player.bands, e.value),
                  onSelected: (_) => apply(e.value),
                ),
            ],
          ),
          for (final (i, name) in const [
            '60 Hz',
            '250 Hz',
            '1 kHz',
            '4 kHz',
            '12 kHz',
            '平衡',
          ].indexed)
            adjust(i, name),
          TextButton(
            onPressed: () => apply(presets['原声']!, reset: true),
            child: const Text('恢复默认'),
          ),
        ],
      ),
    );
  }
}

class PlayerOptions extends StatelessWidget {
  const PlayerOptions(this.player, {super.key, this.system = false});
  final Player player;
  final bool system;
  @override
  Widget build(BuildContext context) {
    final w = system ? Workspace.of(context) : null;
    final p = Prefs.of(context);
    return ListenableBuilder(
      listenable: player,
      builder: (context, _) => Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          SettingsGroup('播放页', [
            p.toggle('credits', '歌手与专辑', true),
            p.toggle('side', '宽屏并排显示歌词', true),
            if (p.get('side') == false)
              p.choices('openOnLyrics', '展开播放器时显示', {false: '封面', true: '歌词'}),
            p.toggle('spectrum', '显示频谱', false),
            Builder(
              builder: (ctx) => SettingsRow(
                '编辑快捷按钮',
                trailing: const Icon(Icons.tune_rounded),
                onTap: () => detailOptions(ctx, const PlayerToolEditor()),
              ),
            ),
          ]),
          if (system) ...[
            SettingsGroup('系统媒体控制', [
              p.toggle(
                'media',
                '在控制中心显示播放信息',
                true,
                detail: '显示歌曲与封面，支持键盘媒体键和进度控制',
              ),
            ]),
            if (w!.session.id != null)
              SettingsGroup('一起听', [
                SettingsRow(
                  '一起听房间',
                  detail: w.room?.active == true ? '查看成员与邀请链接' : '创建房间或加入好友的邀请',
                  trailing: const Icon(Icons.arrow_forward_rounded),
                  onTap: w.together,
                ),
              ]),
          ] else
            _LyricChoices(player),
        ],
      ),
    );
  }
}

class _LyricChoices extends StatelessWidget {
  const _LyricChoices(this.player);
  final Player player;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    return SettingsGroup('排版', [
      p.choices('align', '歌词对齐', lyricAlignment, fallback: 1),
      p.toggle('blur', '柔化远处歌词', true),
      p.choices('size', '歌词字号', lyricSizes, fallback: 1.0),
      SettingSwitch(
        '显示译文',
        player.translations,
        (v) => player.setDetails(translation: v),
      ),
      SettingSwitch(
        '显示音译',
        player.romanization,
        (v) => player.setDetails(reading: v),
      ),
      p.toggle('word', '逐字高亮', true),
    ]);
  }
}

class LyricSettings extends StatelessWidget {
  const LyricSettings(this.player, {super.key});
  final Player player;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final scale = (p.get('size') as num?)?.toDouble() ?? 1;
    final align = [
      TextAlign.left,
      TextAlign.center,
      TextAlign.right,
    ][p.get('align') ?? 1];
    final blur =
        p.get('blur') != false && !MediaQuery.disableAnimationsOf(context);
    return Column(
      children: [
        SettingsGroup('歌词预览', [
          CoverTheme(
            url: player.track?.cover,
            child: LayoutBuilder(
              builder: (context, box) {
                final t = Theme.of(context), c = t.colorScheme;
                final small = box.maxWidth < 520;
                final pad = box.maxWidth < 360 ? 10.0 : 20.0;
                final font = scale * (small ? 26 : 34);
                final wrap =
                    MediaQuery.textScalerOf(context).scale(font) * 9 >
                    box.maxWidth - pad * 2;
                final style = t.textTheme.headlineMedium!.copyWith(
                  fontWeight: FontWeight.w600,
                  fontSize: font,
                  height: 1.25,
                );
                Widget sample(bool active) {
                  final color = active
                      ? c.primary
                      : c.onSurface.withValues(alpha: .8);
                  Widget support(
                    String text,
                    double size, {
                    bool reading = false,
                  }) => Padding(
                    padding: const EdgeInsets.only(top: 3),
                    child: Text(
                      text,
                      textAlign: align,
                      style: t.textTheme.bodyLarge!.copyWith(
                        fontSize: size * scale,
                        height: (reading || small ? 20 : 24) / size,
                        color: active ? c.primary : c.onSurfaceVariant,
                      ),
                    ),
                  );
                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      if (active)
                        Text.rich(
                          TextSpan(
                            children: [
                              TextSpan(text: wrap ? '僕の歌を\n' : '僕の歌を'),
                              TextSpan(
                                text: '笑わないで',
                                style: TextStyle(
                                  color: p.get('word') == false
                                      ? color
                                      : c.onSurface,
                                ),
                              ),
                            ],
                          ),
                          textAlign: align,
                          style: style.copyWith(color: color),
                        )
                      else
                        Text(
                          '僕は　僕は　僕は',
                          textAlign: align,
                          style: style.copyWith(color: color),
                        ),
                      if (player.romanization)
                        support(
                          active
                              ? 'bo ku no u ta wo${wrap ? '\n' : ' '}wa ra wa na i de'
                              : 'bo ku fa bo ku fa bo ku fa',
                          small ? 14 : 16,
                          reading: true,
                        ),
                      if (player.translations)
                        support(
                          active ? '请不要嘲笑我的歌' : '我啊、我啊、我啊',
                          small ? 15 : 18,
                        ),
                    ],
                  );
                }

                return AnimatedSize(
                  duration: MediaQuery.disableAnimationsOf(context)
                      ? Duration.zero
                      : const Duration(milliseconds: 210),
                  alignment: Alignment.topCenter,
                  curve: Curves.easeOutCubic,
                  child: Container(
                    color: c.surfaceContainer,
                    padding: EdgeInsets.symmetric(
                      horizontal: pad,
                      vertical: 22,
                    ),
                    child: Column(
                      spacing: 18,
                      children: [
                        sample(true),
                        ImageFiltered(
                          enabled: blur,
                          imageFilter: ImageFilter.blur(
                            sigmaX: .75,
                            sigmaY: .75,
                          ),
                          child: sample(false),
                        ),
                      ],
                    ),
                  ),
                );
              },
            ),
          ),
        ], joined: true),
        _LyricChoices(player),
      ],
    );
  }
}
