import 'dart:math' as math;
import 'dart:ui' show Color;

// Compose Color.kt interpolates in Oklab. IEY's theme and artwork roles are
// sRGB. Use the sRGB matrices from Björn Ottosson's Oklab definition.
// https://bottosson.github.io/posts/oklab/
(double, double, double) _roots(Color color) {
  double linear(double v) =>
      v <= .04045 ? v / 12.92 : math.pow((v + .055) / 1.055, 2.4).toDouble();
  double root(double v) => math.pow(v, 1 / 3).toDouble();
  final r = linear(color.r), g = linear(color.g), b = linear(color.b);
  return (
    root(.4122214708 * r + .5363325363 * g + .0514459929 * b),
    root(.2119034982 * r + .6806995451 * g + .1073969566 * b),
    root(.0883024619 * r + .2817188376 * g + .6299787005 * b),
  );
}

/// The final transform from cube roots of LMS to Oklab is linear, so it
/// cancels with its inverse on the other side of the interpolation.
Color mixColor(Color start, Color end, double fraction) {
  if (fraction <= 0 || start == end) return start;
  if (fraction >= 1) return end;
  final a = _roots(start), b = _roots(end);
  double cube(double u, double v) {
    final w = u + (v - u) * fraction;
    return w * w * w;
  }

  final l = cube(a.$1, b.$1), m = cube(a.$2, b.$2), s = cube(a.$3, b.$3);
  int encode(double v) {
    final channel = v <= .0031308
        ? 12.92 * v
        : 1.055 * math.pow(v, 1 / 2.4) - .055;
    return (channel.clamp(0.0, 1.0) * 255).round();
  }

  return Color.fromARGB(
    (255 * (start.a + (end.a - start.a) * fraction)).round(),
    encode(4.0767416621 * l - 3.3077115913 * m + .2309699292 * s),
    encode(-1.2684380046 * l + 2.6097574011 * m - .3413193965 * s),
    encode(-.0041960863 * l - .7034186147 * m + 1.7076147010 * s),
  );
}

/// Theme.kt chooses the strength from the actual surface, including cover
/// themes whose luminance can differ from the workspace.
Color selectionSurface(Color surface, Color accent) =>
    mixColor(surface, accent, surface.computeLuminance() < .5 ? .15 : .10);
