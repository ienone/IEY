import 'package:flutter/foundation.dart' show mapEquals;
import 'package:flutter/widgets.dart' show PageStorageBucket;

import '../core/native.dart';

class Destination {
  const Destination(this.kind, this.title, [this.args = const {}]);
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
  PageVisit(this.page);
  final Destination page;
  final storage = PageStorageBucket();
  final _data = <Type, Object>{};
  T remember<T extends Object>(T Function() create) =>
      _data.putIfAbsent(T, create) as T;
}

typedef _Location = ({String owner, List<PageVisit> visits});

class MusicNavigation {
  MusicNavigation(List<Destination> roots, Destination initial)
    : _stacks = {
        for (final root in roots) root.kind: [PageVisit(root)],
      },
      owner = initial.kind;

  final Map<String, List<PageVisit>> _stacks;
  final _past = <_Location>[], _future = <_Location>[];
  String owner;
  List<PageVisit> get _current => _stacks[owner]!;
  PageVisit get entry => _current.last;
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

  void open(Destination target) {
    final tab = _stacks.containsKey(target.kind);
    if (tab
        ? owner == target.kind && _current.length == 1
        : entry.page.sameRoute(target)) {
      return;
    }
    _record(_past);
    _future.clear();
    if (tab) {
      if (owner == target.kind) _current.removeRange(1, _current.length);
      owner = target.kind;
    } else {
      _current.add(PageVisit(target));
    }
  }

  void back() {
    if (!canBack) return;
    _record(_future);
    if (_past.isNotEmpty) {
      _restore(_past.removeLast());
    } else {
      _current.removeLast();
    }
  }

  void forward() {
    if (!canForward) return;
    _record(_past);
    _restore(_future.removeLast());
  }
}
