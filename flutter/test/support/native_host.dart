import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/ui/shell/window_header.dart';

// RunnerTests exercise AppKit and MediaPlayer with no account, files or audio.
void main() {
  WidgetsFlutterBinding.ensureInitialized();
  const MethodChannel('studio.iey.music/window_test')
      .setMethodCallHandler((_) async {
        await WidgetsBinding.instance.endOfFrame;
        return true;
      });
  runApp(
    Directionality(
      textDirection: TextDirection.ltr,
      child: Stack(
        children: [
          Positioned(
            top: 0,
            left: 0,
            right: 0,
            height: WindowHeader.height,
            child: WindowHeader(platform: desktopPlatform, back: () {}),
          ),
        ],
      ),
    ),
  );
}
