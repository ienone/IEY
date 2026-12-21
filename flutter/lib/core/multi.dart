import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'catalog.dart';
import 'native.dart';
import 'pair.dart';

/// Room identity and playback live beyond the sidebar. The native RoomSync
/// owns alignment, input ordering, duplicate messages and unread calculation.
class MultiSession extends ChangeNotifier {
  MultiSession(this.pair) {
    pair.session.addListener(checkOwner);
    pair.addListener(_pairChanged);
  }
  final PairSession pair;
  RoomSync? _sync;
  int? _owner;
  String? room, link, chat, error, chatError, cursor, feedback;
  Json? current;
  int unread = 0;
  bool visible = false,
      reading = false,
      matching = false,
      busy = false,
      paused = false;
  bool _historyReady = false, loadingMore = false;
  String draft = '';
  List<Json> members = [], waiting = [], played = [], messages = [];
  List<Json> _preview = [], _roster = [];
  int? _reported;
  int get memberCount => math.max(1, math.max(_reported ?? 0, members.length));
  final pending = <String>{};
  int _epoch = 0, _beat = 0, _refresh = 0, _read = 0, _people = 0;
  Timer? _heartbeat, _chatTimer, _detailsTimer, _feedbackTimer;
  DateTime? _until;
  int _playedMs = 0;
  String? _version;
  bool _boundary = false;
  bool get active => room != null;
  bool get live => active || pair.room != null;
  bool get connected => live || matching;
  String? get invite => link ?? pair.link;
  String? get roomId => room ?? pair.room;
  String? get problem => error ?? pair.error;
  Json get me => pair.session.profile!;

  void checkOwner() {
    if (_owner != null && pair.session.id != _owner) reset();
  }

  void _pairChanged() {
    if (!active && pair.room == null && members.isNotEmpty) {
      members = [];
      _detailsTimer?.cancel();
      ++_refresh;
    }
    notifyListeners();
  }

  void setVisible(bool value) {
    visible = pair.visible = value;
    if (!visible) reading = false;
    if (visible && live) {
      unawaited(refresh());
      if (active && !loadingMore) unawaited(history());
    }
  }

  void setReading(bool value) {
    reading = value;
    if (reading && unread > 0) {
      unread = 0;
      notifyListeners();
    }
  }

  Future<Object?> call(String method, [Json data = const {}]) => send({
    'op': 'multi',
    'owner': _owner ?? pair.session.id,
    'action': {'method': method, 'room': room, ...data},
  });
  void _stop() {
    ++_epoch;
    ++_beat;
    ++_refresh;
    ++_read;
    ++_people;
    _heartbeat?.cancel();
    _chatTimer?.cancel();
    _detailsTimer?.cancel();
    _feedbackTimer?.cancel();
    _sync?.dispose();
    _sync = null;
    if (active) {
      final p = pair.player;
      p.roomEnded = null;
      p.roomSelect = null;
      p.roomToggle = null;
      p.roomStep = null;
      room = null;
    }
  }

  void reset({String? reason}) {
    final wasActive = active;
    _stop();
    link = chat = cursor = feedback = chatError = _version = null;
    _owner = _reported = null;
    error = reason;
    _playedMs = 0;
    current = null;
    waiting = [];
    played = [];
    members = [];
    messages = [];
    _preview = [];
    _roster = [];
    draft = '';
    unread = 0;
    matching = busy = paused = _boundary = _historyReady = loadingMore = false;
    pending.clear();
    if (wasActive) pair.player.roomChanged();
    notifyListeners();
  }

  void notice(String text) {
    feedback = text;
    _feedbackTimer?.cancel();
    _feedbackTimer = Timer(const Duration(milliseconds: 3500), () {
      feedback = null;
      notifyListeners();
    });
    notifyListeners();
  }

  Future<void> action(Future<void> Function(int) run) async {
    if (busy || pair.session.id == null) return;
    _owner = pair.session.id;
    final ticket = _epoch;
    busy = true;
    error = pair.error = null;
    notifyListeners();
    try {
      await run(ticket);
    } catch (e) {
      if (ticket == _epoch) error = e.toString();
    } finally {
      if (ticket == _epoch) {
        busy = false;
        notifyListeners();
      }
    }
  }

