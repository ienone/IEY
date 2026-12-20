import 'dart:async';

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'native.dart';
import 'preferences.dart';

enum InboxTab {
  private('私信', 'Private'),
  comments('评论', 'Comments'),
  mentions('@我', 'Mentions'),
  notices('通知', 'Notices');

  const InboxTab(this.label, this.key);
  final String label;
  // Receipt keys are shared with the Kotlin client.
  final String key;
}

typedef Contact = ({int id, String name, String? avatar});

class Letter {
  const Letter({
    required this.sender,
    required this.time,
    required this.text,
    this.unread = 0,
    this.id,
    this.link,
    this.attachment,
    this.song,
  });
  factory Letter.from(Json raw) => Letter(
    sender: raw['id'] == null
        ? null
        : (
            id: raw['id'] as int,
            name: (raw['name'] as String?) ?? '',
            avatar: raw['avatar'] as String?,
          ),
    time: raw['time'],
    text: raw['text'],
    unread: raw['unread'] ?? 0,
    id: raw['messageId'],
    link: raw['link'],
    attachment: raw['attachment'],
  );
  final Contact? sender;
  final int time, unread;
  final String text;
  final String? id, link;
  final Json? attachment;
  final int? song;
  Object get key => (sender?.id, time, id ?? (text, link));
  Letter fromContact(Contact contact) => Letter(
    sender: contact,
    time: time,
    text: text,
    id: id,
    link: link,
    attachment: attachment,
  );
}

class MessagePage {
  List<Letter> letters = const [];
  bool more = false,
      loading = false,
      olderFailed = false,
      sending = false,
      sendFailed = false,
      failed = false;
  String draft = '';
  Stopwatch? fetched;
  Duration get remaining =>
      const Duration(seconds: 45) -
      (fetched?.elapsed ?? const Duration(seconds: 45));
}

/// A mailbox belongs to one login. Poll only the visible conversation and
/// retain the 14 most recently used pages.
class Mailbox extends ChangeNotifier {
  Mailbox(this.session, this.prefs, this._active)
    : _marks = switch (prefs.own('inbox')) {
        final Json marks => {
          for (final e in marks.entries)
            if (e.value is int) e.key: e.value,
        },
        _ => {},
      } {
    if (_active) _watch();
  }
  final Session session;
  final Preferences prefs;
  final _pages = <Object, MessagePage>{};
  InboxTab tab = InboxTab.private;
  Contact? peer;
  bool _active, _open = false, _closed = false;
  int _generation = 0;
  Timer? _timer;
  Json _counts = {}, _marks;
  int count(InboxTab section) => _counts[section.key] ?? 0;
  int get total => _counts.values.cast<int>().fold(0, (a, b) => a + b);
  bool get hasHidden => _marks.keys.any((k) => k.startsWith('hidden/'));
  bool get _hasReceipts =>
      _marks.containsKey('all') ||
      _marks.keys.any((k) => k.startsWith('read/'));
  bool hidden(Letter item) =>
      (_marks['hidden/${item.sender?.id}'] ?? -1) >= item.time;
  int unread(Letter item) {
    final id = item.sender?.id;
    if (id == null) return item.unread;
    if ((_marks['read/$id'] ?? -1) >= item.time ||
        (_marks['all'] ?? -1) >= item.time) {
      return 0;
    }
    return item.unread < 0 ? 0 : item.unread;
  }

  MessagePage page(Object key) {
    final value = _pages.remove(key) ?? MessagePage();
    _pages[key] = value;
    if (_pages.length > 14) {
      _pages.remove(_pages.keys.firstWhere((k) => k is int));
    }
    return value;
  }

  void _apply(Json action) {
    final result = receipts(_marks, _counts, action);
    final next = result['counts'] as Json;
    for (final tab in InboxTab.values) {
      if ((next[tab.key] ?? 0) > count(tab)) _pages[tab]?.fetched = null;
    }
    _counts = next;
    final marks = result['marks'] as Json;
    if (!mapEquals(marks, _marks)) {
      _marks = marks;
      prefs.save('inbox', _marks);
    }
  }

