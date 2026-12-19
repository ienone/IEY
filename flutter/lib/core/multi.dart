import 'dart:async';

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'native.dart';
import 'pair.dart';

class MultiSession extends ChangeNotifier {
  MultiSession(this.pair) {
    pair.session.addListener(checkOwner);
  }
  final PairSession pair;
  int? _owner;
  String? room, link, chat, error, chatError, cursor;
  Json? current;
  int unread = 0;
  bool visible = false,
      reading = false,
      matching = false,
      busy = false,
      paused = false;
  String draft = '';
  List<Json> members = [], waiting = [], played = [], messages = [];
  final Set<String> pending = {};
  String? _endedEntry;
  int _epoch = 0, _beat = 0, _refresh = 0, _read = 0;
  Timer? _heartbeat, _chatTimer, _detailsTimer;
  DateTime? _until;
  bool get active => room != null;
  bool get connected => active || matching || pair.link != null;
  void checkOwner() {
    if (_owner != null && pair.session.id != _owner) reset();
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
    _heartbeat?.cancel();
    _chatTimer?.cancel();
    _detailsTimer?.cancel();
    if (active) {
      pair.player.roomEnded = null;
      pair.player.roomSelect = null;
      pair.player.roomToggle = null;
    }
  }

  void reset() {
    _stop();
    room = link = chat = cursor = error = chatError = null;
    _owner = null;
    _endedEntry = null;
    current = null;
    waiting = [];
    played = [];
    members = [];
    messages = [];
    draft = '';
    unread = 0;
    matching = busy = paused = false;
    pending.clear();
    notifyListeners();
  }

