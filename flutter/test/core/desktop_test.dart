import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/desktop.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/media/controls.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/core/resume.dart';

class _TestFiles extends FileDesktop {
  _TestFiles(this.root);
  final Directory root;
  final audioRead = Completer<String?>();
  final restored = <int>[];

  @override
  Future<String> get directory async => root.path;
  @override
  Future<String?> audio([String? value]) =>
      value == null ? audioRead.future : super.audio(value);
  @override
  Future<Json?> resume(int owner) {
    restored.add(owner);
    return super.resume(owner);
  }

  Future<void> save(int owner) => checkpoint({
    'owner': owner,
    'index': 0,
    'mode': 0,
    'position': 4500,
    'queue': jsonEncode([
      Track(id: owner, title: '测试', artist: '艺人', duration: 8000).toJson(),
    ]),
  });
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
      expect(await files.resume(3), isNull);
    });

    test('A failed settings read leaves the checkpoint alone', () async {
      files.audioRead.complete('["old format"]');
      expect(await resume.switchAccount(3), isFalse);
      await resume.flush();
      expect(player.track, isNull);
      expect(files.restored, isEmpty);
      expect((await files.resume(3))?['position'], 4500);
    });

    test('The most recent login owns the queue and system commands', () async {
      await files.save(4);
      final first = resume.switchAccount(3);
      final second = resume.switchAccount(4);
      files.audioRead.complete('{"remember":true,"volume":0.2}');
      expect(await first, isFalse);
      expect(await second, isTrue);
      expect(files.restored, [4]);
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
    'A partial or wrong-account cursor retains the complete queue',
    () async {
      await files.save(3);
      final cursor = File.fromUri(files.root.uri.resolve('cursor-3.json'));
      for (final text in ['{', 'null', '{"owner":4,"position":600}']) {
        await cursor.writeAsString(text);
        expect((await files.resume(3))?['position'], 4500);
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
