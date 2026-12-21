import 'dart:async';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/browse.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/checkpoint.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/local_library.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/core/updates.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';
import 'package:material_ui/material_ui.dart';

class _Controller extends ChangeNotifier {
  int releases = 0;
  @override
  void dispose() {
    releases++;
    super.dispose();
  }
}

class _Disk extends DesktopPlatform {
  _Disk(this.path);
  final String path;
  @override
  Future<String> get directory async => path;
}

class _Files extends Catalog {
  _Files(this.root);
  final String root;
  @override
  Future<String?> folder() async => root;
}

void main() {
  test(
    'Local folders deduplicate files and forgetting keeps the originals',
    () async {
      final dir = await Directory.systemTemp.createTemp('iey-library-');
      addTearDown(() => dir.delete(recursive: true));
      final absent = Directory.fromUri(dir.uri.resolve('missing'));
      await expectLater(
        Catalog().scan(absent.path),
        throwsA(isA<FileSystemException>()),
      );
      final sub = await Directory.fromUri(dir.uri.resolve('音乐/')).create();
      final file = await File.fromUri(sub.uri.resolve('试听.MP3')).create();
      final local = LocalLibrary(
        _Files(dir.path),
        _Disk(dir.path),
        persistent: false,
      );
      await local.pick(folder: true);
      await local.pick(folder: true);
      expect(local.tracks.single.path, file.path);
      await local.forget(local.tracks.single);
      expect(local.tracks, isEmpty);
      expect(await file.exists(), isTrue);
    },
  );

  test(
    'Desktop checkpoints preserve the queue across ordered writes and restarts',
    () async {
      final root = await Directory.systemTemp.createTemp('iey-test-');
      addTearDown(() => root.delete(recursive: true));
      final storage = _Disk(root.path);
      QueueCursor at(int ms) => QueueCursor(index: 0, position: ms, mode: 0);
      const tracks = [
        {'id': 1},
        {'id': 1},
      ];
      final revision = await storage.replaceQueue('7', tracks, at(1));
      await Future.wait([
        storage.moveCursor('7', revision, at(2)),
        storage.replaceQueue('8', [
          {'id': 2},
        ], at(3)),
      ]);
      await storage.preferences('{"mode":1}');
      final reopened = _Disk(root.path);
      expect(await reopened.preferences(), '{"mode":1}');
      final snapshot = (await reopened.resume('7'))!;
      expect(snapshot.queue, tracks);
      expect(snapshot.revision, revision);
      expect(snapshot.cursor.position, 2);
      await reopened.replaceQueue('7', [
        {'id': 9},
      ], at(0));
      await storage.moveCursor('7', revision, at(4000));
      expect((await reopened.resume('7'))?.cursor.position, 0);
      await reopened.forget('7');
      expect(await storage.resume('7'), isNull);
      expect((await storage.resume('8'))?.queue.single['id'], 2);
    },
  );
  test(
    'Release checks distinguish a prerelease from the same stable version',
    () {
      expect(isNewerRelease('v0.1.1', '0.1.1-alpha.8'), isTrue);
      expect(isNewerRelease('v0.1.1', '0.1.1+8'), isFalse);
      expect(isNewerRelease('v0.1.0', '0.1.1-alpha.8'), isFalse);
      expect(() => isNewerRelease('invalid', '0.1.1'), throwsFormatException);
    },
  );

  testWidgets('Listening time updates only statistics subscribers', (
    tester,
  ) async {
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    var rebuilds = 0;
    prefs.addListener(() => rebuilds++);
    prefs.listened(1500);
    await tester.pump(const Duration(seconds: 10));
    expect(prefs.statistics.value, 1);
    expect(rebuilds, 0);
    prefs.owner = 1;
    prefs.listened(500);
    expect(prefs.seconds(DateTime.now()), 0);
  });

  testWidgets('Volume changes only rebuild playback subscribers', (
    tester,
  ) async {
    final session = Session();
    final player = Player();
    addTearDown(session.dispose);
    addTearDown(player.dispose);
    int shell = 0, playback = 0;
    await tester.pumpWidget(
      PlaybackScope(
        player: player,
        child: Workspace(
          catalog: Catalog(),
          session: session,
          player: player,
          page: const Destination('home', '首页'),
          local: const [],
          back: () {},
          visit: (_) {},
          files: () {},
          queue: () {},
          together: () {},
          forget: (_) {},
          dismissSong: (_) {},
          child: Column(
            children: [
              Builder(
                builder: (context) {
                  Workspace.of(context);
                  shell++;
                  return const SizedBox();
                },
              ),
              Builder(
                builder: (context) {
                  Workspace.listening(context);
                  playback++;
                  return const SizedBox();
                },
              ),
            ],
          ),
        ),
      ),
    );
    await player.setVolume(.3);
    await tester.pump();
    expect(shell, 1);
    expect(playback, 2);
    await tester.pumpWidget(const SizedBox());
  });

  test('History can reopen settings without replacing a tab’s music page', () {
    const discovery = Destination('discovery', '发现');
    const mine = Destination('mine', '我的');
    final nav = MusicNavigation([discovery, mine], discovery);
    addTearDown(nav.dispose);
    nav.open(const Destination('playlist', '歌单', {'id': 42}));
    final playlist = nav.entry;
    nav.open(const Destination('settings', '设置'));
    final settings = nav.entry;
    nav.open(mine);
    nav.back();
    expect(nav.entry, same(settings));
    nav.forward();
    expect(nav.entry.page, mine);
    nav.open(discovery);
    expect(nav.entry, same(playlist));
  });

  test(
    'Discarded forward history survives only until the outgoing layer detaches',
    () {
      const home = Destination('home', '首页');
      final navigation = MusicNavigation([home], home);
      final root = navigation.entry.remember(_Controller.new);
      navigation.open(const Destination('search', '搜索'));
      final search = navigation.entry..attach();
      final data = search.remember(_Controller.new);
      navigation.back();
      navigation.forward();
      expect(navigation.entry.remember(_Controller.new), same(data));
      navigation.back();
      navigation.open(const Destination('local', '本地音乐'));
      expect(data.releases, 0);
      search.detach();
      expect(data.releases, 1);
      expect(root.releases, 0);
      navigation.dispose();
      expect(root.releases, 1);
      expect(data.releases, 1);
    },
  );
  test('A late page cannot repopulate a disposed visit', () async {
    final pending = Completer<Slice<int>>();
    final page = CatalogPage<int>((n) => n, (_) => pending.future);
    final loading = page.loadMore();
    page.dispose();
    pending.complete((items: [1], more: false, total: 1));
    await loading;
    expect(page.items, isEmpty);
  });
  test('Invalid stored indices fall back to the existing defaults', () {
    final prefs = Preferences(false)
      ..update({
        'mode': 7,
        'startup': -1,
        'align': '1',
        'size': false,
        'tools': ['favorite', 4, 'unknown', 'favorite'],
        'storeSearch': 'true',
        'user.guest.days': 'wrong',
        'user.guest.pins': [1, '2'],
      });
    addTearDown(prefs.dispose);
    expect(prefs.themeMode, ThemeMode.system);
    expect(prefs.startup, 0);
    expect(prefs.alignment, 1);
    expect(prefs.lyricScale, 1);
    expect(prefs.playerTools, ['favorite']);
    expect(prefs.option('storeSearch', false), isFalse);
    expect(prefs.pins, [1]);
    expect(prefs.seconds(DateTime(2026)), 0);
  });
}
