import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/preferences.dart';
import '../design/artwork_theme.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/palette.dart';
import '../design/text_scale.dart';
import '../shell/workspace.dart';
import 'custom_color_picker.dart';
import 'settings_group.dart';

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
    final t = Theme.of(context);
    final scale = layoutTextScale(context);
    final light = _scheme(p, p.paletteStyle, Brightness.light),
        dark = _scheme(p, p.paletteStyle, Brightness.dark);
    void select(AppPalette? item) {
      setState(() => picking = item == null && !picking);
      if (item != null) p.update({PreferenceFlag.useCustom.name: false, 'seed': item.seed});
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
                      _ModeOption(light, dark, 1, '浅色'),
                      _ModeOption(light, dark, 2, '深色'),
                      _ModeOption(
                        light,
                        dark,
                        0,
                        box.maxWidth < 220 * scale ? '自动' : '跟随系统',
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
          p.toggle(PreferenceFlag.contrast, '高对比度深色主题'),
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
                          _Swatch(item, width, select),
                        _Swatch(null, width, select),
                      ],
                    );
                  },
                ),
              ),
              ExpandingContent(
                child: picking
                    ? CustomColorPicker(
                        start: Color(p.option('customSeed', p.themeSeed)),
                        close: () => setState(() => picking = false),
                      )
                    : const SizedBox.shrink(),
              ),
            ],
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            child: LayoutBuilder(
              builder: (context, box) {
                final inline = box.maxWidth >= 508 * scale;
                final width = box.maxWidth - (inline ? 88 * scale : 0);
                final columns = ((width + 4) / (48 * scale + 4)).floor().clamp(
                  1,
                  5,
                );
                final cell = (width - 4 * (columns - 1)) / columns;
                // AppearancePalette.kt previews the same photo in every style.
                final cover = Workspace.listening(context).player.track?.cover;
                final grid = SizedBox(
                  width: width,
                  child: artworkSamples(
                    cover,
                    (context, seeds) => Wrap(
                      spacing: 4,
                      runSpacing: 4,
                      children: [
                        for (final variant in PaletteStyle.values)
                          _StyleOption(variant, cell, seeds),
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
          p.flagChoice(PreferenceFlag.squareArtist, '宽屏歌手头图', {true: '方形头像', false: '横版图片'}),
          SettingMenu('动态背景', const {
            AmbientMode.player: '仅播放器',
            AmbientMode.app: '整个应用（实验性）',
            AmbientMode.off: '关闭',
          }, p.ambient, (mode) => p.ambient = mode, detail: p.ambient == AmbientMode.app ? '部分页面和转场仍显示纯色背景' : null),
          p.toggle(PreferenceFlag.reduced, '减少动态效果'),
        ]),
      ],
    );
  }
}

ColorScheme _scheme(
  Preferences p,
  PaletteStyle variant,
  Brightness brightness, [
  AppPalette? swatch,
]) => IeyPalette(
  swatch?.seed ?? p.themeSeed,
  variant,
  brightness,
  second: (swatch ?? p.appPalette)?.second,
  contrast: p[PreferenceFlag.contrast],
).scheme;
Duration _duration(BuildContext context) =>
    MediaQuery.disableAnimationsOf(context)
    ? Duration.zero
    : const Duration(milliseconds: 180);

class _ModeOption extends StatelessWidget {
  const _ModeOption(this.light, this.dark, this.index, this.label);
  final ColorScheme light, dark;
  final int index;
  final String label;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final t = Theme.of(context), c = t.colorScheme;
    final duration = _duration(context);
    final active = p.themeMode.index == index;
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
}

class _Swatch extends StatelessWidget {
  const _Swatch(this.item, this.width, this.select);
  final AppPalette? item;
  final double width;
  final ValueChanged<AppPalette?> select;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final t = Theme.of(context), c = t.colorScheme;
    final duration = _duration(context);
    final custom = item == null;
    final title = item?.label ?? '自定义颜色';
    final active = item == p.appPalette;
    final colors = custom
        ? null
        : _scheme(p, p.paletteStyle, t.brightness, item);
    final background = Color(p.option('customSeed', p.themeSeed));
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
            onTap: () => select(item),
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
                                  child: ColoredBox(color: Color(item!.seed)),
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
}

class _StyleOption extends StatelessWidget {
  const _StyleOption(this.variant, this.width, this.samples);
  final PaletteStyle variant;
  final double width;
  final List<int>? samples;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final t = Theme.of(context), c = t.colorScheme;
    final duration = _duration(context);
    final sampled = samples;
    final title = variant.label;
    final colors = sampled == null || sampled.isEmpty
        ? _scheme(p, variant, t.brightness)
        : IeyPalette(
            sampled.first,
            variant,
            t.brightness,
            second: sampled.length > 1 ? sampled[1] : null,
            contrast: p[PreferenceFlag.contrast],
          ).scheme;
    final active = variant == p.paletteStyle;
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
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 5),
              child: Center(
                child: Wrap(
                  alignment: WrapAlignment.center,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  spacing: 7,
                  runSpacing: 3,
                  children: children,
                ),
              ),
            ),
          ),
        ),
      ),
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
