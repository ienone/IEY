import 'dart:async';

import 'package:flutter/foundation.dart';

import 'account.dart';
import 'desktop.dart';
import 'native.dart';
import 'player.dart';
import 'preferences.dart';
import 'resume.dart';
import 'timeline.dart' show ListenReport;

/// Owns the live player and its account-scoped playback state.
class PlaybackSession {
  PlaybackSession(this.session, this.prefs)
    : player = Player(request: session.request) {
    player.onPlayed = prefs.record;
    player.listened = (delta) =>
        prefs.listened(delta, songId: player.track?.historyId);
    player.syncListening = () => prefs[PreferenceFlag.sync];
    player.onReport = _report;
  }

  final Session session;
  final Preferences prefs;
  final Player player;
  Desktop? _desktop;
  Resume? _resume;

  Future<void> _report(ListenReport report) async {
    if (session.id != report.owner) return;
    try {
      await session.change('report', {
        'id': report.song,
        'seconds': report.seconds,
        'source': report.source,
      });
    } on MusicError catch (error) {
      debugPrint('听歌记录同步失败 (${error.kind ?? error.code})');
    }
  }

  void attach({
    required Future<void> localReady,
    required VoidCallback openSearch,
    required VoidCallback openSettings,
  }) {
    final desktop = _desktop = Desktop(
      player,
      openSearch: openSearch,
      openSettings: openSettings,
      platform: prefs.platform,
    );
    _syncMediaSetting();
    prefs.addListener(_syncMediaSetting);
    final audio = desktop.attach();
    _resume = Resume(
      player,
      platform: prefs.platform,
      settingsReady: localReady.then((_) => audio),
    );
  }

  void _syncMediaSetting() {
    _desktop?.enabled = prefs[PreferenceFlag.media];
  }

  /// Capture the guest queue before clearing the player. A logout removes
  /// only the departing account's checkpoint, then reopens the guest queue.
  Future<void> activate({required bool initial}) async {
    final store = _resume;
    final previous = player.listenerId;
    final owner = session.id;
    if (previous != owner) {
      if (!initial && owner != null) unawaited(store?.flush());
      player.listenerId = owner;
      prefs.owner = owner;
      player.radio.reset();
      player.clear();
    }
    if (store == null) return;
    await Future.wait([
      if (owner == null && previous != null) store.forget(previous),
      _restore(store, owner, autoPlay: initial),
    ]);
  }

  Future<void> _restore(
    Resume store,
    int? owner, {
    required bool autoPlay,
  }) async {
    if (await store.switchAccount(owner) &&
        identical(store, _resume) &&
        autoPlay &&
        owner == session.id &&
        prefs[PreferenceFlag.auto] &&
        player.track != null &&
        player.selection == 0 &&
        !player.playing) {
      await player.toggle();
    }
  }

  Future<void> flush() async {
    await Future.wait([
      if (_resume case final store?) store.flush(),
      prefs.flush(),
      if (_desktop case final desktop?) desktop.flush(),
    ]);
  }

  void dispose() {
    prefs.removeListener(_syncMediaSetting);
    _resume?.dispose();
    _resume = null;
    _desktop?.dispose();
    player.dispose();
  }
}
