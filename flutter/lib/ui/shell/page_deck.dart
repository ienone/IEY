import 'package:flutter/foundation.dart' show setEquals;
import 'package:flutter/physics.dart';
import 'package:material_ui/material_ui.dart';

import '../design/theme.dart';
import '../player/now_playing.dart' show DockShade;
import 'workspace.dart';

part 'shared_art.dart';

/// The page and its dock fade must resolve the same animated artwork theme.
class ArtworkPageSurface extends StatelessWidget {
  const ArtworkPageSurface({super.key, required this.child});
  final Widget child;
  static const pages = {
    'artist',
    'artist_albums',
    'artist_songs',
    'album',
    'playlist',
  };

  @override
  Widget build(BuildContext context) {
    final inset = PageInsets.bottom(context);
    return Material(
      color: Theme.of(context).colorScheme.surface,
      animationDuration: Duration.zero,
      child: Stack(
        fit: StackFit.expand,
        children: [
          child,
          if (inset > 0) DockShade(reserved: inset),
        ],
      ),
    );
  }
}

/// PageNavigation.kt. Fade through the opaque surface, without compositing
/// two full-window textures. Only keep the old subtree for the 80 ms exit.
class PageDeck extends StatefulWidget {
  const PageDeck({
    super.key,
    required this.visit,
    required this.motion,
    required this.inset,
    required this.child,
  });
  final PageVisit visit;
  final PageMotion motion;
  final Widget child;
  final double inset;
  @override
  State<PageDeck> createState() => _DeckState();
}

class _DeckState extends State<PageDeck> with SingleTickerProviderStateMixin {
  static final travel = SpringSimulation(
    Springs.expressiveFastSpatial,
    0,
    1,
    0,
  );
  static final corners = SpringSimulation(
    Springs.expressiveDefaultSpatial,
    0,
    1,
    0,
  );
  late final clock = AnimationController(vsync: this, value: 1)
    ..addListener(release);
  PageDeck? previous;
  final slots = <_ArtSlot>{};
  List<_Flight> flights = const [];

  void matchArt(PageVisit before, PageVisit after) {
    final page = widget.motion == PageMotion.back ? before.page : after.page;
    final id = page.args['id'];
    final songs = page.kind == 'new';
    if (!songs &&
        !(id is int && (page.kind == 'playlist' || page.kind == 'album'))) {
      return;
    }
    Map<(int, bool), _Slot> slotsOf(PageVisit visit) {
      final result = <(int, bool), _Slot>{};
      for (final slot in slots) {
        final art = slot.widget;
        if (slot.visit != visit ||
            art.kind != page.kind ||
            !songs && art.id != id) {
          continue;
        }
        final measured = slot.measure();
        if (measured != null) result[(art.id, art.title != null)] = measured;
      }
      return result;
    }

    final source = slotsOf(before);
    if (source.isEmpty) return;
    var attempts = 0;
    void match(Duration _) {
      if (!mounted || widget.visit != after || reduced || clock.isCompleted) {
        return;
      }
      final target = slotsOf(after);
      if (target.isEmpty) {
        if (++attempts < 3 && time < 80) {
          WidgetsBinding.instance.addPostFrameCallback(match);
        }
        return;
      }
      setState(
        () => flights = [
          for (final entry in source.entries)
            if (target[entry.key] case final dest?)
              (source: entry.value, destination: dest),
        ],
      );
    }

    WidgetsBinding.instance.addPostFrameCallback(match);
  }

