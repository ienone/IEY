import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/audio_output.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/checkpoint.dart';
import 'package:iey_flutter/core/desktop.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/media/controls.dart';
import 'package:iey_flutter/core/playback_session.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/core/resume.dart';

class _TestFiles extends DesktopPlatform {
  _TestFiles(this.root);
  final Directory root;
  final controls = _Controls();
  @override
  MediaControls mediaControls() => controls;
  final audioRead = Completer<String?>();
  final restored = <String>[];

  @override
  Future<String> get directory async => root.path;
  @override
  Future<String?> audio([String? value]) =>
      value == null ? audioRead.future : super.audio(value);
  @override
  Future<QueueCheckpoint?> resume(String owner) {
    restored.add(owner);
    return super.resume(owner);
  }

  Future<String> save(int owner) => replaceQueue(owner.toString(), [
    Track(id: owner, title: '测试', artist: '艺人', duration: 8000).toJson(),
  ], const QueueCursor(index: 0, mode: 0, position: 4500));
}

class _LoadingOutput extends AudioOutput {
  final loading = Completer<AudioFormat>();
  @override
  void beginSelection() {}
  @override
  void cancel() {}
  @override
  Future<AudioFormat> load(Track song, String quality) => loading.future;
}

class _DelayedFiles extends DesktopPlatform {
  final write = Completer<String>();
  final login = Completer<QueueCheckpoint?>();
  @override
  Future<QueueCheckpoint?> resume(String owner) =>
      owner == 'guest' ? Future.value() : login.future;
  @override
  Future<String> replaceQueue(
    String owner,
    List<Map<String, dynamic>> rows,
    QueueCursor cursor,
  ) => write.future;
}

class _Controls implements MediaControls {
  MediaHandler? handler;
  MediaState? state;
  @override
  void listen(MediaHandler? handler) => this.handler = handler;
  @override
  Future<void> update(MediaState? state) async => this.state = state;
}

