import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/preferences.dart';
import '../account/restore_notice.dart';
import '../design/theme.dart';
import '../player/now_playing.dart';
import 'page_deck.dart';
import 'sidebar.dart';
import 'window_header.dart';
import 'workspace.dart';

/// One inset for the animated rail, content, and playback bar.
class WorkspaceViewport extends StatelessWidget {
  const WorkspaceViewport({
    super.key,
    required this.navigation,
    required this.feed,
    required this.forward,
    required this.expanded,
    required this.onExpansion,
    required this.sidebarLyrics,
    required this.toolbar,
    required this.child,
  });

  final MusicNavigation navigation;
  final DiscoverFeed feed;
  final VoidCallback forward;
  final bool expanded, sidebarLyrics;
  final ValueChanged<bool> onExpansion;
  final Widget toolbar, child;

  @override
  Widget build(BuildContext context) {
    final workspace = Workspace.of(context);
    final prefs = Prefs.of(context);
    final player = workspace.player;
    final flow = prefs.get('ambient') == 2;
    final colors = Theme.of(context).colorScheme;
    final reserve = player.track != null
        ? NowPlaying.dockHeight(context) + 24
        : 0.0;
    return RailViewport(
      wide: canOpenRail(context, MediaQuery.sizeOf(context).width),
      navigation: navigation,
      feed: feed,
      builder: (rail, content) => ListenableBuilder(
        listenable: player,
        child: WorkspaceFlow(
          enabled: flow,
          moving: !expanded,
          child: Stack(
            fit: StackFit.expand,
            children: [
              // Hit-test the controls first. Only empty header space reaches the window.
              Positioned(
                top: 0,
                left: 0,
                right: 0,
                height: railHeader,
                child: WindowHeader(
                  platform: prefs.platform,
                  back: workspace.back,
                  forward: forward,
                ),
              ),
              content,
            ],
          ),
        ),
        builder: (_, child) => NowPlaying(
          player: player,
          expanded: expanded,
          onExpansion: onExpansion,
          leftInset: rail,
          sidebarLyrics: sidebarLyrics,
          child: child!,
        ),
      ),
      child: Padding(
        padding: const EdgeInsets.only(right: outerEdge, bottom: outerEdge),
        child: Column(
          children: [
            SizedBox(
              height: railHeader,
              child: Padding(
                padding: const EdgeInsets.only(left: 4),
                child: toolbar,
              ),
            ),
            const RestoreNotice(),
            Expanded(
              child: Material(
                color: flow
                    ? colors.surfaceContainerLow.withValues(alpha: .76)
                    : colors.surface,
                borderRadius: BorderRadius.circular(contentRadius),
                clipBehavior: Clip.antiAlias,
                child: PageDeck(
                  key: ValueKey(workspace.session.id),
                  visit: navigation.entry,
                  motion: navigation.motion,
                  inset: reserve,
                  child: Material(
                    type: MaterialType.transparency,
                    clipBehavior: Clip.hardEdge,
                    child: child,
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
