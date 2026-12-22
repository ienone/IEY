import 'dart:math' as math;

import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/preferences.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../settings/detail_options.dart';
import '../settings/settings_group.dart';

const _tiles = {
  'together': (Glyph.together, '一起听'),
  'timer': (Glyph.timer, '定时'),
  'quality': (Glyph.quality, '音质'),
  'comments': (Glyph.commentOutline, '评论'),
  'favorite': (Glyph.heartOutline, '喜欢'),
  'queue': (Glyph.queue, '队列'),
  'volume': (Glyph.volume, '音量'),
  'settings': (Glyph.settings, '显示设置'),
};

class PlayerToolEditor extends StatefulWidget {
  const PlayerToolEditor({super.key});
  @override
  State<PlayerToolEditor> createState() => _EditorState();
}

class _EditorState extends State<PlayerToolEditor> {
  late final prefs = context.getInheritedWidgetOfExactType<Prefs>()!.notifier!;
  late List<String> draft = [...prefs.playerTools];
  late bool minimal = !prefs[PreferenceFlag.showTools];
  final grid = GlobalKey();
  String? dragging;
  Offset point = Offset.zero;

  void move(List<String> shown, String key, int? index) {
    final next = [...shown]..remove(key);
    if (index != null) next.insert(index.clamp(0, next.length), key);
    // Keep unavailable actions (e.g. Together when signed out) in their slots.
    var slot = 0;
    setState(() {
      draft = [
        for (final old in draft)
          if (!shown.contains(old))
            old
          else if (slot < next.length)
            next[slot++],
        ...next.skip(slot),
      ];
      dragging = null;
    });
  }

