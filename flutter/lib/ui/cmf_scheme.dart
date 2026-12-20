/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Adapted for Dart from SchemeCmf.kt and ColorSpec2026.kt (MaterialKolor 6.1).
// Only the phone roles used by PaletteColors.kt are required here.
import 'package:libmonet/material_color_utilities.dart' as mcu;

// Search in one direction for the first tone that can display this chroma.
// This also handles hues that never quite reach the requested chroma.
double chromaEdge(mcu.TonalPalette palette, {required bool light}) {
  var best = 0.0, chroma = 0.0;
  for (var i = 0.0; i <= 100 && chroma < palette.chroma; i++) {
    final t = light ? 100.0 - i : i;
    final candidate = palette.getHct(t).chroma;
    if (candidate > chroma) {
      chroma = candidate;
      best = t;
    }
  }
  return best;
}

double _errorHue(double primary, double tertiary) => switch (primary) {
  <= 8 =>
    tertiary <= 24
        ? 28
        : tertiary <= 32
        ? 16
        : 20,
  <= 16 =>
    tertiary <= 24
        ? 32
        : tertiary <= 32
        ? 20
        : 24,
  <= 20 =>
    tertiary <= 28
        ? 32
        : tertiary <= 32
        ? 24
        : 28,
  <= 28 => tertiary <= 24 ? 32 : 16,
  <= 32 =>
    tertiary <= 20
        ? 24
        : tertiary <= 28
        ? 16
        : 20,
  <= 40 => tertiary > 20 && tertiary <= 28 ? 16 : 24,
  <= 152 => tertiary > 24 && tertiary <= 36 ? 20 : 32,
  <= 272 => tertiary > 20 && tertiary <= 28 ? 16 : 24,
  _ => tertiary > 12 && tertiary <= 28 ? 32 : 16,
};

const _container = mcu.ContrastCurve(1.5, 1.5, 3, 5.5);
const _accent = mcu.ContrastCurve(4.5, 4.5, 7, 11);
const _foreground = mcu.ContrastCurve(6, 6, 7, 11);
const _strong = mcu.ContrastCurve(7, 7, 11, 21);

/// CMF keeps the original primary and, when present, the second seed.
/// The 2026 roles use the same contrast and tone-delta solver as 2025.
class CmfScheme extends mcu.DynamicScheme {
  factory CmfScheme(int seed, int? second, bool dark, bool contrast) {
    final a = mcu.Hct.fromInt(seed);
    final b = second == null || second == seed ? null : mcu.Hct.fromInt(second);
    final neutral = mcu.TonalPalette.fromHueAndChroma(a.hue, a.chroma * .2);
    return CmfScheme._(
      a,
      b?.tone ?? a.tone,
      dark,
      contrast,
      primary: mcu.TonalPalette.fromHct(a),
      secondary: mcu.TonalPalette.fromHueAndChroma(a.hue, a.chroma * .5),
      tertiary: b == null
          ? mcu.TonalPalette.fromHueAndChroma(a.hue, a.chroma * .75)
          : mcu.TonalPalette.fromHct(b),
      neutral: neutral,
      error: mcu.TonalPalette.fromHueAndChroma(
        _errorHue(a.hue, b?.hue ?? a.hue),
        a.chroma < 50 ? 50 : a.chroma,
      ),
    );
  }

  CmfScheme._(
    mcu.Hct first,
    this._tertiaryTone,
    bool dark,
    bool contrast, {
    required mcu.TonalPalette primary,
    required mcu.TonalPalette secondary,
    required mcu.TonalPalette tertiary,
    required mcu.TonalPalette neutral,
    required mcu.TonalPalette error,
  }) : super.fromPalettesOrKeyColors(
         isDark: dark,
         contrastLevel: contrast ? .5 : 0,
         specVersion: mcu.SpecVersion.spec2025,
         sourceColorHct: first,
         primaryPalette: primary,
         secondaryPalette: secondary,
         tertiaryPalette: tertiary,
         neutralPalette: neutral,
         neutralVariantPalette: neutral,
         errorPalette: error,
       );

