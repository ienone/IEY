import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';

import '../../core/catalog.dart';
import '../shell/workspace.dart';

/// Restore the source's view once, before TrackScroll locates the song in it.
/// The same visit can receive a new location while it is already on screen.
mixin RestoreSongLocation<T extends StatefulWidget> on State<T> {
  Destination? _restored;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final w = Workspace.of(context);
    final target = w.entry?.locate;
    if (target == null || identical(w.page, _restored)) return;
    _restored = w.page;
    restoreLocation(w.page, target);
  }

  void restoreLocation(Destination page, SongLocation target);
}

int songIndex(SongLocation target, List<Track> songs) {
  final at = target.at, song = target.song;
  bool matches(Track t) =>
      song.id == null ? t.path == song.path : t.id == song.id;
  if (at >= 0 && at < songs.length && matches(songs[at])) return at;
  return songs.indexWhere(matches);
}

/// Locate the exact occurrence, even when the title wraps or a header changes
/// height. Use the already-laid-out rows to approach a distant index, then let
/// the viewport position the actual render box.
class TrackScroll extends ScrollController {
  final rowsKey = GlobalKey();
  void locate(
    PageVisit? visit,
    List<Track> songs, {
    bool more = false,
    int columns = 1,
  }) {
    final target = visit?.locate;
    if (target == null) return;
    final index = songIndex(target, songs);
    if (index < 0 && more) return;
    visit!.locate = null;
    if (index >= 0) _reveal(index ~/ columns, 0);
  }

  void _reveal(int index, int attempt) {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final context = rowsKey.currentContext;
      if (context == null) return;
      final position = Scrollable.of(context).position;
      final sliver = rowsKey.currentContext?.findRenderObject();
      if (sliver is! RenderSliverMultiBoxAdaptor) return;
      final first = sliver.firstChild;
      if (first == null) return;
      for (RenderBox? row = first; row != null; row = sliver.childAfter(row)) {
        if (sliver.indexOf(row) == index) {
          position.ensureVisible(row, alignment: .12);
          return;
        }
      }
      final last = sliver.lastChild!;
      final viewport = RenderAbstractViewport.of(first);
      final start = viewport.getOffsetToReveal(first, .12).offset;
      final height =
          (sliver.childScrollOffset(last)! +
              last.size.height -
              sliver.childScrollOffset(first)!) /
          (sliver.indexOf(last) - sliver.indexOf(first) + 1);
      final estimate = start + height * (index - sliver.indexOf(first));
      final next = estimate.clamp(
        position.minScrollExtent,
        position.maxScrollExtent,
      );
      if (next == position.pixels || attempt >= 5) return;
      position.jumpTo(next);
      _reveal(index, attempt + 1);
    });
  }
}