  void drag(String key, Offset global) {
    final host = grid.currentContext!.findRenderObject()! as RenderBox;
    setState(() {
      dragging = key;
      point = host.globalToLocal(global);
    });
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context), c = theme.colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    final duration = reduced ? Duration.zero : MotionCurve.fast.duration;
    final available = _tiles.keys.where(
      (key) => key != 'together' || prefs.owner != null,
    );
    final shown = draft.where(available.contains).toList();
    final hidden = available.where((key) => !shown.contains(key)).toList();
    return DetailOptions(
      '编辑快捷按钮',
      confirm: () {
        prefs.update({PreferenceFlag.showTools.name: !minimal, 'tools': draft});
        Navigator.pop(context);
      },
      child: Column(
        children: [
          SettingSwitch('极简模式', minimal, (v) => setState(() => minimal = v)),
          Row(
            children: [
              const Expanded(child: Text('拖动按钮可添加、移除或排序')),
              TextButton(
                onPressed:
                    !minimal && listEquals(draft, Preferences.defaultTools)
                    ? null
                    : () => setState(() {
                        draft = [...Preferences.defaultTools];
                        minimal = false;
                      }),
                child: const Text('恢复默认'),
              ),
            ],
          ),
          LayoutBuilder(
            builder: (context, box) {
              final text = MediaQuery.textScalerOf(context);
              final columns = (box.maxWidth / math.max(68, text.scale(54)))
                  .floor()
                  .clamp(1, 5);
              final cell = box.maxWidth / columns;
              final height = math.max(80.0, 58 + text.scale(20)),
                  heading = math.max(36.0, text.scale(26));
              double region(List<String> tiles) =>
                  heading +
                  height * math.max(1, (tiles.length / columns).ceil());
              final lower = region(shown) + 12;
              final total = lower + region(hidden);
              final active = dragging;
              final over =
                  active != null &&
                  (Offset.zero & Size(box.maxWidth, total)).contains(point);
              final onBar = over && point.dy < lower;
              final after =
                  active != null &&
                  !shown.contains(active) &&
                  point.dx % cell > cell / 2;
              final at =
                  (math.max(0, (point.dy - heading) ~/ height) * columns +
                          point.dx ~/ cell +
                          (after ? 1 : 0))
                      .clamp(
                        0,
                        shown.length - (shown.contains(active) ? 1 : 0),
                      );
              final preview = [...shown];
              if (onBar && shown.contains(active)) {
                preview
                  ..remove(active)
                  ..insert(at, active);
              }
              Widget tile(String key, bool pinned) {
                final item = _tiles[key]!;
                return Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    SizedBox.square(
                      dimension: 50,
                      child: Center(
                        child: CircleAvatar(
                          radius: 22,
                          backgroundColor: pinned
                              ? c.primaryContainer
                              : c.surfaceContainerHigh,
                          foregroundColor: pinned
                              ? c.onPrimaryContainer
                              : c.onSurface,
                          child: Icon(item.$1, size: 24),
                        ),
                      ),
                    ),
                    Text(
                      item.$2,
                      maxLines: 1,
                      style: theme.textTheme.labelMedium,
                    ),
                  ],
                );
              }

              Widget button(String key, bool pinned, int index) {
                final i = shown.indexOf(key);
                final label = Preferences.tools[key];
                final action = pinned ? '将$label移到更多' : '添加$label到工具栏';
                final radius = BorderRadius.circular(18);
                return AnimatedPositioned(
                  key: ValueKey(key),
                  duration: duration,
                  curve: MotionCurve.fast,
                  left: cell * (index % columns),
                  top:
                      (pinned ? 0 : lower) +
                      heading +
                      height * (index ~/ columns),
                  width: cell,
                  height: height,
                  child: CallbackShortcuts(
                    bindings: {
                      if (pinned && i > 0)
                        const SingleActivator(
                          LogicalKeyboardKey.arrowLeft,
                          alt: true,
                        ): () =>
                            move(shown, key, i - 1),
                      if (pinned && i < shown.length - 1)
                        const SingleActivator(
                          LogicalKeyboardKey.arrowRight,
                          alt: true,
                        ): () =>
                            move(shown, key, i + 1),
                    },
                    child: GestureDetector(
                      onPanStart: (e) => drag(key, e.globalPosition),
                      onPanUpdate: (e) => drag(key, e.globalPosition),
                      onPanCancel: () => setState(() => dragging = null),
                      onPanEnd: (_) {
                        if (over) {
                          move(shown, key, onBar ? at : null);
                        } else {
                          setState(() => dragging = null);
                        }
                      },
                      child: Tooltip(
                        message: action,
                        child: Opacity(
                          opacity: active == key ? .25 : 1,
                          child: Material(
                            type: MaterialType.transparency,
                            child: IeyInk(
                              onTap: () => move(
                                shown,
                                key,
                                pinned ? null : shown.length,
                              ),
                              borderRadius: radius,
                              child: tile(key, pinned),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                );
              }

              return SizedBox(
                height: total,
                child: Stack(
                  key: grid,
                  clipBehavior: Clip.none,
                  children: [
                    for (final pinned in [true, false])
                      Positioned(
                        top: pinned ? 0 : lower,
                        left: 0,
                        right: 0,
                        height: region(pinned ? shown : hidden),
                        child: Container(
                          padding: const EdgeInsets.fromLTRB(14, 10, 14, 0),
                          decoration: BoxDecoration(
                            color: over && onBar == pinned
                                ? c.primary.withValues(alpha: .14)
                                : c.surfaceContainerLow,
                            borderRadius: BorderRadius.circular(18),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                pinned ? '快捷栏' : '更多',
                                style: theme.textTheme.titleSmall!.copyWith(
                                  color: over && onBar == pinned
                                      ? c.primary
                                      : c.onSurfaceVariant,
                                ),
                              ),
                              if ((pinned ? shown : hidden).isEmpty)
                                const Expanded(
                                  child: Center(child: Text('拖到这里')),
                                ),
                            ],
                          ),
                        ),
                      ),
                    for (final key in shown)
                      button(key, true, preview.indexOf(key)),
                    for (final (i, key) in hidden.indexed)
                      button(key, false, i),
                    if (onBar && !shown.contains(active) && shown.isNotEmpty)
                      Positioned(
                        left:
                            (at == shown.length
                                    ? (at - 1) % columns + 1
                                    : at % columns) *
                                cell -
                            1.5,
                        top:
                            heading +
                            math.min(at, shown.length - 1) ~/ columns * height +
                            10,
                        width: 3,
                        height: height - 20,
                        child: DecoratedBox(
                          decoration: BoxDecoration(
                            color: c.primary,
                            borderRadius: BorderRadius.circular(2),
                          ),
                        ),
                      ),
                    if (active != null)
                      Positioned(
                        left: point.dx - cell / 2,
                        top: point.dy - height / 2,
                        width: cell,
                        height: height,
                        child: IgnorePointer(
                          child: ExcludeSemantics(
                            child: Material(
                              borderRadius: BorderRadius.circular(18),
                              color: c.surfaceContainerHighest,
                              child: tile(active, true),
                            ),
                          ),
                        ),
                      ),
                  ],
                ),
              );
            },
          ),
        ],
      ),
    );
  }
}
