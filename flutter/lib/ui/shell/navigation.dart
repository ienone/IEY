import 'package:flutter/foundation.dart' show mapEquals, ChangeNotifier;
import 'package:flutter/widgets.dart' show PageStorageBucket, VoidCallback;

import '../../core/catalog.dart';
import '../../core/native.dart';
import '../../core/timeline.dart';

typedef ListeningReturn = ({
  bool expanded,
  String? pane,
  Track? song,
  PageStorageBucket storage,
});
typedef SongLocation = ({Track song, int at, String filter});

class Destination {
  const Destination(this.kind, this.title, [this.args = const {}])
    : locate = null;
  Destination.source(PlaySource source, Track song, int index)
    : kind = source.kind,
      title = source.title,
      args = source.args,
      locate = (song: song, at: index, filter: source.filter);
  final SongLocation? locate;
  final String kind, title;
  final Json args;

  bool sameRoute(Destination other) {
    if (kind != other.kind) return false;
    if (const {'artist', 'album', 'playlist', 'listener'}.contains(kind)) {
      return args['id'] == other.args['id'];
    }
    return mapEquals(args, other.args);
  }
}

/// Like PageVisit.kt, a visit survives while present in a tab or desktop history.
/// Store scroll offsets and data here, never the detached widget or render tree.
class PageVisit {
  PageVisit(this.page, {this.listening}) : locate = page.locate;
  final ListeningReturn? listening;
  SongLocation? locate;
  final Destination page;
  final storage = PageStorageBucket();
  VoidCallback? onBack;
  final _data = <Type, Object>{};
  final _cleanup = <VoidCallback>[];
  T remember<T extends Object>(
    T Function() create, {
    void Function(T)? release,
  }) => _data.putIfAbsent(T, () {
    final value = create();
    if (release != null) {
      _cleanup.add(() => release(value));
    } else if (value is ChangeNotifier) {
      _cleanup.add(value.dispose);
    }
    return value;
  }) as T;

  // An exiting page may outlive its last history entry.
  int _layers = 0;
  bool _retired = false;
  void attach() => _layers++;
  void detach() {
    _layers--;
    if (_retired && _layers == 0) _release();
  }

  void retire() {
    _retired = true;
    if (_layers == 0) _release();
  }

  void _release() {
    for (final dispose in _cleanup.reversed) {
      dispose();
    }
    _cleanup.clear();
    _data.clear();
    onBack = null;
  }
}

typedef _Location = ({String owner, List<PageVisit> visits});

enum PageMotion {
  open(1, -.33),
  back(-.33, 1),
  nextTab(.5, -.17),
  previousTab(-.5, .17);

  const PageMotion(this.enter, this.exit);
  final double enter, exit;
  bool get tab => this == nextTab || this == previousTab;
}

class MusicNavigation {
  PageMotion motion = PageMotion.open;
  final List<Destination> roots;
  MusicNavigation(this.roots, Destination initial)
    : _stacks = {
        for (final root in roots) root.kind: [PageVisit(root)],
      },
      owner = initial.kind {
    _owned = _reachable();
  }

  final Map<String, List<PageVisit>> _stacks;
  final _past = <_Location>[], _future = <_Location>[];
  late Set<PageVisit> _owned;
  Set<PageVisit> _reachable() => {
    for (final stack in _stacks.values) ...stack,
    for (final location in [..._past, ..._future]) ...location.visits,
  };

  void _prune() {
    final live = _reachable();
    for (final visit in _owned.difference(live)) {
      visit.retire();
    }
    _owned = live;
  }

  void dispose() {
    for (final visit in _owned) {
      visit.retire();
    }
    _owned.clear();
    _past.clear();
    _future.clear();
    _stacks.clear();
  }

  String owner;
  List<PageVisit> get _current => _stacks[owner]!;
  PageVisit get entry => _current.last;
  Destination? get playlistOwner {
    for (final visit in _current.reversed) {
      if (visit.page.kind == 'search') return null;
      if (const {
        'playlist',
        'userplaylists',
        'discover',
        'recommended',
      }.contains(visit.page.kind)) {
        return visit.page;
      }
    }
    return null;
  }

  bool get canBack => _past.isNotEmpty || _current.length > 1;
  bool get canForward => _future.isNotEmpty;
  bool get starting => !canBack && !canForward;

  void _record(List<_Location> history) {
    if (history.length >= 24) history.removeAt(0);
    history.add((owner: owner, visits: List.of(_current)));
  }

  void _restore(_Location location) {
    owner = location.owner;
    _stacks[owner] = location.visits;
  }

  void open(Destination target, {ListeningReturn? listening}) {
    final tab = _stacks.containsKey(target.kind);
    if (listening == null &&
        target.locate == null &&
        (tab
            ? owner == target.kind && _current.length == 1
            : entry.page.sameRoute(target))) {
      return;
    }
    _record(_past);
    _future.clear();
    motion = PageMotion.open;
    if (tab) {
      final tabs = _stacks.keys.toList();
      motion = owner == target.kind
          ? PageMotion.back
          : tabs.indexOf(target.kind) > tabs.indexOf(owner)
          ? PageMotion.nextTab
          : PageMotion.previousTab;
      if (owner == target.kind) _current.removeRange(1, _current.length);
      owner = target.kind;
    } else {
      _current.add(PageVisit(target, listening: listening));
    }
    _prune();
  }

  void back() {
    if (!canBack) return;
    motion = PageMotion.back;
    _record(_future);
    if (_past.isNotEmpty) {
      _restore(_past.removeLast());
    } else {
      _current.removeLast();
    }
    _prune();
  }

  void forward() {
    if (!canForward) return;
    _record(_past);
    motion = PageMotion.open;
    _restore(_future.removeLast());
    _prune();
  }
}
