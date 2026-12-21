import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

import '../../core/player.dart';

class DesktopShortcuts extends StatelessWidget {
  const DesktopShortcuts({
    super.key,
    required this.player,
    required this.openSearch,
    required this.openFiles,
    required this.settings,
    required this.back,
    required this.forward,
    required this.escape,
    required this.editing,
    required this.child,
  });
  final Player player;
  final VoidCallback openSearch, openFiles, settings, back, forward, escape;
  final bool editing;
  final Widget child;
  @override
  Widget build(BuildContext context) {
    final mac = Platform.isMacOS;
    return CallbackShortcuts(
      bindings: {
        if (mac)
          const SingleActivator(LogicalKeyboardKey.keyK, control: true):
              openSearch,
        SingleActivator(LogicalKeyboardKey.keyK, meta: mac, control: !mac):
            openSearch,
        SingleActivator(LogicalKeyboardKey.keyO, meta: mac, control: !mac):
            openFiles,
        SingleActivator(LogicalKeyboardKey.comma, meta: mac, control: !mac):
            settings,
        SingleActivator(
          LogicalKeyboardKey.bracketLeft,
          meta: mac,
          control: !mac,
        ): back,
        SingleActivator(
          LogicalKeyboardKey.bracketRight,
          meta: mac,
          control: !mac,
        ): forward,
        const SingleActivator(LogicalKeyboardKey.escape, includeRepeats: false):
            escape,
        if (!editing) ...{
          SingleActivator(
            LogicalKeyboardKey.arrowLeft,
            meta: mac,
            control: !mac,
            includeRepeats: false,
          ): () =>
              player.step(-1),
          SingleActivator(
            LogicalKeyboardKey.arrowRight,
            meta: mac,
            control: !mac,
            includeRepeats: false,
          ): () =>
              player.step(1),
          SingleActivator(
            LogicalKeyboardKey.arrowUp,
            meta: mac,
            control: !mac,
          ): () =>
              player.setVolume((player.volume + .05).clamp(0, 1)),
          SingleActivator(
            LogicalKeyboardKey.arrowDown,
            meta: mac,
            control: !mac,
          ): () =>
              player.setVolume((player.volume - .05).clamp(0, 1)),
          const SingleActivator(
            LogicalKeyboardKey.space,
            includeRepeats: false,
          ): player.toggle,
        },
      },
      child: child,
    );
  }
}