  Future<void> restore() => action((ticket) async {
    if (connected) return;
    Json? status;
    try {
      status = await call('status') as Json;
    } on MusicError {
      // Pair rooms have a separate status endpoint.
    }
    if (ticket != _epoch) return;
    if (status?['room'] != null) {
      attach(status!);
    } else {
      await pair.connect(null, restore: true);
      if (ticket == _epoch && pair.room != null) await refresh();
    }
  });

  Future<void> enter(
    String method, {
    String? invitation,
    bool public = false,
  }) => action((ticket) async {
    if (connected) return;
    final song = pair.player.track?.id;
    Json args = {};
    if (invitation != null || method == 'pair') {
      final parsed = invitation == null ? null : parseInvitation(invitation);
      if (invitation != null && parsed == null) {
        throw const MusicError('没有识别到网易云一起听邀请链接');
      }
      if (parsed?['multi'] != true) {
        await pair.connect(invitation);
        if (_epoch == ticket && pair.room != null) await refresh();
        return;
      }
      args = {'room': parsed!['room'], 'inviter': parsed['inviter']};
    } else if (method == 'create' || method == 'match') {
      if (song == null) throw const MusicError('请先播放一首在线歌曲');
      args = {'song': song, 'public': public};
    }
    final reply = await call(method, args) as Json;
    if (_epoch != ticket) return;
    if (reply['room'] != null) {
      attach(reply);
      return;
    }
    if (method == 'match') {
      matching = true;
      _until = DateTime.now().add(Duration(milliseconds: reply['wait']));
      _schedule(2000);
    } else {
      throw const MusicError('未能确认房间信息');
    }
  });

  void _updateMembers(Json snapshot) {
    _reported = snapshot['count'];
    _preview = (snapshot['members'] as List? ?? const []).cast<Json>();
    chat = snapshot['chat'] ?? chat;
    _mergeMembers();
  }

  void _mergeMembers() {
    final users = [..._preview, me, ..._roster];
    final slots = _sync!.call('participants', {
      'ids': users.map((row) => row['id']).toList(),
      'me': _preview.length,
      'count': _reported ?? _preview.length,
      'reported': _reported != null,
    }) as List;
    members = [for (final index in slots) users[index]];
  }

  void attach(Json data) {
    room = data['room'];
    link = data['link'];
    _sync = RoomSync(_owner!, room!);
    _updateMembers(data);
    matching = false;
    final p = pair.player;
    p.roomSelect = (track) => operate(1, {'id': track.id, 'entry': '0'});
    p.roomStep = (delta) async {
      final target = current;
      if (delta != 1 || target == null || busy) {
        notice('请在一起听里点歌或顶歌');
        return;
      }
      await operate(4, target);
    };
    p.roomEnded = () {
      final entry = current;
      if (entry == null || entry['id'] != p.track?.id) return;
      _sync!.call('ended', {
        'entry': entry['entry'],
        'solo': p.trial && memberCount == 1,
      });
      _schedule(250);
    };
    p.roomToggle = () async {
      final ticket = _epoch;
      paused = p.playing;
      _sync!.call('pause', {'value': paused});
      if (paused) {
        await p.toggle(localRoomControl: true);
      } else {
        await beat();
      }
      if (ticket == _epoch) notifyListeners();
    };
    p.roomChanged();
    unawaited(beat(initial: data['play']));
    unawaited(refresh());
    unawaited(history());
  }

  void _schedule(int ms) {
    _heartbeat?.cancel();
    _heartbeat = Timer(Duration(milliseconds: ms), () => beat());
  }

  Future<void> _checkMatch(int ticket) async {
    if (busy) return;
    var status = await call('status') as Json;
    if (ticket != _beat || busy) return;
    if (status['room'] != null) {
      if (status['status'] != 'RECONNECT_SUCCESS') {
        status =
            await call('join', {'room': status['room'], 'inviter': 0}) as Json;
      }
      if (ticket == _beat && !busy) attach(status);
    } else if (DateTime.now().isAfter(_until!)) {
      await leave();
      if (!connected) {
        error = '匹配超时，请重新匹配';
        notifyListeners();
      }
    }
  }

