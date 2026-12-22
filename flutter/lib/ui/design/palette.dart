import 'package:libmonet/material_color_utilities.dart' as mcu;
import 'package:material_ui/material_ui.dart';

import '../../core/preferences.dart';
import 'cmf_scheme.dart';

enum AppPalette {
  leaf('嫩绿', 0xff82a443, 0xffdb9252),
  bamboo('竹青', 0xff388563, 0xffba6b87, 0xff91a447),
  lagoon('湖青', 0xff079caa, 0xffcd7258),
  ocean('海蓝', 0xff397dc3, 0xffd38b47, 0xff268c8c),
  indigo('靛蓝', 0xff5459bd, 0xffd58a91),
  iris('鸢紫', 0xff8963b5, 0xff369e93, 0xffb96d97),
  rose('蔷薇', 0xffc44584, 0xff538eb9),
  coral('珊瑚', 0xffd65145, 0xff499791),
  apricot('杏橙', 0xffc77947, 0xff3a8ea6, 0xffad6d7e),
  amber('琥珀', 0xffbd910d, 0xff8067b3);

  const AppPalette(this.label, this.seed, this.second, [this.third]);
  final String label;
  final int seed, second;
  final int? third;
}

enum PaletteStyle {
  cmf('CMF'),
  fidelity('原调', mcu.Variant.fidelity),
  content('邻近', mcu.Variant.content),
  expressive('表现', mcu.Variant.expressive),
  vibrant('鲜明', mcu.Variant.vibrant),
  tonalSpot('柔和', mcu.Variant.tonalSpot),
  neutral('淡雅', mcu.Variant.neutral),
  monochrome('黑白', mcu.Variant.monochrome),
  rainbow('彩虹', mcu.Variant.rainbow),
  fruitSalad('果彩', mcu.Variant.fruitSalad);

  const PaletteStyle(this.label, [this.variant]);
  final String label;
  final mcu.Variant? variant;
}

extension ThemePreferences on Preferences {
  int get themeSeed => option('seed', AppPalette.ocean.seed);

  // A custom RGB can equal a preset's first seed without including the
  // preset's companion color. Keep the choice separate as in AppearanceSettings.kt.
  AppPalette? get appPalette => this[PreferenceFlag.useCustom]
      ? null
      : AppPalette.values.where((p) => p.seed == themeSeed).firstOrNull;
  PaletteStyle get paletteStyle =>
      PaletteStyle.values.where((p) => p.label == get('style')).firstOrNull ??
      PaletteStyle.cmf;
}

// PaletteColors.kt uses MaterialKolor's 2025 spec for Vibrant, Expressive,
// Tonal Spot and Neutral. The other single-seed variants keep the 2021 rules.
class IeyPalette {
  IeyPalette._(
    int seed,
    int? second,
    PaletteStyle style,
    bool dark,
    bool contrast,
  ) : roles = style == PaletteStyle.cmf
          ? CmfScheme(seed, second, dark, contrast)
          : mcu.DynamicScheme.fromPalettesOrKeyColors(
              sourceColorHct: mcu.Hct.fromInt(seed),
              isDark: dark,
              variant: style.variant!,
              specVersion: mcu.SpecVersion.spec2025,
              contrastLevel: contrast ? .5 : 0,
            );

  // Share the expensive role resolution between the app, its settings tiles
  // and the custom picker. Artwork has its own bounded asynchronous cache.
  static final _cache = <(int, int?, PaletteStyle, bool, bool), IeyPalette>{};

  factory IeyPalette(
    int seed,
    PaletteStyle style,
    Brightness brightness, {
    int? second,
    bool contrast = false,
  }) {
    final dark = brightness == Brightness.dark;
    final key = (
      seed,
      style == PaletteStyle.cmf ? second : null,
      style,
      dark,
      dark && contrast,
    );
    final result =
        _cache.remove(key) ?? IeyPalette._(seed, key.$2, style, dark, key.$5);
    if (_cache.length >= 48) _cache.remove(_cache.keys.first);
    return _cache[key] = result;
  }

  final mcu.DynamicScheme roles;
  late final ColorScheme scheme = _resolve();