  final double _tertiaryTone;
  mcu.DynamicColor _surface(double level, [double chroma = 1]) =>
      mcu.DynamicColor(
        name: 'surface',
        palette: (_) => neutralPalette,
        tone: (_) => level,
        isBackground: true,
        chromaMultiplier: (_) => chroma,
      );
  late final _highest = _surface(isDark ? 18 : 87, 1.7);
  late final _inverse = _surface(isDark ? 98 : 4, 1.7);

  int _on(
    mcu.TonalPalette palette,
    mcu.DynamicColor background,
    mcu.ContrastCurve curve, [
    double chroma = 1,
  ]) => getArgb(
    mcu.DynamicColor(
      name: 'on',
      palette: (_) => palette,
      background: (_) => background,
      contrastCurve: (_) => curve,
      chromaMultiplier: (_) => chroma,
    ),
  );

  @override
  late final int surface = getArgb(_surface(isDark ? 4 : 98));
  @override
  late final int surfaceDim = isDark ? surface : getArgb(_highest);
  @override
  late final int surfaceBright = isDark ? getArgb(_highest) : surface;
  @override
  late final int surfaceContainerLowest = getArgb(_surface(isDark ? 0 : 100));
  @override
  late final int surfaceContainerLow = getArgb(_surface(isDark ? 6 : 96, 1.25));
  @override
  late final int surfaceContainer = getArgb(_surface(isDark ? 9 : 94, 1.4));
  @override
  late final int surfaceContainerHigh = getArgb(
    _surface(isDark ? 12 : 92, 1.5),
  );
  @override
  late final int surfaceContainerHighest = getArgb(
    _surface(isDark ? 15 : 90, 1.7),
  );
  @override
  late final int inverseSurface = getArgb(_inverse);
  @override
  late final int inverseOnSurface = _on(neutralPalette, _inverse, _strong);
  @override
  late final int onSurface = _on(
    neutralPalette,
    _highest,
    isDark
        ? const mcu.ContrastCurve(11, 11, 21, 21)
        : const mcu.ContrastCurve(9, 9, 11, 21),
    1.7,
  );
  @override
  late final int onSurfaceVariant = _on(
    neutralPalette,
    _highest,
    isDark ? _foreground : _accent,
    1.7,
  );
  @override
  late final int outline = _on(
    neutralPalette,
    _highest,
    const mcu.ContrastCurve(3, 3, 4.5, 7),
    1.7,
  );
  @override
  late final int outlineVariant = _on(
    neutralPalette,
    _highest,
    _container,
    1.7,
  );
  @override
  late final int inversePrimary = getArgb(
    mcu.DynamicColor(
      name: 'inverse_primary',
      palette: (_) => primaryPalette,
      background: (_) => _inverse,
      contrastCurve: (_) => _foreground,
      tone: (_) => chromaEdge(primaryPalette, light: true),
    ),
  );
  @override
  int get surfaceTint => primary;

  // Fixed colors start at the light, normal-contrast container's tone.
  // Keep the fixed-dim role five tones below it in both appearances.
  _Group _group(
    mcu.TonalPalette palette,
    double level,
    double fill,
    double lightFill,
  ) {
    mcu.DynamicColor background(
      String name,
      double tone, {
      mcu.DynamicColor? darkerThan,
    }) {
      late final mcu.DynamicColor role;
      role = mcu.DynamicColor(
        name: name,
        palette: (_) => palette,
        tone: (_) => tone,
        isBackground: true,
        background: (_) => _highest,
        contrastCurve: (_) => contrastLevel > 0 ? _container : null,
        toneDeltaPair: darkerThan == null
            ? null
            : (_) => mcu.ToneDeltaPair(
                roleA: role,
                roleB: darkerThan,
                delta: 5,
                polarity: .darker,
                constraint: .exact,
              ),
      );
      return role;
    }

    final container = background('container', fill);
    late final mcu.DynamicColor main;
    main = mcu.DynamicColor(
      name: 'main',
      palette: (_) => palette,
      tone: (_) => level,
      isBackground: true,
      background: (_) => _highest,
      contrastCurve: (_) => _accent,
      toneDeltaPair: (_) => mcu.ToneDeltaPair(
        roleA: container,
        roleB: main,
        delta: 5,
        polarity: .relativeLighter,
        constraint: .farther,
      ),
    );
    final fixed = background('fixed', lightFill);
    final dim = background('accent_fixed_dim', lightFill, darkerThan: fixed);
    final labelBackground = fixed.getTone(this) > 57 ? dim : fixed;
    return (
      main: getArgb(main),
      onMain: _on(palette, main, _foreground),
      container: getArgb(container),
      onContainer: _on(palette, container, _foreground),
      fixed: getArgb(fixed),
      dim: getArgb(dim),
      onFixed: _on(palette, labelBackground, _strong),
      variant: _on(palette, labelBackground, _accent),
    );
  }