  Future<void> action(Future<void> Function(int) run) async {
    if (busy || pair.session.id == null) return;
    _owner = pair.session.id;
    final ticket = _epoch;
    busy = true;
    error = null;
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

  Future<void> enter(
    String method, {
    String? invitation,
    bool public = false,
  }) => action((ticket) async {
    if (connected) return;
    final song = pair.player.track?.id;
    Json args = {};
    if (invitation != null) {
      final parsed = await call('resolve', {'link': invitation}) as Json;
      if (_epoch != ticket) return;
      if (parsed['multi'] != true) {
        await pair.connect(invitation);
        if (_epoch == ticket) await refresh();
        return;
      }
      args = {'room': parsed['room'], 'inviter': parsed['inviter']};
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
    } else if (method == 'status') {
      throw const MusicError('当前没有可恢复的多人房间');
    } else {
      throw const MusicError('未能确认房间信息');
    }
  });
  void attach(Json data) {
    room = data['room'];
    link = data['link'];
    chat = data['chat'];
    members = (data['members'] as List).cast<Json>();
    matching = false;
    final player = pair.player;
    player.roomSelect = (track) => operate(1, {'id': track.id, 'entry': '0'});
    player.roomEnded = () {
      _endedEntry = current?['entry']?.toString();
      _schedule(250);
    };
    player.roomToggle = () async {
      if (player.playing) {
        paused = true;
        await player.toggle(localRoomControl: true);
      } else {
        paused = false;
        await beat(force: true);
      }
      if (active) notifyListeners();
    };
    unawaited(beat(initial: data['play']));
    unawaited(refresh());
    unawaited(history());
  }

  void _schedule(int ms) {
    _heartbeat?.cancel();
    _heartbeat = Timer(Duration(milliseconds: ms), () => beat());
  }

  Future<void> beat({Json? initial, bool force = false}) async {
    final ticket = ++_beat;
    final player = pair.player;
    int delay = 4000;
    try {
      if (matching) {
        delay = 2000;
        if (busy) return;
        var status = await call('status') as Json;
        if (ticket != _beat || busy) return;
        if (status['room'] != null) {
          if (status['status'] != 'RECONNECT_SUCCESS') {
            status = await call('join', {
              'room': status['room'],
              'inviter': 0,
            }) as Json;
          }
          if (ticket == _beat && !busy) attach(status);
        } else if (DateTime.now().isAfter(_until!)) {
          await leave();
          if (!connected) {
            error = '匹配超时，请重新匹配';
            notifyListeners();
          }
        }
        return;
      }
      if (!active) return;
      final watch = Stopwatch()..start();
      final data = initial ?? await call('beat') as Json;
      if (ticket != _beat) return;
      final prev = current;
      if (data['specified'] == true) current = data['track'];
      final t = current;
      final changed = prev?['entry'] != t?['entry'];
      if (changed) {
        _endedEntry = null;
        unawaited(refresh());
      }
      final position =
          (data['position'] as int? ?? 0) + watch.elapsedMilliseconds ~/ 2;
      delay = (data['interval'] as int? ?? 4).clamp(1, 60) * 1000;
      if (data['duration'] case int duration when duration > 0) {
        delay = (duration - position + 80).clamp(400, delay);
      }
      if (t == null) {
        if (data['specified'] == true && player.playing) {
          await player.toggle(localRoomControl: true);
        }
        return;
      }
      if (paused ||
          player.busy ||
          (_endedEntry != null && _endedEntry == t['entry']?.toString())) {
        return;
      }
      if (changed || player.track?.id != t['id'] || !player.canSeek) {
        final songs = tracks(await call('track', {'song': t['id']}));
        if (ticket != _beat || paused || songs.isEmpty) return;
        await player.select(songs, 0, remote: true, start: position);
      } else if (force ||
          data['force'] == true ||
          !player.playing ||
          data['position'] != null &&
              (position - player.clock.value.position).abs() > 1000) {
        await player.align(position, true);
      }
      if (ticket == _beat && player.error != null) error = player.error;
    } catch (e) {
      if (ticket == _beat) error = e.toString();
    } finally {
      if (ticket == _beat && (matching || active)) {
        _schedule(delay);
        notifyListeners();
      }
    }
  }

  Future<void> refresh() async {
    if (!active && pair.link == null) return;
    _owner = pair.session.id;
    final ticket = ++_refresh;
    final pairId = pair.room;
    _detailsTimer?.cancel();
    try {
      final result = await Future.wait([
        if (!active)
          call('pair_members', {'room': pairId})
        else ...[
          call('members'),
          call('queue', {'played': false}),
          call('queue', {'played': true}),
          call('status'),
        ],
      ]);
      if (ticket != _refresh || pair.room != pairId) return;
      members = (result.first as List).cast<Json>();
      if (active) {
        final status = result[3] as Json;
        if ([
              'NOT_IN_ROOM',
              'RECONNECT_FAILED',
              'ROOM_CLOSED',
            ].contains(status['status']) ||
            status['room'] != null && status['room'] != room) {
          reset();
          error = '多人房间已结束';
          notifyListeners();
          return;
        }
        chat = status['chat'] ?? chat;
        waiting = (result[1] as List).cast<Json>();
        played = (result[2] as List).cast<Json>();
      }
    } catch (e) {
      if (ticket == _refresh) error = e.toString();
    } finally {
      if (ticket == _refresh) {
        if (active || visible && pair.link != null) {
          _detailsTimer = Timer(Duration(seconds: visible ? 6 : 18), refresh);
        }
        notifyListeners();
      }
    }
  }

  Future<void> operate(int op, Json item) async {
    final key = '${item["entry"]}:${item["id"]}';
    if (!active || !pending.add(key)) return;
    final ticket = _epoch;
    error = null;
    notifyListeners();
    try {
      if (item['id'] == null) throw const MusicError('多人房间只能点在线歌曲');
      await call('vote', {
        'operation': op,
        'song': item['id'],
        'entry': item['entry'],
      });
      if (ticket != _epoch) return;
      if (op == 3 && current?['entry'] == item['entry']) {
        current = {
          ...current!,
          'liked': true,
          'likes': (item['likes'] ?? 0) + 1,
        };
      }
      await refresh();
    } catch (e) {
      if (ticket == _epoch) error = e.toString();
    } finally {
      if (ticket == _epoch) {
        pending.remove(key);
        notifyListeners();
      }
    }
  }

  Future<void> history({bool older = false}) async {
    if (!active || older && cursor == null) return;
    final ticket = ++_read;
    _chatTimer?.cancel();
    try {
      final page =
          await call('history', {'cursor': older ? cursor : null}) as Json;
      if (ticket != _read) return;
      String key(Json m) =>
          m['key'] ?? '${m["sender"]?["id"]}:${m["time"]}:${m["text"]}';
      final all = {for (final m in messages) key(m): m};
      final last = messages.lastOrNull?['time'] ?? 0;
      if (older || messages.isEmpty) cursor = page['next'];
      for (final m in (page['items'] as List).cast<Json>()) {
        if (!older &&
            !reading &&
            last > 0 &&
            m['time'] > last &&
            m['sender'] != null &&
            m['sender']['id'] != _owner &&
            !all.containsKey(key(m))) {
          unread++;
        }
        all[key(m)] = m;
      }
      messages = all.values.toList()
        ..sort((a, b) => (a['time'] as int).compareTo(b['time']));
      chatError = null;
    } catch (_) {
      if (ticket == _read) chatError = '消息同步中断，正在重连';
    } finally {
      if (ticket == _read) {
        _chatTimer = Timer(
          Duration(seconds: visible ? 2 : 10),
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
    if (!matching && !active) return;
    await call(matching ? 'cancel' : 'exit');
    if (ticket == _epoch) reset();
  });
  @override
  void dispose() {
    _stop();
    pair.session.removeListener(checkOwner);
    super.dispose();
  }
}