  bool reduced = false;
  double get time => (clock.duration?.inMilliseconds ?? 500) * clock.value;
  void release() {
    if (flights.isNotEmpty && clock.isCompleted) {
      setState(() => flights = const []);
    }
    if (previous != null && time >= 80) setState(() => previous = null);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) {
      previous = null;
      flights = const [];
      clock.value = 1;
    }
  }

  @override
  void didUpdateWidget(PageDeck old) {
    super.didUpdateWidget(old);
    if (old.visit == widget.visit || reduced) return;
    flights = const [];
    if (previous?.visit == widget.visit) {
      previous = null;
      flights = const [];
      clock.value = 1;
      return;
    }
    // A second click before reveal replaces the still-invisible destination.
    if (previous != null) return;
    if (!widget.motion.tab) matchArt(old.visit, widget.visit);
    previous = old;
    clock.duration = Duration(milliseconds: widget.motion.tab ? 240 : 520);
    clock.forward(from: 0);
  }

  @override
  void dispose() {
    clock.dispose();
    super.dispose();
  }

  Widget layer(
    PageDeck page,
    Workspace workspace,
    Color surface, {
    required bool exiting,
  }) {
    final underDock = const {
      'home',
      'mine',
      'settings',
      'daily',
      'dates',
      'past',
      'discovery',
      'discover',
      'recommended',
      'search',
      ...ArtworkPageSurface.pages,
      'new',
      'recent',
      'userplaylists',
      'artists',
      'albums',
      'cloud',
      'listener',
      'record',
      'single',
      'similar',
      'releases',
      'smart',
      'local',
      'local_history',
      'likes',
    }.contains(page.visit.page.kind);
    final inset = underDock ? page.inset : 0.0;
    return AnimatedBuilder(
      key: ObjectKey(page.visit),
      animation: clock,
      child: IgnorePointer(
        ignoring: exiting,
        child: ExcludeFocus(
          excluding: exiting,
          child: ExcludeSemantics(
            excluding: exiting,
            child: workspace.at(
              page.visit,
              PageStorage(
                bucket: page.visit.storage,
                child: PageInsets(
                  dock: inset,
                  child: Padding(
                    padding: EdgeInsets.only(bottom: page.inset - inset),
                    child: _MountedVisit(visit: page.visit, child: page.child),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
      builder: (context, child) {
        final ms = time;
        final motion = widget.motion;
        final done = clock.isCompleted;
        final visible = exiting || ms >= 80;
        final tab = const Cubic(0, 0, .2, 1).transform((ms / 240).clamp(0, 1));
        final position = done
            ? 1.0
            : motion.tab
            ? tab
            : travel.x(ms / 1000);
        final radius = done
            ? 1.0
            : motion.tab
            ? tab
            : corners.x(ms / 1000);
        final x =
            24 *
            (exiting ? motion.exit * position : motion.enter * (1 - position));
        final r = 24 * (exiting ? radius : 1 - radius).clamp(0.0, 1.0);
        // The preceding chart on back and the following songs on push
        // follow the same vertical offset as the matched rows.
        final group = flights.firstOrNull;
        final dy = !exiting && group != null && group.source.art.kind == 'new'
            ? (group.source.rect.top - group.destination.rect.top) *
                  (1 - radius)
            : 0.0;
        final veil = exiting
            ? const Cubic(.4, 0, 1, 1).transform((ms / 80).clamp(0, 1))
            : 1 -
                  const Cubic(
                    0,
                    0,
                    .2,
                    1,
                  ).transform(((ms - 80) / 145).clamp(0, 1));
        return Offstage(
          offstage: !visible,
          child: Transform.translate(
            offset: Offset(x, dy),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(r),
              clipBehavior: r > 0 ? Clip.antiAlias : Clip.none,
              child: Stack(
                fit: StackFit.expand,
                children: [
                  child!,
                  if (veil > 0)
                    IgnorePointer(
                      child: ColoredBox(color: surface.withValues(alpha: veil)),
                    ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final color = Theme.of(context).colorScheme.surface;
    return _FlightLayer(
      hidden: {
        for (final f in flights) ...[f.source.token, f.destination.token],
      },
      // Keep the semantics boundary mounted while the outgoing page is
      // excluded and the incoming page is still being laid out offstage.
      child: Semantics(
        container: true,
        explicitChildNodes: true,
        child: Stack(
          fit: StackFit.expand,
          children: [
            if (previous case final page?) layer(page, w, color, exiting: true),
            layer(widget, w, color, exiting: false),
            for (final f in flights) _FlyingArt(f, clock),
            if (widget.inset > 0 &&
                !ArtworkPageSurface.pages.contains(widget.visit.page.kind))
              DockShade(reserved: widget.inset),
          ],
        ),
      ),
    );
  }
}

class _MountedVisit extends StatefulWidget {
  const _MountedVisit({required this.visit, required this.child});
  final PageVisit visit;
  final Widget child;
  @override
  State<_MountedVisit> createState() => _MountedVisitState();
}

class _MountedVisitState extends State<_MountedVisit> {
  @override
  void initState() {
    super.initState();
    widget.visit.attach();
  }

  @override
  void dispose() {
    widget.visit.detach();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
