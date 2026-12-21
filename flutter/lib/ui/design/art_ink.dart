import 'iey_ink.dart';

/// Album artwork keeps its neutral hover layer above the opaque cover.
/// Only the ripple uses the album accent.
class ArtInk extends IeyInk {
  const ArtInk({
    super.key,
    required super.onTap,
    required super.child,
    super.focusNode,
    super.onHover,
    super.onFocusChange,
    super.onHighlightChanged,
    super.onLongPress,
    super.mouseClicks,
    super.onSecondaryTapUp,
    super.borderRadius,
    super.accent,
    super.artworkUrl,
    super.showHover,
    super.segmented,
  }) : super(artwork: true);
}