  Future<void> beat({Json? initial}) async {
    final ticket = ++_beat;
    final p = pair.player, watch = Stopwatch()..start();
    _heartbeat?.cancel();
    int interval = matching ? 2000 : 4000;
    int? end;
    try {
      if (matching) return await _checkMatch(ticket);
      if (!active) return;
      final data = initial ?? await call('beat') as Json;
      if (ticket != _beat) return;
      final elapsed = watch.elapsedMilliseconds;
      interval = ((data['interval'] as int? ?? 4) * 1000).clamp(1500, 30000);
      final proposed = data['specified'] == true
          ? data['track'] as Json?
          : current;
      final t = _mergeVotes(_mergeVotes(proposed, current), data);
      final time = data['position'] as int? ?? _playedMs;
      final version = data['version'] as String? ?? _version;
      final plan = _sync!.call('sample', {
        'entry': t?['entry'],
        'version': version,
        'time': time,
        'elapsed': elapsed,
        'duration': data['position'] == null ? null : data['duration'],
        'position': p.clock.value.position,
        'preview': p.trial && memberCount > 1,
        'playing': p.playing,
        'different': p.track?.id != t?['id'] || !p.canSeek,
        'force': data['force'] == true,
      }) as Json?;
      if (plan == null) return;
      end = plan['end'];
      _version = version;
      _playedMs = time;
      current = t;
      if (error == '正在重新连接房间') error = null;
      if (_boundary &&
          plan['check'] != true &&
          plan['entry'] != true &&
          plan['realign'] != true) {
        return;
      }
      if (plan['changed'] == true && t != null) {
        waiting = waiting.where((e) => e['entry'] != t['entry']).toList();
        unawaited(_detail(t));
      }
      if (initial == null &&
          (plan['changed'] == true || plan['version'] == true)) {
        unawaited(refresh());
      }
      if (t == null) {
        if (data['specified'] == true && p.playing) {
          await p.toggle(localRoomControl: true);
        }
        return;
      }
      if (plan['check'] == true) await _confirmSolo(ticket, t);
      if (plan['align'] != true || p.busy || paused || ticket != _beat) return;
      final song = p.track?.id == t['id']
          ? p.track
          : tracks(await call('track', {'song': t['id']})).firstOrNull;
      if (song == null || ticket != _beat || paused) return;
      final position = (time + watch.elapsedMilliseconds - elapsed ~/ 2)
          .clamp(0, math.max(0, song.duration - 100))
          .toInt();
      if (p.track?.id == song.id && p.canSeek) {
        await p.align(position, true);
      } else {
        await p.select([song], 0, remote: true, start: position);
      }
      if (ticket != _beat) return;
      if (p.error != null) {
        error = p.error;
      } else {
        _sync!.call('aligned');
      }
    } catch (e) {
      if (ticket == _beat) {
        if (e is MusicError && e.kind == 'room' && e.code == 488) {
          reset(reason: '一起听房间已结束');
        } else {
          error = '正在重新连接房间';
        }
      }
    } finally {
      if (ticket == _beat && (matching || active)) {
        if (active) {
          final next = _sync!.call('delay', {
            'interval': interval,
            'remaining': end == null ? null : end - watch.elapsedMilliseconds,
            'empty': current == null,
          }) as Json;
          _boundary = next['checking'];
          _schedule(next['delay']);
        } else {
          _schedule(interval);
        }
        notifyListeners();
      }
    }
  }

  // A trial can finish well before the room switches songs. Only a fresh
  // status for this same solo entry is allowed to request a single skip.
  Future<void> _confirmSolo(int ticket, Json track) async {
    final latest = await call('status') as Json;
    if (ticket != _beat ||
        latest['room'] != room ||
        latest['play']?['track']?['entry'] != track['entry']) {
      return;
    }
    _updateMembers(latest);
    final allowed = _sync!.call('confirm_preview', {
      'entry': track['entry'],
      'reported': _reported != null,
      'count': _reported ?? 0,
      'users': _preview.map((m) => m['id']).toList(),
      'me': _owner,
      'same': latest['play']['track']['id'] == track['id'],
      'busy': busy,
    });
    if (allowed == true) await operate(4, track);
  }