  static double _fill(double tone, double lower) =>
      tone > 55 ? tone.clamp(61.0, 90.0) : tone.clamp(lower, 49.0);

  late final _primary = _group(
    primaryPalette,
    sourceColorHct.chroma <= 12 ? (isDark ? 80 : 40) : sourceColorHct.tone,
    !isDark && sourceColorHct.chroma <= 12
        ? 90
        : _fill(sourceColorHct.tone, 30),
    sourceColorHct.chroma <= 12 ? 90 : _fill(sourceColorHct.tone, 30),
  );
  late final _secondary = () {
    final high = chromaEdge(secondaryPalette, light: true);
    final level = isDark ? chromaEdge(secondaryPalette, light: false) : high;
    return _group(
      secondaryPalette,
      level,
      isDark ? level.clamp(20.0, 49.0) : high.clamp(61.0, 90.0),
      high.clamp(61.0, 90.0),
    );
  }();
  late final _tertiary = _group(
    tertiaryPalette,
    _tertiaryTone,
    _fill(_tertiaryTone, 20),
    _fill(_tertiaryTone, 20),
  );
  late final _error = () {
    final high = chromaEdge(errorPalette, light: true);
    return _group(
      errorPalette,
      high,
      isDark ? chromaEdge(errorPalette, light: false) : high,
      high,
    );
  }();

  @override
  int get primary => _primary.main;
  @override
  int get onPrimary => _primary.onMain;
  @override
  int get primaryContainer => _primary.container;
  @override
  int get onPrimaryContainer => _primary.onContainer;
  @override
  int get primaryFixed => _primary.fixed;
  @override
  int get primaryFixedDim => _primary.dim;
  @override
  int get onPrimaryFixed => _primary.onFixed;
  @override
  int get onPrimaryFixedVariant => _primary.variant;

  @override
  int get secondary => _secondary.main;
  @override
  int get onSecondary => _secondary.onMain;
  @override
  int get secondaryContainer => _secondary.container;
  @override
  int get onSecondaryContainer => _secondary.onContainer;
  @override
  int get secondaryFixed => _secondary.fixed;
  @override
  int get secondaryFixedDim => _secondary.dim;
  @override
  int get onSecondaryFixed => _secondary.onFixed;
  @override
  int get onSecondaryFixedVariant => _secondary.variant;

  @override
  int get tertiary => _tertiary.main;
  @override
  int get onTertiary => _tertiary.onMain;
  @override
  int get tertiaryContainer => _tertiary.container;
  @override
  int get onTertiaryContainer => _tertiary.onContainer;
  @override
  int get tertiaryFixed => _tertiary.fixed;
  @override
  int get tertiaryFixedDim => _tertiary.dim;
  @override
  int get onTertiaryFixed => _tertiary.onFixed;
  @override
  int get onTertiaryFixedVariant => _tertiary.variant;

  @override
  int get error => _error.main;
  @override
  int get onError => _error.onMain;
  @override
  int get errorContainer => _error.container;
  @override
  int get onErrorContainer => _error.onContainer;
}

typedef _Group = ({
  int main,
  int onMain,
  int container,
  int onContainer,
  int fixed,
  int dim,
  int onFixed,
  int variant,
});
