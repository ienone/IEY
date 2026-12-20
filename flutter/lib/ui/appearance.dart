import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'artwork_theme.dart';
import 'glyph.dart';
import 'workspace.dart';
import 'slider_feedback.dart';

import '../core/preferences.dart';
import 'settings_group.dart';
import 'palette.dart';
import 'iey_ink.dart';

class AppearancePalette extends StatefulWidget {
  const AppearancePalette({super.key});
  @override
  State<AppearancePalette> createState() => _AppearancePaletteState();
}

class _AppearancePaletteState extends State<AppearancePalette> {
  bool picking = false;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final t = Theme.of(context), c = t.colorScheme;
    final seed = p.themeSeed, preset = p.appPalette, style = p.paletteStyle;
    final contrast = p.get('contrast') == true;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    final duration = MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 180);
    ColorScheme scheme(
      PaletteStyle variant,
      Brightness brightness, [
      AppPalette? swatch,
    ]) => IeyPalette(
      swatch?.seed ?? seed,
      variant,
      brightness,
      second: (swatch ?? preset)?.second,
      contrast: contrast,
    ).scheme;
    final light = scheme(style, Brightness.light),
        dark = scheme(style, Brightness.dark);
    Widget mode(int index, String label) {
      final active = (p.get('mode') ?? 0) == index;
      final radius = BorderRadius.circular(16);
      return Expanded(
        child: Semantics(
          selected: active,
          inMutuallyExclusiveGroup: true,
          child: IeyInk(
            borderRadius: radius,
            onTap: () => p.set('mode', index),
            child: Padding(
              padding: const EdgeInsets.all(3),
              child: Column(
                spacing: 6,
                children: [
                  AspectRatio(
                    aspectRatio: 1.75,
                    child: AnimatedContainer(
                      duration: duration,
                      foregroundDecoration: BoxDecoration(
                        borderRadius: radius,
                        border: Border.all(
                          width: active ? 2 : 1,
                          color: active ? c.primary : c.outlineVariant,
                        ),
                      ),
                      child: ClipRRect(
                        borderRadius: radius,
                        child: CustomPaint(
                          painter: _ModePlayer(light, dark, index),
                        ),
                      ),
                    ),
                  ),
                  Text(
                    label,
                    style: t.textTheme.labelLarge?.copyWith(
                      color: active ? c.primary : c.onSurface,
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      );
    }

    Widget swatch(AppPalette? item, double width) {
      final custom = item == null;
      final title = item?.label ?? '自定义颜色';
      final active = item == preset;
      final colors = custom ? null : scheme(style, t.brightness, item);
      final background = Color(p.get('customSeed') ?? seed);
      return SizedBox(
        width: width,
        height: 52,
        child: Tooltip(
          message: title,
          child: Semantics(
            selected: active,
            inMutuallyExclusiveGroup: true,
            child: IeyInk(
              customBorder: const CircleBorder(),
              onTap: () {
                setState(() => picking = custom && !picking);
                if (!custom) {
                  p.data['useCustom'] = false;
                  p.set('seed', item.seed);
                }
              },
              child: Center(
                child: SizedBox.square(
                  dimension: 40,
                  child: custom
                      ? DecoratedBox(
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            border: Border.all(
                              width: active ? 2 : 1,
                              color: c.outline,
                            ),
                            color: background,
                          ),
                          child: Icon(
                            Glyph.palette,
                            color: background.computeLuminance() > .35
                                ? Colors.black
                                : Colors.white,
                          ),
                        )
                      : ClipOval(
                          child: Stack(
                            alignment: Alignment.center,
                            children: [
                              Column(
                                crossAxisAlignment: CrossAxisAlignment.stretch,
                                children: [
                                  Expanded(
                                    child: ColoredBox(color: Color(item.seed)),
                                  ),
                                  Expanded(
                                    child: Row(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.stretch,
                                      children: [
                                        Expanded(
                                          child: ColoredBox(
                                            color: colors!.primary,
                                          ),
                                        ),
                                        Expanded(
                                          child: ColoredBox(
                                            color: colors.tertiary,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                ],
                              ),
                              AnimatedScale(
                                scale: active ? 1 : 0,
                                duration: duration,
                                curve: Curves.easeOutBack,
                                child: CircleAvatar(
                                  radius: 11.5,
                                  backgroundColor: colors.onSurface,
                                  child: Icon(
                                    Icons.check_rounded,
                                    size: 16,
                                    color: colors.surface,
                                  ),
                                ),
                              ),
                            ],
                          ),
                        ),
                ),
              ),
            ),
          ),
        ),
      );
    }

    Widget choice(PaletteStyle variant, double width, List<int>? sampled) {
      final title = variant.label;
      final colors = sampled == null || sampled.isEmpty
          ? scheme(variant, t.brightness)
          : IeyPalette(
              sampled.first,
              variant,
              t.brightness,
              second: sampled.length > 1 ? sampled[1] : null,
              contrast: contrast,
            ).scheme;
      final active = variant == style;
      final children = [
        ClipRRect(
          borderRadius: BorderRadius.circular(10),
          child: SizedBox(
            width: 32,
            height: 18,
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (final color in [
                  colors.primary,
                  colors.secondary,
                  colors.tertiary,
                ])
                  Expanded(child: ColoredBox(color: color)),
              ],
            ),
          ),
        ),
        Text(
          title,
          style: t.textTheme.labelLarge?.copyWith(
            color: active ? c.onSecondaryContainer : c.onSurface,
          ),
        ),
      ];
      return Semantics(
        selected: active,
        inMutuallyExclusiveGroup: true,
        child: AnimatedContainer(
          duration: duration,
          width: width,
          constraints: const BoxConstraints(minHeight: 48),
          decoration: BoxDecoration(
            color: active ? c.secondaryContainer : Colors.transparent,
            border: Border.all(color: active ? c.primary : Colors.transparent),
            borderRadius: BorderRadius.circular(16),
          ),
          child: Material(
            type: MaterialType.transparency,
            child: IeyInk(
              borderRadius: BorderRadius.circular(16),
              onTap: () => p.set('style', title),
              child: width < 42 + 38 * scale
                  ? Padding(
                      padding: const EdgeInsets.symmetric(vertical: 5),
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        spacing: 3,
                        children: children,
                      ),
                    )
                  : Row(
                      mainAxisAlignment: MainAxisAlignment.center,
                      spacing: 7,
                      children: children,
                    ),
            ),
          ),
        ),
      );
    }

    return Column(
      children: [
        SettingsGroup('明暗模式', [
          Padding(
            padding: const EdgeInsets.all(12),
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 476),
                child: LayoutBuilder(
                  builder: (_, box) => Row(
                    spacing: 10,
                    children: [
                      mode(1, '浅色'),
                      mode(2, '深色'),
                      mode(0, box.maxWidth < 220 * scale ? '自动' : '跟随系统'),
                    ],
                  ),
                ),
              ),
            ),
          ),
          p.toggle('contrast', '高对比度深色主题', false),
        ], joined: true),
        SettingsGroup('调色板', [
          Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: 12,
                  vertical: 8,
                ),
                child: LayoutBuilder(
                  builder: (_, box) {
                    final columns = box.maxWidth >= 528
                        ? 11
                        : box.maxWidth >= 288
                        ? 6
                        : math.max(1, box.maxWidth ~/ 48);
                    final width = box.maxWidth / columns;
                    return Wrap(
                      children: [
                        for (final item in AppPalette.values)
                          swatch(item, width),
                        swatch(null, width),
                      ],
                    );
                  },
                ),
              ),
              AnimatedSize(
                duration: duration,
                alignment: Alignment.topCenter,
                curve: Curves.easeOutCubic,
                child: picking
                    ? _CustomPicker(
                        start: Color(p.get('customSeed') ?? seed),
                        close: () => setState(() => picking = false),
                      )
                    : const SizedBox.shrink(),
              ),
            ],
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            child: LayoutBuilder(
              builder: (_, box) {
                final inline = box.maxWidth >= 508 * scale;
                final width = box.maxWidth - (inline ? 88 * scale : 0);
                final columns = ((width + 4) / (48 * scale + 4)).floor().clamp(
                  1,
                  5,
                );
                final cell = (width - 4 * (columns - 1)) / columns;
                // AppearancePalette.kt previews the same photo in every style.
                final sample = artworkSeeds(
                  Workspace.of(context).player.track?.cover,
                );
                final grid = SizedBox(
                  width: width,
                  child: FutureBuilder(
                    future: sample,
                    builder: (context, snapshot) => Wrap(
                      spacing: 4,
                      runSpacing: 4,
                      children: [
                        for (final variant in PaletteStyle.values)
                          choice(
                            variant,
                            cell,
                            sample == null ? null : snapshot.data,
                          ),
                      ],
                    ),
                  ),
                );
                final label = Padding(
                  padding: const EdgeInsets.only(left: 4),
                  child: Text('取色风格', style: t.textTheme.bodyLarge),
                );
                return inline
                    ? Row(
                        children: [
                          Expanded(child: label),
                          grid,
                        ],
                      )
                    : Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        spacing: 4,
                        children: [label, grid],
                      );
              },
            ),
          ),
        ], joined: true),
        SettingsGroup('界面与动效', [
          p.choices('squareArtist', '宽屏歌手头图', {true: '方形头像', false: '横版图片'}),
          p.choices('ambient', '动态背景', {
            1: '仅播放器',
            2: '整个应用（实验性）',
            0: '关闭',
          }, detail: p.get('ambient') == 2 ? '部分页面和转场仍显示纯色背景' : null),
          p.toggle('reduced', '减少动态效果', false),
        ]),
      ],
    );
  }
}