  static Json? _mergeVotes(Json? value, Json? previous) {
    if (value == null || previous == null) return value;
    if (previous['entry'] != null && value['entry'] != previous['entry'] ||
        previous['id'] != null && value['id'] != previous['id']) {
      return value;
    }
    final result = Json.of(value);
    for (final key in ['up', 'likes']) {
      final n = previous[key] as int?;
      if (n != null && n > (value[key] ?? -1)) result[key] = n;
    }
    if (previous['liked'] == true) result['liked'] = true;
    if (previous['voted'] == true) result['voted'] = true;
    return result;
  }

  Future<void> _detail(Json item) async {
    final ticket = _epoch;
    try {
      final value = await call('detail', {'entry': item['entry']}) as Json;
      if (ticket == _epoch && current?['entry'] == item['entry']) {
        current = _mergeVotes(current, value);
        notifyListeners();
      }
    } on MusicError {
      // Counts can also arrive on the next heartbeat.
    }
  }

  Future<void> refreshMembers() async {
    if (!live) return;
    final ticket = ++_people, pairId = pair.room;
    try {
      final result = active
          ? await call('members')
          : await call('pair_members', {'room': pairId});
      if (ticket != _people || pair.room != pairId) return;
      if (!active) {
        if (result == null) {
          pair.reset(reason: '一起听房间已结束');
          return;
        }
        members = (result as List).cast<Json>();
      } else {
        _roster = (result as List).cast<Json>();
        _mergeMembers();
      }
      notifyListeners();
    } on MusicError {
      // Keep the already visible member preview.
    }
  }

  Future<void> _status(int ticket) async {
    try {
      final status = await call('status') as Json;
      if (ticket != _refresh) return;
      if (const {
            'NOT_IN_ROOM',
            'RECONNECT_FAILED',
            'ROOM_CLOSED',
          }.contains(status['status']) ||
          status['room'] != null && status['room'] != room) {
        reset(reason: '一起听房间已结束');
        return;
      }
      if (status['room'] == room) {
        _updateMembers(status);
        current = _mergeVotes(current, status['play']?['track']);
        notifyListeners();
      }
    } on MusicError {
      // A failed status lookup does not invalidate an active heartbeat.
    }
  }

  Future<void> _queue(int ticket, bool past) async {
    try {
      final rows = (await call('queue', {'played': past}) as List).cast<Json>();
      if (ticket != _refresh) return;
      if (past) {
        played = rows;
      } else {
        final old = {for (final item in waiting) item['entry']: item};
        waiting = [
          for (final item in rows)
            if (item['entry'] != current?['entry'])
              _mergeVotes(item, old[item['entry']])!,
        ];
      }
      notifyListeners();
    } on MusicError {
      // Keep the previous list until the next poll.
    }
  }

  Future<void> refresh() async {
    if (!live) return;
    _owner = pair.session.id;
    final ticket = ++_refresh;
    _detailsTimer?.cancel();
    await Future.wait([
      refreshMembers(),
      if (active) ...[
        _queue(ticket, false),
        _queue(ticket, true),
        _status(ticket),
      ],
    ]);
    if (ticket == _refresh && (active || visible && pair.room != null)) {
      _detailsTimer = Timer(Duration(seconds: visible ? 6 : 18), refresh);
    }
  }

  String _key(Json item) => '${item['entry']}:${item['id']}';
  bool voting(Json item) => pending.contains(_key(item));
  bool mine(Json item) => item['mine'] == true || item['author'] == _owner;
  Future<void> operate(int op, Json item) async {
    if (!active) return;
    final key = _key(item), ticket = _epoch;
    bool relevant() =>
        ticket == _epoch &&
        switch (op) {
          2 || 7 => waiting.any((e) => _key(e) == key),
          3 || 4 => current != null && _key(current!) == key,
          _ => true,
        };
    if (!relevant() ||
        op == 2 && item['voted'] == true ||
        op == 7 && !mine(item) ||
        !pending.add(key)) {
      return;
    }
    notifyListeners();
    try {
      if (item['id'] == null) throw const MusicError('多人房间只能点在线歌曲');
      await call('vote', {
        'operation': op,
        'song': item['id'],
        'entry': item['entry'],
      });
      if (!relevant()) return;
      if (op == 2 || op == 3) {
        final field = op == 2 ? 'up' : 'likes';
        final ack = {
          ...item,
          op == 2 ? 'voted' : 'liked': true,
          if (item[field] != null) field: item[field] + 1,
        };
        if (op == 3) {
          current = _mergeVotes(current, ack);
        } else {
          waiting = [
            for (final e in waiting) _key(e) == key ? _mergeVotes(e, ack)! : e,
          ];
        }
      } else if (op == 4) {
        notice('已请求切歌');
        unawaited(beat());
      } else if (op == 1) {
        notice('已点歌');
      }
      unawaited(refresh());
    } catch (e) {
      if (relevant()) notice(e.toString());
    } finally {
      if (ticket == _epoch) {
        pending.remove(key);
        notifyListeners();
      }
    }
  }

