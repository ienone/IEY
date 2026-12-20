import 'package:flutter/foundation.dart';

import 'account.dart';
import 'catalog.dart' show SessionRequest;
import 'native.dart';

class SongComment {
  SongComment(Json data)
    : id = data['id'],
      author = data['author'],
      name = data['name'],
      avatar = data['avatar'],
      text = data['text'],
      quote = data['quote'],
      time = DateTime.fromMillisecondsSinceEpoch(data['time']),
      liked = data['liked'],
      likes = data['likes'],
      replies = data['replies'];
  final int id, likes, replies;
  final bool liked;
  final int? author;
  final DateTime time;
  final String name, text;
  final String? avatar, quote;
}

class CommentFeed extends ChangeNotifier {
  CommentFeed(this.id, this._request, {this.latest = false, this.parent});
  final SessionRequest _request;
  final int id;
  final bool latest;
  final int? parent;
  List<SongComment> rows = const [];
  int? total;
  bool busy = false, failed = false, more = true;
  int page = 0;
  String? cursor;
  int _ticket = 0;
  bool _retryRefresh = false;

  // Keep the visible rows mounted during a mutation. Reload through the last
  // visible page before publishing the new list, as in rememberCommentFeed.
  Future<void> load({bool refresh = false}) async {
    if (!refresh && (busy || !more && !failed)) return;
    final ticket = ++_ticket;
    final reset = refresh || _retryRefresh;
    final target = reset && page > 0 ? page : 1;
    int next = reset ? 1 : page + 1;
    String? after = reset ? null : cursor;
    final result = reset ? <SongComment>[] : [...rows];
    final known = reset ? PageIndex() : _seen;
    busy = true;
    failed = false;
    notifyListeners();
    try {
      while (true) {
        final data = await _request('comments', {
          'id': id,
          'latest': latest,
          'parent': parent,
          'cursor': after ?? '0',
          'page': next,
        }) as Json;
        if (ticket != _ticket) return;
        final entries = (data['items'] as List).cast<Json>();
        final indices = known.accept([
          for (final item in entries) item['id'] as int,
        ]);
        result.addAll(indices.map((i) => SongComment(entries[i])));
        final following = data['cursor'] as String?;
        final hasMore =
            data['more'] == true &&
            indices.isNotEmpty &&
            !((latest || parent != null) &&
                (following == null || following == after));
        after = following;
        if (!hasMore || next >= target) {
          if (reset) {
            _seen.dispose();
            _seen = known;
          }
          _retryRefresh = false;
          more = hasMore;
          rows = result;
          total = data['total'];
          cursor = following;
          page = next;
          if (!more) _seen.dispose();
          return;
        }
        next++;
      }
    } on MusicError {
      if (ticket == _ticket) {
        failed = true;
        _retryRefresh = reset;
      }
    } finally {
      if (reset && !identical(_seen, known)) known.dispose();
      if (ticket == _ticket) {
        busy = false;
        notifyListeners();
      }
    }
  }

  PageIndex _seen = PageIndex();
  @override
  void dispose() {
    _ticket++;
    _seen.dispose();
    super.dispose();
  }
}

class CommentDraft {
  CommentDraft(this.target, this.text);
  final SongComment? target;
  String text;
  bool failed = false, focusOnOpen = true;
}

/// One song owns the current thread and its draft per reply target, even while
/// the sidebar switches to lyrics or a profile is being viewed.
class Discussion extends ChangeNotifier {
  Discussion(this.song, this._session)
    : main = CommentFeed(song, _session.request)..load();
  final Session _session;
  final int song;
  CommentFeed main;
  CommentFeed? replies;
  SongComment? _root;
  SongComment? get root => _root == null
      ? null
      : main.rows.where((c) => c.id == _root!.id).firstOrNull ?? _root;
  final drafts = <int?, String>{};
  CommentDraft? editor;
  bool busy = false;

  bool _disposed = false;
  @override
  void dispose() {
    _disposed = true;
    main.dispose();
    replies?.dispose();
    super.dispose();
  }

  void sort(bool latest) {
    if (main.latest == latest || busy) return;
    _collapse();
    main.dispose();
    main = CommentFeed(song, _session.request, latest: latest)..load();
    notifyListeners();
  }

  void open(SongComment? target) {
    if (busy) return;
    _collapse();
    replies?.dispose();
    _root = target;
    replies = target == null
        ? null
        : (CommentFeed(song, _session.request, parent: target.id)..load());
    notifyListeners();
  }

  bool back() {
    if (editor != null) {
      collapse();
    } else if (_root != null) {
      open(null);
    } else {
      return false;
    }
    return true;
  }

  void _collapse() {
    final current = editor;
    if (current == null) return;
    if (current.text.trim().isEmpty) {
      drafts.remove(current.target?.id);
    } else {
      drafts[current.target?.id] = current.text;
    }
    editor = null;
  }

  void collapse() {
    if (busy) return;
    _collapse();
    notifyListeners();
  }

  void compose(SongComment? target) {
    if (busy) return;
    final same = editor != null && editor!.target?.id == target?.id;
    _collapse();
    if (!same) editor = CommentDraft(target, drafts.remove(target?.id) ?? '');
    notifyListeners();
  }

  Future<bool> submit(String action, SongComment? target) async {
    if (_disposed || busy) return false;
    final sending = action == 'post', draft = editor;
    final text = sending ? draft?.text ?? '' : '';
    if (sending && text.trim().isEmpty) return false;
    busy = true;
    if (sending) draft?.failed = false;
    notifyListeners();
    try {
      await _session.change('comment', {
        'id': song,
        'comment': target?.id,
        'action': action,
        'content': text,
      });
      if (_disposed) return false;
      if (sending || action == 'delete') {
        drafts.remove(target?.id);
        if (editor?.target?.id == target?.id) editor = null;
      }
      await Future.wait([
        main.load(refresh: true),
        if (replies != null) replies!.load(refresh: true),
      ]);
      return true;
    } on MusicError {
      if (sending) draft?.failed = true;
      return false;
    } finally {
      busy = false;
      if (!_disposed) notifyListeners();
    }
  }
}