  ColorScheme _resolve() {
    final black = roles.isDark && roles.contrastLevel > 0;
    final expressive = roles.variant == mcu.Variant.expressive && roles.isDark
        ? _expressiveDark(roles)
        : null;
    // MaterialKolor uses the tonal palette's yellow correction for tone 99.
    final yellow =
        !roles.isDark &&
            roles is! CmfScheme &&
            roles.specVersion == mcu.SpecVersion.spec2025 &&
            mcu.Hct.isYellow(roles.neutralPalette.hue)
        ? roles.neutralPalette.tone(99)
        : null;
    return ColorScheme(
      brightness: roles.isDark ? Brightness.dark : Brightness.light,
      primary: Color(expressive?.primary ?? roles.primary),
      onPrimary: Color(expressive?.onPrimary ?? roles.onPrimary),
      primaryContainer: Color(expressive?.container ?? roles.primaryContainer),
      onPrimaryContainer: Color(
        expressive?.onContainer ?? roles.onPrimaryContainer,
      ),
      inversePrimary: Color(roles.inversePrimary),
      primaryFixed: Color(roles.primaryFixed),
      primaryFixedDim: Color(roles.primaryFixedDim),
      onPrimaryFixed: Color(roles.onPrimaryFixed),
      onPrimaryFixedVariant: Color(roles.onPrimaryFixedVariant),
      secondary: Color(roles.secondary),
      onSecondary: Color(roles.onSecondary),
      secondaryContainer: Color(roles.secondaryContainer),
      onSecondaryContainer: Color(roles.onSecondaryContainer),
      secondaryFixed: Color(roles.secondaryFixed),
      secondaryFixedDim: Color(roles.secondaryFixedDim),
      onSecondaryFixed: Color(roles.onSecondaryFixed),
      onSecondaryFixedVariant: Color(roles.onSecondaryFixedVariant),
      tertiary: Color(roles.tertiary),
      onTertiary: Color(roles.onTertiary),
      tertiaryContainer: Color(roles.tertiaryContainer),
      onTertiaryContainer: Color(roles.onTertiaryContainer),
      tertiaryFixed: Color(roles.tertiaryFixed),
      tertiaryFixedDim: Color(roles.tertiaryFixedDim),
      onTertiaryFixed: Color(roles.onTertiaryFixed),
      onTertiaryFixedVariant: Color(roles.onTertiaryFixedVariant),
      error: Color(roles.error),
      onError: Color(roles.onError),
      errorContainer: Color(roles.errorContainer),
      onErrorContainer: Color(roles.onErrorContainer),
      surface: black ? Colors.black : Color(yellow ?? roles.surface),
      onSurface: Color(roles.onSurface),
      surfaceDim: black ? Colors.black : Color(roles.surfaceDim),
      surfaceBright: Color(yellow ?? roles.surfaceBright),
      surfaceContainerLowest: black
          ? Colors.black
          : Color(roles.surfaceContainerLowest),
      surfaceContainerLow: black
          ? Colors.black
          : Color(roles.surfaceContainerLow),
      surfaceContainer: Color(roles.surfaceContainer),
      surfaceContainerHigh: Color(roles.surfaceContainerHigh),
      surfaceContainerHighest: Color(roles.surfaceContainerHighest),
      onSurfaceVariant: Color(roles.onSurfaceVariant),
      surfaceTint: Color(expressive?.primary ?? roles.surfaceTint),
      inverseSurface: Color(roles.inverseSurface),
      onInverseSurface: Color(roles.inverseOnSurface),
      outline: Color(roles.outline),
      outlineVariant: Color(roles.outlineVariant),
      scrim: Color(roles.scrim),
      shadow: Color(roles.shadow),
    );
  }

  // Preset third colors only affect CMF. Keep the stops stable when other
  // playback state rebuilds Shell's workspace.
  final _stops = <int?, List<Color>>{};
  List<Color> stops({int? third}) => _stops.putIfAbsent(
    roles is CmfScheme ? third : null,
    () => _resolveStops(third),
  );

  List<Color> _resolveStops(int? third) {
    final dark = roles.isDark;
    final thirdPalette = roles is CmfScheme
        ? (third == null
              ? roles.primaryPalette
              : mcu.TonalPalette.fromInt(third))
        : roles.secondaryPalette;
    return [
      Color(roles.primaryPalette.tone(dark ? 20 : 92)),
      Color(roles.tertiaryPalette.tone(dark ? 19 : 91)),
      Color(thirdPalette.tone(dark ? 12 : 96)),
      Color(roles.neutralPalette.tone(dark ? 5 : 99)),
    ];
  }
}

// MaterialKolor 6.1 picks the *lowest* tone reaching the requested
// chroma for the dark Expressive container. libmonet 1.2 searches from
// the light end instead. Reuse its contrast and foreground calculations.
({int primary, int onPrimary, int container, int onContainer}) _expressiveDark(
  mcu.DynamicScheme scheme,
) {
  final palette = scheme.primaryPalette;
  final minTone = chromaEdge(palette, light: false).clamp(30.0, 93.0);
  final maxTone = chromaEdge(
    palette,
    light: true,
  ).clamp(0.0, mcu.Hct.isCyan(palette.hue) ? 88.0 : 98.0);
  const spec = mcu.ColorSpec2025();
  final container = spec.primaryContainer.copyWith(tone: (_) => minTone);
  final base = spec.primary.copyWith(tone: (_) => maxTone);
  final primary = mcu.DynamicColor(
    name: base.name,
    palette: base.palette,
    isBackground: true,
    tone: base.tone,
    background: base.background,
    contrastCurve: base.contrastCurve,
    toneDeltaPair: (_) => mcu.ToneDeltaPair(
      roleA: container,
      roleB: base,
      delta: 5,
      polarity: .relativeLighter,
      constraint: .farther,
    ),
  );
  int on(mcu.DynamicColor color, mcu.DynamicColor bg) => mcu.DynamicColor(
    name: color.name,
    palette: color.palette,
    background: (_) => bg,
    contrastCurve: color.contrastCurve,
  ).getArgb(scheme);
  return (
    primary: primary.getArgb(scheme),
    onPrimary: on(spec.onPrimary, primary),
    container: container.getArgb(scheme),
    onContainer: on(spec.onPrimaryContainer, container),
  );
}