class _ModePlayer extends CustomPainter {
  const _ModePlayer(this.light, this.dark, this.mode);
  final ColorScheme light, dark;
  final int mode;
  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width, h = size.height;
    final paint = Paint();
    void bar(
      Color color,
      double x,
      double y,
      double width,
      double height, [
      double? radius,
    ]) {
      canvas.drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(x, y, width, height),
          Radius.circular(radius ?? height / 2),
        ),
        paint..color = color,
      );
    }

    void player(ColorScheme c) {
      canvas.drawRect(Offset.zero & size, paint..color = c.surface);
      final pad = h * .14, side = h * .42;
      bar(c.tertiaryContainer, pad, pad, side, side, side * .23);
      final center = Offset(pad + side / 2, pad + side / 2);
      canvas.drawCircle(center, side * .37, paint..color = c.tertiary);
      canvas.drawCircle(center, side * .1, paint..color = c.onTertiary);
      final start = pad * 1.7 + side, width = w - start - pad;
      bar(c.onSurface, start, h * .21, width * .85, h * .075);
      bar(c.onSurfaceVariant, start, h * .38, width * .54, h * .055);
      final y = h * .78, x = w - pad - h * .12;
      bar(
        c.surfaceContainerHighest,
        pad,
        y - h * .022,
        w - pad * 2 - h * .35,
        h * .044,
      );
      bar(
        c.primary,
        pad,
        y - h * .022,
        (w - pad * 2 - h * .35) * .59,
        h * .044,
      );
      canvas.drawCircle(Offset(x, y), h * .12, paint..color = c.primary);
      canvas.drawPath(
        Path()
          ..moveTo(x - h * .03, y - h * .055)
          ..lineTo(x + h * .052, y)
          ..lineTo(x - h * .03, y + h * .055)
          ..close(),
        paint..color = c.onPrimary,
      );
    }

    player(mode == 2 ? dark : light);
    if (mode == 0) {
      canvas.save();
      canvas.clipPath(
        Path()
          ..moveTo(w * .68, 0)
          ..lineTo(w, 0)
          ..lineTo(w, h)
          ..lineTo(w * .32, h)
          ..close(),
      );
      player(dark);
      canvas.restore();
    }
  }

  @override
  bool shouldRepaint(_ModePlayer old) =>
      mode != old.mode || light != old.light || dark != old.dark;
}

