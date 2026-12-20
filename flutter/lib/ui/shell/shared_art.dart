part of 'page_deck.dart';

/// Bounds are measured in each visit's own coordinate system, below the
/// horizontal slide. Only the two matching slots disappear during a flight.
class SharedArt extends StatefulWidget {
  const SharedArt(
    this.kind,
    this.id, {
    super.key,
    required this.child,
    this.bounds,
    this.title,
    this.style,
  });
  final String kind;
  final int id;
  final Widget child;
  final GlobalKey? bounds;
  final String? title;
  final TextStyle? style;
  @override
  State<SharedArt> createState() => _ArtSlot();
}

class _ArtSlot extends State<SharedArt> {
  final identity = Object();
  _DeckState? host;
  PageVisit? visit;
  BuildContext? root;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final next = context.findAncestorStateOfType<_DeckState>();
    if (next != host) {
      host?.slots.remove(this);
      host = next;
      host?.slots.add(this);
    }
    visit = Workspace.of(context).entry;
    root = context.getElementForInheritedWidgetOfExactType<PageInsets>();
  }

  @override
  void dispose() {
    host?.slots.remove(this);
    super.dispose();
  }

  _Slot? measure() {
    final base = root?.findRenderObject();
    final box = (widget.bounds?.currentContext ?? context).findRenderObject();
    if (base is! RenderBox ||
        box is! RenderBox ||
        !box.attached ||
        !box.hasSize ||
        box.size.isEmpty) {
      return null;
    }
    final origin = box.localToGlobal(Offset.zero, ancestor: base);
    final rect = origin & box.size;
    // The fourth row of Discover can be just below the dock. It still
    // needs to travel with its neighbours when they lift into the list.
    final area =
        Offset.zero &
        (widget.kind == 'new'
            ? Size(base.size.width, base.size.height + 2 * rect.height)
            : base.size);
    if (!rect.isFinite || !area.contains(rect.center)) {
      return null;
    }
    return (rect: rect, art: widget, token: identity);
  }

  @override
  Widget build(BuildContext context) {
    final hidden = context
        .dependOnInheritedWidgetOfExactType<_FlightLayer>()
        ?.hidden;
    return Opacity(
      opacity: hidden != null && hidden.contains(identity) ? 0 : 1,
      child: widget.child,
    );
  }
}

typedef _Slot = ({Rect rect, SharedArt art, Object token});
typedef _Flight = ({_Slot source, _Slot destination});

class _FlightLayer extends InheritedWidget {
  const _FlightLayer({required this.hidden, required super.child});
  final Set<Object> hidden;
  @override
  bool updateShouldNotify(_FlightLayer old) => !setEquals(old.hidden, hidden);
}

class _FlyingArt extends StatelessWidget {
  const _FlyingArt(this.flight, this.clock);
  final _Flight flight;
  final AnimationController clock;
  @override
  Widget build(BuildContext context) {
    final a = flight.source, b = flight.destination;
    final title = a.art.title;
    return AnimatedBuilder(
      animation: clock,
      child: title != null
          ? null
          : RepaintBoundary(
              child: FittedBox(
                fit: BoxFit.fill,
                child: SizedBox.fromSize(size: a.rect.size, child: a.art.child),
              ),
            ),
      builder: (context, child) {
        final time = clock.value * clock.duration!.inMilliseconds / 1000;
        final f = _DeckState.corners.x(time);
        // Let the heading clear the incoming byline before the page is revealed.
        final amount = title == null
            ? f
            : Curves.easeOutQuad.transform(f.clamp(0, 1));
        final rect = Rect.lerp(a.rect, b.rect, amount)!;
        final t = amount.clamp(0.0, 1.0);
        return Positioned.fromRect(
          rect: rect,
          child: ExcludeSemantics(
            child: IgnorePointer(
              child:
                  child ??
                  FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerLeft,
                    child: Text(
                      title!,
                      maxLines: 1,
                      softWrap: false,
                      style: TextStyle.lerp(a.art.style, b.art.style, t),
                    ),
                  ),
            ),
          ),
        );
      },
    );
  }
}
