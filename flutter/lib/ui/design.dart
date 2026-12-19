import 'package:material_ui/material_ui.dart';

ThemeData ieyTheme(Brightness brightness) {
  final colors = ColorScheme.fromSeed(
    seedColor: const Color(0xff277d5f),
    brightness: brightness,
  );
  return ThemeData(
    colorScheme: colors,
    typography: Typography.material2025(
      platform: TargetPlatform.macOS,
      colorScheme: colors,
    ),
    scaffoldBackgroundColor: colors.surfaceContainerLow,
    iconButtonTheme: const IconButtonThemeData(
      variant: StyleVariant.material3Expressive,
    ),
    filledButtonTheme: const FilledButtonThemeData(
      variant: StyleVariant.material3Expressive,
    ),
    tooltipTheme: const TooltipThemeData(
      waitDuration: Duration(milliseconds: 450),
    ),
  );
}

String timeLabel(int ms) =>
    '${ms ~/ 60000}:${(ms ~/ 1000 % 60).toString().padLeft(2, "0")}';

class Artwork extends StatelessWidget {
  const Artwork(this.url, {super.key, required this.size, this.radius = 12});
  final String? url;
  final double size, radius;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final fallback = ColoredBox(
      color: colors.secondaryContainer,
      child: Icon(
        Icons.music_note_rounded,
        color: colors.onSecondaryContainer,
        size: size * .48,
      ),
    );
    final pixels = (size * MediaQuery.devicePixelRatioOf(context)).ceil().clamp(
      64,
      640,
    );
    final safe = Uri.tryParse(url ?? '');
    final src =
        safe != null &&
            safe.hasAuthority &&
            ['http', 'https'].contains(safe.scheme)
        ? safe.replace(
            scheme: 'https',
            queryParameters: {
              ...safe.queryParameters,
              'param': '${pixels}y$pixels',
            },
          )
        : null;
    return ClipRRect(
      borderRadius: BorderRadius.circular(radius),
      child: SizedBox.square(
        dimension: size,
        child: src == null
            ? fallback
            : Image.network(
                src.toString(),
                fit: BoxFit.cover,
                cacheWidth: pixels,
                errorBuilder: (_, _, _) => fallback,
              ),
      ),
    );
  }
}

class Busy extends StatelessWidget {
  const Busy({super.key});
  @override
  Widget build(BuildContext context) => Center(
    child: MediaQuery.disableAnimationsOf(context)
        ? const Text('加载中…')
        : const LoadingIndicator(semanticsLabel: '加载中'),
  );
}

class Notice extends StatelessWidget {
  const Notice(this.message, {super.key, this.action, this.onTap});
  final String message;
  final String? action;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Wrap(
        alignment: WrapAlignment.center,
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 14,
        children: [
          Text(message, style: Theme.of(context).textTheme.bodyLarge),
          if (action != null)
            FilledButton.tonal(onPressed: onTap, child: Text(action!)),
        ],
      ),
    ),
  );
}