  Future<void> addSongs(
    List<Track> tracks,
    ValueChanged<Track> added, {
    required bool Function() cancelled,
  }) => action((ticket) async {
    final songs = {for (final t in tracks) t.id: t}.values;
    if (songs.isEmpty || songs.any((s) => s.id == null)) {
      throw const MusicError('只能添加在线歌曲');
    }
    if (!active) {
      await pair.addSongs(songs.toList());
      if (ticket == _epoch && pair.room != null) {
        for (final song in songs) {
          added(song);
        }
      }
      return;
    }
    var changed = false;
    try {
      for (final song in songs) {
        if (ticket != _epoch || cancelled()) break;
        await call('vote', {'operation': 1, 'song': song.id, 'entry': '0'});
        if (ticket != _epoch) break;
        changed = true;
        added(song);
      }
    } finally {
      if (changed && ticket == _epoch) unawaited(refresh());
    }
  });

  Future<void> history({bool older = false}) async {
    if (!active || older && (cursor == null || loadingMore)) return;
    final ticket = ++_read;
    _chatTimer?.cancel();
    loadingMore = older;
    if (older) notifyListeners();
    try {
      final page =
          await call('history', {'cursor': older ? cursor : null}) as Json;
      if (ticket != _read) return;
      final batch = (page['items'] as List).cast<Json>();
      final initial = !_historyReady;
      final last = messages.lastOrNull?['time'] ?? 0;
      final update = _sync!.call('merge', {
        'rows': [
          for (final m in batch)
            [
              '${m['sender']?['id']}:${m['time']}:${m['key'] ?? m['text']}',
              m['time'],
              m['sender']?['id'],
              m['song'] != null,
            ],
        ],
        'history': older || initial,
        'reading': reading,
        'cursor': page['next'],
      }) as Json;
      final all = [...messages, ...batch];
      messages = [for (final index in update['slots']) all[index]];
      cursor = update['cursor'];
      unread += update['unread'] as int;
      _historyReady = true;
      chatError = null;
      if (!initial &&
          !older &&
          batch.any((line) {
            final id = line['sender']?['id'];
            return line['time'] > last &&
                id != _owner &&
                (line['song'] != null ||
                    id != null && !members.any((m) => m['id'] == id));
          })) {
        unawaited(refresh());
      }
    } catch (_) {
      if (ticket == _read) chatError = '消息同步中断，正在重连';
    } finally {
      if (ticket == _read) {
        loadingMore = false;
        _chatTimer = Timer(
          Duration(milliseconds: visible ? 2000 : 9500),
          () => history(),
        );
        notifyListeners();
      }
    }
  }

  Future<void> post(String text) => action((ticket) async {
    if (chat == null || !active) throw const MusicError('聊天室尚未就绪');
    await call('send', {'chat': chat, 'text': text});
    if (ticket == _epoch) {
      if (draft.trim() == text) draft = '';
      await history();
    }
  });
  Future<void> leave() => action((ticket) async {
    if (!matching && !active) {
      await pair.leave();
      if (pair.room != null) return;
    } else {
      await call(matching ? 'cancel' : 'exit');
    }
    if (ticket == _epoch) reset();
  });
  @override
  void dispose() {
    _stop();
    pair.removeListener(_pairChanged);
    pair.session.removeListener(checkOwner);
    super.dispose();
  }
}
