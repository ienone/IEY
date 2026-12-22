import 'dart:io' show HttpClient, HttpOverrides, SecurityContext;

import 'package:flutter/foundation.dart'
    show LicenseEntryWithLineBreaks, LicenseRegistry;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'core/catalog.dart';
import 'core/cover_cache.dart';
import 'core/desktop_platform.dart';
import 'core/preferences.dart';
import 'ui/design/cover_image.dart';
import 'ui/design/palette.dart';
import 'ui/design/theme.dart';
import 'ui/shell/home_shell.dart';

// NetworkImage adds per-request headers to the default user-agent. Give its
// shared client an application identity before the first artwork request.
class _IeyHttp extends HttpOverrides {
  @override
  HttpClient createHttpClient(SecurityContext? context) =>
      super.createHttpClient(context)..userAgent = 'IEY';
}

void main() {
  LicenseRegistry.addLicense(() async* {
    yield LicenseEntryWithLineBreaks(const [
      'Material Symbols Rounded',
    ], await rootBundle.loadString('assets/MaterialSymbols-LICENSE.txt'));
  });
  HttpOverrides.global = _IeyHttp();
  runApp(IeyApp(catalog: Catalog()));
}

class IeyApp extends StatefulWidget {
  const IeyApp({super.key, required this.catalog});
  final Catalog catalog;
  @override
  State<IeyApp> createState() => _AppState();
}

class _AppState extends State<IeyApp> {
  static final _scrollBehavior = const MaterialScrollBehavior().copyWith(
    scrollbars: false,
  );
  final prefs = Preferences();
  CoverCache? covers;
  @override
  void initState() {
    super.initState();
    PaintingBinding.instance.imageCache.maximumSizeBytes =
        Preferences.defaultImageCache;
    prefs.load().whenComplete(() {
      if (!mounted) return;
      PaintingBinding.instance.imageCache.maximumSizeBytes = prefs.imageBytes;
      setState(() {
        covers = CoverCache(desktopPlatform.artworkDirectory, prefs.diskBytes);
      });
    });
  }

  @override
  void dispose() {
    covers?.dispose();
    prefs.dispose();
    super.dispose();
  }

  ThemeData theme(Brightness brightness) => ieyTheme(
    brightness,
    seed: prefs.themeSeed,
    second: prefs.appPalette?.second,
    variant: prefs.paletteStyle,
    contrast: prefs[PreferenceFlag.contrast],
    reduced:
        prefs[PreferenceFlag.reduced] ||
        MediaQuery.maybeDisableAnimationsOf(context) == true,
  );
  @override
  Widget build(BuildContext context) => CoverScope(
    disk: covers,
    child: Prefs(
      settings: prefs,
      child: ListenableBuilder(
        listenable: prefs,
        builder: (context, _) => MaterialApp(
          scrollBehavior: _scrollBehavior,
          themeMode: prefs.themeMode,
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(
              disableAnimations:
                  MediaQuery.disableAnimationsOf(context) ||
                  prefs[PreferenceFlag.reduced],
            ),
            child: child!,
          ),
          title: 'IEY',
          debugShowCheckedModeBanner: false,
          localizationsDelegates: GlobalMaterialLocalizations.delegates,
          supportedLocales: const [Locale('zh', 'CN')],
          theme: theme(Brightness.light),
          darkTheme: theme(Brightness.dark),
          home: covers != null
              ? Home(catalog: widget.catalog, prefs: prefs)
              : const SizedBox.shrink(),
        ),
      ),
    ),
  );
}