class _CustomPicker extends StatefulWidget {
  const _CustomPicker({required this.start, required this.close});
  final Color start;
  final VoidCallback close;
  @override
  State<_CustomPicker> createState() => _PickerState();
}

class _PickerState extends State<_CustomPicker> {
  late HSVColor hsv = HSVColor.fromColor(widget.start);
  String get hex => (hsv.toColor().toARGB32() & 0xffffff)
      .toRadixString(16)
      .padLeft(6, '0')
      .toUpperCase();
  late final field = TextEditingController(text: hex);
  final focus = FocusNode();
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) {
        Scrollable.ensureVisible(
          context,
          duration: MediaQuery.disableAnimationsOf(context)
              ? Duration.zero
              : const Duration(milliseconds: 210),
          curve: Curves.easeOut,
          alignmentPolicy: ScrollPositionAlignmentPolicy.keepVisibleAtEnd,
        );
      }
    });
  }

  @override
  void dispose() {
    focus.dispose();
    field.dispose();
    super.dispose();
  }

  void pick(HSVColor color) {
    setState(() {
      hsv = color;
      field.value = TextEditingValue(
        text: hex,
        selection: const TextSelection.collapsed(offset: 6),
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final prefs = Prefs.of(context);
    final actions = Row(
      mainAxisSize: MainAxisSize.min,
      spacing: 8,
      children: [
        TextButton(onPressed: widget.close, child: const Text('取消')),
        FilledButton(
          onPressed: field.text.length != 6
              ? null
              : () {
                  final seed = hsv.toColor().toARGB32();
                  prefs.data['customSeed'] = seed;
                  prefs.data['useCustom'] = true;
                  prefs.set('seed', seed);
                  widget.close();
                },
          child: const Text('应用'),
        ),
      ],
    );
    final editor = Row(
      spacing: 10,
      children: [
        CircleAvatar(backgroundColor: hsv.toColor(), radius: 16),
        Expanded(
          child: TextField(
            controller: field,
            inputFormatters: [
              FilteringTextInputFormatter.allow(RegExp('[0-9a-fA-F]')),
              LengthLimitingTextInputFormatter(6),
            ],
            onChanged: (text) => setState(() {
              if (text.length == 6) {
                hsv = HSVColor.fromColor(
                  Color(int.parse(text, radix: 16) | 0xff000000),
                );
              }
            }),
            decoration: const InputDecoration(
              border: OutlineInputBorder(),
              prefixText: '#',
              labelText: 'HEX',
            ),
          ),
        ),
      ],
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
      child: Column(
        spacing: 6,
        children: [
          Focus(
            focusNode: focus,
            onKeyEvent: (_, event) {
              if (event is KeyUpEvent) return KeyEventResult.ignored;
              final step = HardwareKeyboard.instance.isShiftPressed ? .1 : .01;
              final delta = switch (event.logicalKey) {
                LogicalKeyboardKey.arrowLeft => Offset(-step, 0),
                LogicalKeyboardKey.arrowRight => Offset(step, 0),
                LogicalKeyboardKey.arrowUp => Offset(0, step),
                LogicalKeyboardKey.arrowDown => Offset(0, -step),
                _ => null,
              };
              if (delta == null) return KeyEventResult.ignored;
              pick(
                hsv
                    .withSaturation((hsv.saturation + delta.dx).clamp(0, 1))
                    .withValue((hsv.value + delta.dy).clamp(0, 1)),
              );
              return KeyEventResult.handled;
            },
            child: Semantics(
              label: '饱和度和明度',
              value:
                  '饱和度 ${(hsv.saturation * 100).round()}%，明度 ${(hsv.value * 100).round()}%',
              child: LayoutBuilder(
                builder: (_, box) {
                  void set(Offset position) {
                    focus.requestFocus();
                    pick(
                      hsv
                          .withSaturation(
                            (position.dx / box.maxWidth).clamp(0, 1),
                          )
                          .withValue((1 - position.dy / 132).clamp(0, 1)),
                    );
                  }

                  return MouseRegion(
                    cursor: SystemMouseCursors.precise,
                    child: GestureDetector(
                      onTapDown: (e) => set(e.localPosition),
                      onPanUpdate: (e) => set(e.localPosition),
                      child: ClipRRect(
                        borderRadius: BorderRadius.circular(14),
                        child: SizedBox(
                          height: 132,
                          child: Stack(
                            fit: StackFit.expand,
                            children: [
                              DecoratedBox(
                                decoration: BoxDecoration(
                                  gradient: LinearGradient(
                                    colors: [
                                      Colors.white,
                                      HSVColor.fromAHSV(
                                        1,
                                        hsv.hue,
                                        1,
                                        1,
                                      ).toColor(),
                                    ],
                                  ),
                                ),
                              ),
                              const DecoratedBox(
                                decoration: BoxDecoration(
                                  gradient: LinearGradient(
                                    begin: Alignment.topCenter,
                                    end: Alignment.bottomCenter,
                                    colors: [Colors.transparent, Colors.black],
                                  ),
                                ),
                              ),
                              Positioned(
                                left: box.maxWidth * hsv.saturation - 10,
                                top: 132 * (1 - hsv.value) - 10,
                                width: 20,
                                height: 20,
                                child: DecoratedBox(
                                  decoration: BoxDecoration(
                                    shape: BoxShape.circle,
                                    border: Border.all(
                                      color: Colors.white,
                                      width: 2,
                                    ),
                                    boxShadow: const [
                                      BoxShadow(
                                        color: Colors.black54,
                                        blurRadius: 3,
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  );
                },
              ),
            ),
          ),
          Semantics(
            label: '色相',
            child: Stack(
              alignment: Alignment.center,
              children: [
                Container(
                  height: 20,
                  margin: const EdgeInsets.symmetric(horizontal: 10),
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(10),
                    gradient: LinearGradient(
                      colors: [
                        for (int i = 0; i <= 6; i++)
                          HSVColor.fromAHSV(1, i * 60, 1, 1).toColor(),
                      ],
                    ),
                  ),
                ),
                SliderFeedback(
                  child: Slider(
                    value: hsv.hue,
                    max: 360,
                    activeColor: Colors.transparent,
                    inactiveColor: Colors.transparent,
                    thumbColor: Theme.of(context).colorScheme.primary,
                    onChanged: (v) => pick(hsv.withHue(v)),
                  ),
                ),
              ],
            ),
          ),
          LayoutBuilder(
            builder: (_, b) => b.maxWidth > 340
                ? Row(
                    spacing: 10,
                    children: [
                      Expanded(child: editor),
                      actions,
                    ],
                  )
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.end,
                    children: [editor, actions],
                  ),
          ),
        ],
      ),
    );
  }
}
