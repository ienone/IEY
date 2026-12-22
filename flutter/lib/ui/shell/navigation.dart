import 'package:flutter/foundation.dart' show ChangeNotifier;
import 'package:flutter/widgets.dart' show PageStorageBucket, VoidCallback;

import '../../core/catalog.dart';
import '../../core/catalog_search.dart';
import '../../core/location.dart';
import '../../core/timeline.dart';

export '../../core/location.dart';

typedef ListeningReturn = ({
  bool expanded,
  String? pane,
  Track? song,
  PageStorageBucket storage,
});
typedef SongLocation = ({Track song, int at, String filter});

class Destination {
  const Destination(this.kind, this.title, [this.args]) : locate = null;
  Destination.source(PlaySource source, Track song, int index)
    : kind = source.kind,
      title = source.title,
      args = source.args,
      locate = (song: song, at: index, filter: source.filter);
  final SongLocation? locate;
  final String kind, title;
  final Location? args;
  MediaRef get media => args as MediaRef;
  int? get id => switch (args) {
    MediaRef(:final id) => id,
    SongPanel(:final song) => song.id,
    _ => null,
  };
  SearchFilter? get search => args as SearchFilter?;
  MusicSource? get source => args is MusicSource ? args as MusicSource : null;

  bool get isArtist =>
      const {'artist', 'artist_songs', 'artist_albums'}.contains(kind);

  bool sameRoute(Destination other) =>
      kind == other.kind && args?.key == other.args?.key;
}

/// Like PageVisit.kt, a visit survives while present in a tab or desktop history.
/// Store scroll offsets and data here, never the detached widget or render tree.
class PageVisit {
  PageVisit(this._page, {this.listening}) : locate = _page.locate;
  final ListeningReturn? listening;
  SongLocation? locate;
  Destination _page;
  Destination get page => _page;
  final storage = PageStorageBucket();
  VoidCallback? onBack;
  final _data = <Type, Object>{};
  final _cleanup = <VoidCallback>[];

  SearchVisit? get _search => _data[SearchVisit] as SearchVisit?;

  void _relocate(Destination target) {
    _page = target;
    locate = target.locate;
    if (target.kind == 'search') _search?.select(target.search?.facet ?? 'all');
  }

  bool matches(Destination target) {
    if (target.locate != null) {
      // These pages can change section without changing their original route.
      if (page.kind == 'search' && target.kind == 'search') {
        return (_search?.query ?? page.search?.query) == target.search?.query;
      }
      if (page.isArtist && target.isArtist) {
        return page.id == target.id;
      }
      if (page.kind == 'record' && target.kind == 'record') return true;
      const editions = {'daily', 'past', 'dates'};
      if (editions.contains(page.kind) && editions.contains(target.kind)) {
        return true;
      }
    }
    return page.sameRoute(target);
  }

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

  void _selectTab(String next) {
    // Settings is global. History already captured it for Back/Forward, so
    // another tab must resume the music page that was underneath it.
    if (owner != next && _current.length > 1 && entry.page.kind == 'settings') {
      _current.removeLast();
    }
    owner = next;
  }

  void _restore(_Location location) {
    _selectTab(location.owner);
    _stacks[owner] = location.visits;
  }

  void open(Destination target, {ListeningReturn? listening}) {
    final tab = _stacks.containsKey(target.kind);
    final same = tab
        ? owner == target.kind && _current.length == 1
        : entry.matches(target);
    if (listening == null && same) {
      // A new location changes the visible rows, not the navigation history.
      if (target.locate != null) entry._relocate(target);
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
      _selectTab(target.kind);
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