void main() {
  late _TestFiles files;
  setUp(() async {
    final dir = await Directory.systemTemp.createTemp('iey-desktop-');
    files = _TestFiles(dir);
    addTearDown(() => dir.delete(recursive: true));
  });

  group('Desktop playback session', () {
    late Session session;
    late Preferences prefs;
    late PlaybackSession playback;
    final reports = <int>[];

    setUp(() {
      reports.clear();
      session = Session(
        request: (section, args) async {
          if (section == 'report') reports.add(args['owner'] as int);
          if (section == 'likes') return {'ids': [], 'tracks': []};
          return [];
        },
      );
      addTearDown(session.dispose);
      prefs = Preferences(false, platform: files);
      addTearDown(prefs.dispose);
      playback = PlaybackSession(session, prefs)
        ..attach(
          localReady: Future.value(),
          openSearch: () {},
          openSettings: () {},
        );
    });

    test(
      'Logout returns to the unsaved guest cursor and clears only the account',
      () async {
        addTearDown(playback.dispose);
        files.audioRead.complete(null);
        await files.save(3);
        await playback.activate(initial: true);
        final player = playback.player;
        player.restoreQueue(
          [
            const Track(
              path: '/a.wav',
              title: '游客曲目',
              artist: '本地',
              duration: 9000,
            ),
          ],
          0,
          900,
          0,
        );
        session.adopt({'id': 3});
        await playback.activate(initial: false);
        expect(prefs.owner, 3);
        expect(player.listenerId, 3);
        expect(player.track?.id, 3);
        expect(files.controls.state?.position, 4500);
        expect(files.controls.state?.title, '测试');
        prefs.set('media', false);
        expect(files.controls.state, isNull);
        prefs.set('media', true);
        player.onReport!((owner: 3, song: 3, source: null, seconds: 80));
        session.adopt(null);
        await playback.activate(initial: false);
        player.onReport!((owner: 3, song: 3, source: null, seconds: 80));
        await playback.flush();
        expect(reports, [3]);
        expect(prefs.owner, isNull);
        expect(player.listenerId, isNull);
        expect(player.track?.path, '/a.wav');
        expect(player.clock.value.position, 900);
        expect(files.controls.state?.title, '游客曲目');
        expect(await files.resume('3'), isNull);
        expect((await files.resume('guest'))?.cursor.position, 900);
      },
    );

    test(
      'Closing during startup leaves saved playback and media commands alone',
      () async {
        await files.save(3);
        session.adopt({'id': 3});
        final startup = playback.activate(initial: true);
        expect(files.controls.handler, isNotNull);
        playback.dispose();
        files.audioRead.complete('{"volume":0.2}');
        await startup;
        expect(files.controls.handler, isNull);
        expect(files.controls.state, isNull);
        expect(files.restored, isEmpty);
        expect((await files.resume('3'))?.cursor.position, 4500);
      },
    );
  });

  group('Startup playback settings', () {
    late Player player;
    late Desktop desktop;
    late Resume resume;
    late _Controls controls;
    setUp(() async {
      player = Player();
      addTearDown(player.dispose);
      controls = _Controls();
      desktop = Desktop(
        player,
        openSearch: () {},
        openSettings: () {},
        platform: files,
        controls: controls,
      );
      addTearDown(desktop.dispose);
      resume = Resume(player, platform: files, settingsReady: desktop.attach());
      addTearDown(resume.dispose);
      await files.save(3);
    });

    test('A fast account restore honors slow opt-out settings', () async {
      final restoring = resume.switchAccount(3);
      await Future<void>.delayed(Duration.zero);
      expect(files.restored, isEmpty);
      files.audioRead.complete('{"remember":false}');
      expect(await restoring, isFalse);
      await resume.flush();
      expect(player.track, isNull);
      expect(controls.state, isNull);
      expect(files.restored, isEmpty);
      expect(await files.resume('3'), isNull);
    });

    test('A muted restart keeps the last audible system volume', () async {
      files.audioRead.complete('{"volume":0.2}');
      await resume.switchAccount(3);
      await controls.handler!(MediaAction.volume, .37);
      player.toggleMute();
      expect(controls.state?.volume, 0);
      await desktop.flush();
      final stored = await File('${files.root.path}/audio.json').readAsString();
      final restarted = Player()..restoreSettings(jsonDecode(stored));
      addTearDown(restarted.dispose);
      expect(restarted.volume, 0);
      restarted.toggleMute();
      expect(restarted.volume, .37);
    });

    test('A failed settings read leaves the checkpoint alone', () async {
      files.audioRead.complete('["old format"]');
      expect(await resume.switchAccount(3), isFalse);
      await resume.flush();
      expect(player.track, isNull);
      expect(files.restored, isEmpty);
      expect((await files.resume('3'))?.cursor.position, 4500);
    });

    test('The most recent login owns the queue and system commands', () async {
      await files.save(4);
      final first = resume.switchAccount(3);
      final second = resume.switchAccount(4);
      files.audioRead.complete('{"remember":true,"volume":0.2}');
      expect(await first, isFalse);
      expect(await second, isTrue);
      expect(files.restored, ['4']);
      expect(player.track?.id, 4);
      expect(controls.state?.volume, .2);
      await controls.handler!(MediaAction.seek, 1000);
      expect(player.clock.value.position, 1000);
      desktop.enabled = false;
      expect(controls.state, isNull);
      await controls.handler!(MediaAction.seek, 2500);
      expect(player.clock.value.position, 1000);
    });
  });

  test(
    'Guest queue survives a restart without leaking to an account',
    () async {
      final player = Player();
      addTearDown(player.dispose);
      final store = Resume(player, platform: files);
      addTearDown(store.dispose);
      expect(await store.switchAccount(null), isFalse);
      const song = Track(
        title: '本地',
        artist: '未知',
        path: '/track.wav',
        duration: 5000,
      );
      player.restoreQueue([song], 0, 1450, 0);
      await store.flush();
      player.clear();
      expect(await store.switchAccount(3), isFalse);
      expect(player.track, isNull);
      await files.save(3);
      await store.forget(3);
      expect(await files.resume('3'), isNull);
      expect(await store.switchAccount(null), isTrue);
      expect(player.track?.path, song.path);
      expect(player.clock.value.position, 1450);
      expect(player.playing, isFalse);
      player.setRemember(false);
      await store.flush();
      expect(await files.resume('guest'), isNull);
    },
  );

  test(
    'Clearing while the first write is in flight still clears the file',
    () async {
      final player = Player();
      addTearDown(player.dispose);
      final store = Resume(player, platform: files);
      addTearDown(store.dispose);
      await store.switchAccount(3);
      player.restoreQueue(
        [const Track(id: 8, title: '测试', artist: 'a')],
        0,
        0,
        0,
      );
      final save = store.flush();
      player.clear();
      await store.flush();
      await save;
      expect(await files.resume('3'), isNull);
    },
  );

  test(
    'Exiting while a song loads saves the chosen slot and requested position',
    () async {
      final audio = _LoadingOutput();
      final player = Player(output: audio);
      final store = Resume(player, platform: files);
      addTearDown(player.dispose);
      addTearDown(store.dispose);
      await store.switchAccount(null);
      final request = player.select(
        const [
          Track(id: 3, title: 'first', artist: 'artist'),
          Track(id: 7, title: 'second', artist: 'artist'),
        ],
        1,
        start: 5800,
      );
      await Future<void>.delayed(Duration.zero);
      expect(player.busy, isTrue);
      await store.flush();
      player.clear();
      audio.loading.complete(const AudioFormat());
      await request;
      final saved = await files.resume('guest');
      expect(saved?.cursor.index, 1);
      expect(saved?.cursor.position, 5800);
    },
  );

  test('Flush waits for the guest snapshot even during login', () async {
    final delayed = _DelayedFiles();
    final player = Player();
    final store = Resume(player, platform: delayed);
    addTearDown(player.dispose);
    addTearDown(store.dispose);
    await store.switchAccount(null);
    player.restoreQueue(
      [const Track(id: 3, title: 'A', artist: 'a')],
      0,
      4100,
      0,
    );
    final saving = store.flush();
    player.clear();
    final login = store.switchAccount(2);
    var finished = false;
    final closing = store.flush().then((_) => finished = true);
    await Future<void>.delayed(Duration.zero);
    expect(finished, isFalse);
    delayed.write.complete('saved');
    await saving;
    await closing;
    expect(finished, isTrue);
    delayed.login.complete(null);
    await login;
  });

  test('Damaged queue metadata cannot leave a half restored player', () async {
    final player = Player();
    addTearDown(player.dispose);
    final store = Resume(player, platform: files);
    addTearDown(store.dispose);
    const cursor = QueueCursor(index: 0, mode: 2, position: 200);
    const song = Track(title: '测试', artist: 'a', duration: 1000);
    await files.replaceQueue('guest', [song.toJson()], cursor);
    expect(await store.switchAccount(null), isFalse);
    expect(player.queue, isEmpty);
    await files.replaceQueue('guest', [
      {...song.toJson(), 'id': 123, 'originalIndex': 999},
    ], cursor);
    expect(await store.switchAccount(null), isTrue);
    expect(player.track?.id, 123);
    expect(player.clock.value.position, 200);
  });

  test(
    'A partial or wrong-account cursor retains the complete queue',
    () async {
      await files.save(3);
      final cursor = File.fromUri(
        files.root.uri.resolve('playback/3.position'),
      );
      for (final text in [
        '{',
        'null',
        '{"revision":"wrong","head":{"index":0,"mode":1,"position":600}}',
      ]) {
        await cursor.writeAsString(text);
        expect((await files.resume('3'))?.cursor.position, 4500);
      }
    },
  );

  test(
    'Exit flush waits for an in-flight settings save with no timer',
    () async {
      final prefs = Preferences(true, platform: files);
      addTearDown(prefs.dispose);
      prefs.set('mode', 1);
      prefs.set('mode', 2);
      await prefs.flush();
      final next = Preferences(true, platform: _TestFiles(files.root));
      addTearDown(next.dispose);
      await next.load();
      expect(next.get('mode'), 2);
      await files.preferences('{"imageBytes":-1}');
      await next.load();
      expect(next.imageBytes, Preferences.defaultImageCache);
    },
  );
}