  void readAll() {
    _apply({'kind': 'all', 'now': DateTime.now().millisecondsSinceEpoch});
    notifyListeners();
  }

  void unhide() {
    _marks = Map.of(_marks)..removeWhere((key, _) => key.startsWith('hidden/'));
    prefs.save('inbox', _marks);
    notifyListeners();
  }

  void _read(int id, int time, bool hide) {
    final latest = _pages[InboxTab.private]?.letters
        .where((row) => row.sender?.id == id)
        .firstOrNull;
    _apply({
      'kind': 'contact',
      'id': id,
      'through': time,
      'hide': hide,
      'last_time': latest?.time,
      'last_count': latest?.unread ?? 0,
    });
  }

  void mark(Letter letter, {bool hide = false}) {
    _read(letter.sender!.id, letter.time, hide);
    notifyListeners();
  }

  void _readConversation(Contact contact, Letter last) {
    _read(contact.id, last.time, false);
    final rows = _pages[InboxTab.private];
    if (rows == null) return;
    final old = rows.letters
        .where((r) => r.sender?.id == contact.id)
        .firstOrNull;
    if (old != null && old.time >= last.time) return;
    rows.letters = [
      last.fromContact(contact),
      ...rows.letters.where((r) => r.sender?.id != contact.id),
    ]..sort((a, b) => b.time.compareTo(a.time));
  }

  set visible(bool value) {
    if (_active == value) return;
    _active = value;
    _watch();
  }

  set open(bool value) {
    if (_open == value) return;
    _open = value;
    _watch();
  }

  void select(InboxTab target) {
    if (target == tab && peer == null) return;
    tab = target;
    peer = null;
    _watch();
    notifyListeners();
  }

  void chat(Contact? target) {
    if (peer == target) return;
    peer = target;
    _watch();
    notifyListeners();
  }

  bool back() {
    if (peer == null) return false;
    chat(null);
    return true;
  }

  void _watch({bool older = false, bool refresh = false}) {
    _timer?.cancel();
    final ticket = ++_generation;
    if (!_active || _closed) return;
    if (!_open) {
      _badges(ticket);
      return;
    }
    final view = page(peer?.id ?? tab);
    view.loading = false;
    if (_counts.isEmpty) _badges(ticket);
    if (!refresh && !older && peer == null && view.remaining > Duration.zero) {
      if (tab == InboxTab.private) {
        _timer = Timer(view.remaining, () => _fetch(ticket));
      } else {
        _apply({'kind': 'tab', 'tab': tab.key});
      }
      return;
    }
    _fetch(ticket, older: older);
  }

  void loadMore() {
    if (_closed || !_open || !_active) return;
    final view = page(peer?.id ?? tab);
    if (view.loading || !view.more) return;
    _watch(older: true);
    notifyListeners();
  }

  void retry() {
    _watch(older: page(peer?.id ?? tab).olderFailed, refresh: true);
    notifyListeners();
  }

  Future<void> _badges(int ticket) async {
    Json data;
    try {
      data = await session.request('counts', const {}) as Json;
    } on MusicError {
      data = {};
    }
    if (ticket != _generation) return;
    final verify =
        data['private'] == null || _hasReceipts && data['private'] > 0;
    _apply({
      'kind': 'update',
      'raw': {
        for (final t in InboxTab.values)
          if (data[t.name] != null &&
              !(verify && t == InboxTab.private) &&
              !(_open && t == tab && _pages[t]?.fetched != null))
            t.key: data[t.name],
      },
    });
    if (verify && !_open) {
      Json? contacts;
      try {
        contacts = await _request(InboxTab.private, null, -1);
      } on MusicError {
        // Keep the last contact list when an opportunistic refresh fails.
      }
      if (ticket != _generation) return;
      if (contacts != null) _accept(InboxTab.private, contacts, false);
    }
    if (!_open) {
      _timer = Timer(const Duration(seconds: 90), () => _badges(ticket));
    }
    notifyListeners();
  }

