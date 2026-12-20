import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/desktop.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/media/controls.dart';
import 'package:iey_flutter/core/media/system.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:integration_test/integration_test.dart';

import 'catalog_test.dart' show fixture;

class _SessionOnly extends FileDesktop {
  @override
  Future<String?> audio([String? value]) async => null;
}

Future<void> until(Future<bool> Function() test, String description) async {
  for (int i = 0; i < 40; i++) {
    if (await test()) return;
    await Future<void>.delayed(const Duration(milliseconds: 50));
  }
  fail('Timed out waiting for $description');
}

Future<ProcessResult> systemPlayer(List<String> args) =>
    Process.run('playerctl', ['--player=iey', ...args]);

Future<String> control(String field, [String? value]) async {
  final result = await systemPlayer([field, ?value]);
  expect(result.exitCode, 0, reason: result.stderr as String);
  return (result.stdout as String).trim();
}

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  test(
    'The desktop host accepts state, seek changes and session removal',
    () async {
      final controls = systemMediaControls();
      addTearDown(() => controls.update(null));
      MediaState media(bool playing, int position) => (
        key: 1,
        title: '本地试听',
        artist: 'IEY',
        album: '测试',
        cover: null,
        playing: playing,
        duration: 4000,
        position: position,
        canSeek: true,
        volume: 0.0,
      );
      await controls.update(media(true, 0));
      await controls.update(media(false, 1400));
      await controls.update(null);
      await controls.update(media(false, 100));
    },
  );

  if (!Platform.isLinux) return;
  test(
    'Linux media commands control the live decoder and respect opt-out',
    () async {
      final player = Player();
      addTearDown(player.dispose);
      final desktop = Desktop(
        player,
        openSearch: () {},
        openSettings: () {},
        platform: _SessionOnly(),
      );
      addTearDown(desktop.dispose);
      await desktop.attach();
      final first = await fixture();
      final second = Track(title: '第二首', artist: 'IEY', path: first.path);
      await player.select([first, second], 0);
      expect(player.playing, isTrue, reason: player.error);
      await until(
        () async => (await systemPlayer(['status'])).exitCode == 0,
        'MPRIS registration',
      );
      expect(await control('status'), 'Playing');
      await control('pause');
      expect(player.playing, isFalse);
      expect(await control('status'), 'Paused');
      expect(await control('metadata', 'xesam:title'), first.title);
      expect(await control('metadata'), isNot(contains(first.path!)));
      await control('position', '1.25');
      expect(player.clock.value.position, closeTo(1250, 45));
      await control('volume', '0.3');
      expect(player.volume, closeTo(.3, .01));
      await control('play');
      expect(player.playing, isTrue);
      await control('next');
      expect(player.index, 1);
      expect(await control('metadata', 'xesam:title'), second.title);
      await control('previous');
      expect(player.index, 0);
      await control('pause');
      desktop.enabled = false;
      await until(
        () async => (await systemPlayer(['status'])).exitCode != 0,
        'MPRIS opt-out',
      );
      desktop.enabled = true;
      await until(
        () async =>
            (await systemPlayer(['metadata', 'xesam:title'])).stdout
                .toString()
                .trim() ==
            first.title,
        'MPRIS reactivation',
      );
      player.clear();
      await until(
        () async => (await systemPlayer(['status'])).exitCode != 0,
        'removing the last track',
      );
    },
  );
}