  Future<Json> _request(InboxTab section, Contact? contact, int cursor) async =>
      await session.request('inbox', {
        'kind': contact == null ? section.name : 'history',
        'peer': contact?.id ?? 0,
        'cursor': cursor,
      }) as Json;

  List<Letter> _letters(Json result) =>
      (result['items'] as List).cast<Json>().map(Letter.from).toList();

  void _accept(InboxTab section, Json result, bool older) {
    final view = page(section), incoming = _letters(result);
    final contacts = section == InboxTab.private;
    final old = view.letters;
    final keep =
        contacts &&
        !older &&
        result['more'] == true &&
        old.length > incoming.length;
    final seen = <Object>{};
    view.letters = [
      for (final item in [if (older) ...old, ...incoming, if (keep) ...old])
        if (seen.add(contacts ? item.sender?.id ?? item.key : item.key)) item,
    ];
    if (!keep) {
      view.more =
          result['more'] == true &&
          (!older || view.letters.length > old.length);
    }
    view.fetched = Stopwatch()..start();
    view.failed = view.olderFailed = false;
    if (contacts) {
      _counts[section.key] = view.letters
          .map(unread)
          .fold<int>(0, (a, b) => a + b);
    } else {
      _apply({'kind': 'tab', 'tab': section.key});
    }
  }

  Future<void> _fetch(int ticket, {bool older = false}) async {
    if (ticket != _generation) return;
    final contact = peer, section = tab;
    final view = page(contact?.id ?? section);
    final old = view.letters;
    final cursor = switch ((older, contact, section)) {
      (false, _, _) => -1,
      (true, final Contact _, _) => old.firstOrNull?.time ?? 0,
      (_, _, InboxTab.private || InboxTab.mentions) => old.length,
      _ => old.lastOrNull?.time ?? -1,
    };
    view.loading = true;
    try {
      final result = await _request(section, contact, cursor);
      if (ticket != _generation) return;
      if (contact == null) {
        _accept(section, result, older);
      } else {
        final known = <Object>{};
        view.letters = [
          for (final entry in [...old, ..._letters(result)])
            if (known.add(entry.key)) entry,
        ]..sort((a, b) => a.time.compareTo(b.time));
        if (older || old.isEmpty) {
          view.more =
              result['more'] == true && view.letters.length > old.length;
        }
        view.fetched = Stopwatch()..start();
        if (!older && view.letters.isNotEmpty) {
          _readConversation(contact, view.letters.last);
        }
      }
      view.failed = view.olderFailed = false;
    } on MusicError {
      if (ticket != _generation) return;
      view.failed = true;
      view.olderFailed = older;
    } finally {
      if (ticket == _generation) {
        view.loading = false;
        if (contact != null || section == InboxTab.private) {
          _timer = Timer(
            contact == null
                ? const Duration(seconds: 45)
                : const Duration(milliseconds: 4500),
            () => _fetch(ticket),
          );
        }
        notifyListeners();
      }
    }
  }

  Future<void> sendMessage(Contact target) async {
    if (_closed) return;
    final view = page(target.id);
    final text = view.draft.trim();
    if (view.sending || text.isEmpty) return;
    view.sending = true;
    view.sendFailed = false;
    notifyListeners();
    try {
      await session.change('message', {'peer': target.id, 'content': text});
      if (_closed) return;
      if (view.draft.trim() == text) view.draft = '';
      _pages[InboxTab.private]?.fetched = null;
      if (_open && peer?.id == target.id) _watch(refresh: true);
    } on MusicError {
      view.sendFailed = true;
    } finally {
      view.sending = false;
      if (!_closed) notifyListeners();
    }
  }

  @override
  void dispose() {
    _closed = true;
    ++_generation;
    _timer?.cancel();
    super.dispose();
  }
}
