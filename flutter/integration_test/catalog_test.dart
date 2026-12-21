import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'dart:ui' show PointerDeviceKind;

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart' show Session;
import 'package:iey_flutter/core/artwork.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/desktop_platform.dart';
import 'package:iey_flutter/core/local_library.dart';
import 'package:iey_flutter/core/lyrics.dart';
import 'package:iey_flutter/core/media/controls.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/core/resume.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/player/seek_bar.dart';
import 'package:iey_flutter/ui/shell/workspace.dart';
import 'package:material_ui/material_ui.dart' show Slider;
import 'package:qr_flutter/qr_flutter.dart';

import 'desktop_binding.dart';

// The real decoder keeps running while a debug runner waits for UI frames.
// Queue gestures need longer clips so natural track ends cannot move the rows.
Future<Track> fixture({String name = 'silence', int seconds = 4}) async {
  final bytes = seconds * 16000;
  final wav = ByteData(bytes + 44);
  void label(int offset, String value) =>
      wav.buffer.asUint8List().setAll(offset, value.codeUnits);
  label(0, 'RIFF');
  wav.setUint32(4, bytes + 36, Endian.little);
  label(8, 'WAVEfmt ');
  for (final entry in {16: 16, 24: 8000, 28: 16000, 40: bytes}.entries) {
    wav.setUint32(entry.key, entry.value, Endian.little);
  }
  for (final entry in {20: 1, 22: 1, 32: 2, 34: 16}.entries) {
    wav.setUint16(entry.key, entry.value, Endian.little);
  }
  label(36, 'data');
  final dir = await Directory.systemTemp.createTemp('iey-audio-');
  addTearDown(() => dir.delete(recursive: true));
  final file = await File.fromUri(dir.uri.resolve('$name.wav'))
      .writeAsBytes(wav.buffer.asUint8List());
  return Track(title: name, artist: 'test', path: file.path);
}

class FixtureCatalog extends Catalog {
  List<String>? selection;
  @override
  Future<List<String>> open() async => selection ?? [(await fixture()).path!];
}

class _PickedDirectory extends Catalog {
  _PickedDirectory(this.path);
  final String path;
  @override
  Future<String?> folder() async => path;
}

class _LibraryFiles extends DesktopPlatform {
  _LibraryFiles(this.path);
  final String path;
  List<String> grants = [];
  @override
  Future<String> get directory async => path;
  @override
  Future<List<String>> musicAccess([List<String>? paths]) async {
    if (paths != null) grants = List.of(paths);
    return grants;
  }
}

// Prefix the silent fixture with ID3v2.4 text frames and a one-pixel PNG.
// Frame lengths use seven bits per byte.
List<int> _withTags(Uint8List audio, String title, Uint8List cover) {
  List<int> size(int n) => [
    for (final shift in [21, 14, 7, 0]) (n >> shift) & 127,
  ];
  List<int> frame(String key, List<int> value) => [
    ...ascii.encode(key),
    ...size(value.length),
    0,
    0,
    ...value,
  ];
  final frames = [
    ...frame('TIT2', [3, ...utf8.encode(title)]),
    ...frame('TPE1', [3, ...utf8.encode('测试歌手')]),
    ...frame('TALB', [3, ...utf8.encode('本地专辑')]),
    ...frame('APIC', [3, ...ascii.encode('image/png'), 0, 3, 0, ...cover]),
  ];
  return [
    ...ascii.encode('ID3'),
    4,
    0,
    0,
    ...size(frames.length),
    ...frames,
    ...audio,
  ];
}

void main() {
  initializeDesktopTests();
  test(
    'An inactive QR ticket carries an expiry code across the bridge',
    () async {
      final session = Session();
      addTearDown(session.dispose);
      await expectLater(
        session.auth.poll(0),
        throwsA(isA<MusicError>().having((e) => e.kind, 'kind', 'qr_expired')),
      );
    },
  );
  test(
    'Anonymous catalog and audio output through the bundled Rust library',
    () async {
      final catalog = Catalog();
      final charts = await catalog.charts();
      expect(charts, isNotEmpty);
      expect(await catalog.songs(chart: charts.first.id), isNotEmpty);
      expect(await catalog.songs(query: '陈奕迅'), isNotEmpty);
      final songs = await catalog.songs();
      expect(songs, isNotEmpty);
      final player = Player();
      addTearDown(player.dispose);
      await player.setVolume(0);
      for (var i = 0; i < songs.length && i < 8; i++) {
        await player.select(songs, i);
        if (player.playing) break;
      }
      expect(player.playing, isTrue, reason: player.error);
      final start = player.clock.value.position;
      final selection = player.selection;
      for (
        var i = 0;
        i < 80 && player.playing && player.clock.value.position <= start;
        i++
      ) {
        await Future<void>.delayed(const Duration(milliseconds: 100));
      }
      expect(player.selection, selection);
      expect(
        player.clock.value.position,
        greaterThan(start),
        reason: 'Decoder: ${readClock()}, player: ${player.error}',
      );
      expect(player.playing, isTrue);
      await player.toggle();
      expect(player.playing, isFalse);
    },
  );
  test(
    'Local playback, pause, seek, recovery and latest selection win',
    () async {
      final song = await fixture();
      final rows = [song, song];
      final player = Player();
      addTearDown(player.dispose);
      await player.select([
        Track(title: 'missing', artist: 'test', path: '${song.path}.missing'),
      ], 0);
      expect(player.error, isNotNull);
      await player.select(rows, 0);
      expect(player.playing, isTrue, reason: player.error);
      await player.toggle();
      expect(player.playing, isFalse);
      await player.seek(1500);
      expect(player.clock.value.position, closeTo(1500, 40));
      await player.toggle();
      expect(player.playing, isTrue);
      await player.step(-1);
      expect(player.index, 1);
      await Future.wait([player.select(rows, 1), player.select(rows, 0)]);
      expect(player.index, 0);
      expect(player.playing, isTrue);
      await player.toggle();
    },
  );
  test(
    'Folder import, LRC parsing, and mixed local queue restoration',
    () async {
      final song = await fixture();
      final dir = File(song.path!).parent;
      await File.fromUri(dir.uri.resolve('unrelated.txt'))
          .writeAsString('fixture');
      final file = await File.fromUri(dir.uri.resolve('silence.lrc'))
          .writeAsString('[00:00.20]first\n[00:01.80]second');
      expect((await Catalog().scan(dir.path)).single, song.path);
      final lyrics = LyricSource();
      final lines = await lyrics.load(song);
      expect(lines.last['ms'], 1800);
      final gbk = await File.fromUri(
        dir.uri.resolve('另选.lrc'),
      ).writeAsBytes([...ascii.encode('[00:01.00]'), 0xd6, 0xd0, 0xce, 0xc4]);
      expect((await lyrics.load(song, path: gbk.path)).single['text'], '中文');
      await file.writeAsBytes([
        0xff,
        0xfe,
        for (final code in '[00:02.00]歌词'.codeUnits) ...[code & 255, code >> 8],
      ]);
      expect((await lyrics.load(song, retry: true)).single['text'], '歌词');
      final owner = -DateTime.now().microsecondsSinceEpoch;
      addTearDown(() async {
        await desktopPlatform.forget(owner.toString());
      });
      final player = Player();
      final store = Resume(player);
      addTearDown(player.dispose);
      addTearDown(store.dispose);
      await store.switchAccount(owner);
      player.restoreQueue(
        [const Track(id: 1, title: 'a', artist: 'a'), song],
        1,
        1300,
        3,
      );
      await store.flush();
      player.clear();
      await store.switchAccount(owner);
      expect(player.track?.path, song.path);
      expect(player.clock.value.position, 1300);
      expect(player.mode, 3);
      await player.toggle();
      expect(player.playing, isTrue, reason: player.error);
      // The engine enables its FFT on demand and publishes on the next audio callback.
      var frame = readSpectrum();
      final wait = Stopwatch()..start();
      while (frame.isEmpty && wait.elapsed < const Duration(seconds: 4)) {
        await Future<void>.delayed(const Duration(milliseconds: 40));
        frame = readSpectrum();
      }
      expect(frame.length, 64, reason: 'Playback state: ${readClock()}');
      await player.toggle();
    },
  );
  test('Save and restore a duplicate queue without autoplay or cross-account leakage', () async {
    final owner = -DateTime.now().microsecondsSinceEpoch;
    addTearDown(() async {
      await desktopPlatform.forget(owner.toString());
    });
    const a = Track(id: 1, title: 'A', artist: 'artist', duration: 60000);
    const b = Track(id: 2, title: 'B', artist: 'artist', duration: 40000);
    final player = Player();
    addTearDown(player.dispose);
    final store = Resume(player);
    addTearDown(store.dispose);
    await store.switchAccount(owner);
    player.restoreQueue([a, b, a], 2, 12000, 1);
    await store.flush();
    player.clear();
    await store.switchAccount(owner - 1);
    expect(player.track, isNull);
    await store.switchAccount(owner);
    expect(player.queue.map((t) => t.id), [1, 2, 1]);
    expect(player.index, 2);
    expect(player.mode, 1);
    expect(player.clock.value.position, 12000);
    expect(player.playing, isFalse);
    await player.cycle();
    expect(player.index, 0);
    await player.cycle();
    expect(player.index, 2);
    player.setRemember(false);
    await store.flush();
    expect(await desktopPlatform.resume(owner.toString()), isNull);
  });
  test('Folder import restores tags and private artwork without touching the source', () async {
    final song = await fixture();
    final file = File(song.path!);
    final audio = await file.readAsBytes();
    final art = base64Decode(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
    );
    await file.writeAsBytes(_withTags(audio, '歌曲一', art));
    final data = await Directory.systemTemp.createTemp('iey-index-');
    addTearDown(() => data.delete(recursive: true));
    final disk = _LibraryFiles(data.path);
    LocalLibrary open() => LocalLibrary(
      _PickedDirectory(file.parent.path),
      disk,
      persistent: true,
    );
    final library = open();
    final damaged = File.fromUri(file.parent.uri.resolve('bad.MP3'));
    await damaged.writeAsString('not audio');
    final result = (await library.pick(folder: true))!;
    expect(result.skipped, 1);
    final track = result.tracks.single;
    expect(track.id, isNull);
    expect(track.historyId, greaterThanOrEqualTo(1 << 62));
    expect(track.title, '歌曲一');
    expect(track.artist, '测试歌手');
    expect(track.album, '本地专辑');
    expect(track.duration, 4000);
    expect(await library.saveAccess(), isTrue);
    expect(disk.grants, [file.parent.path]);
    final uri = artworkSource(track.cover)!;
    expect(uri.scheme, 'iey-cover');
    expect(mediaArtwork(track.cover), isNull);
    final image = await indexedCover(uri, disk);
    expect(await image.readAsBytes(), art);
    final restored = open();
    await restored.restore();
    expect(restored.tracks.single.toJson(), track.toJson());
    await file.writeAsString('truncated');
    final retry = (await restored.pick(folder: true))!;
    expect(retry.skipped, 2);
    expect(retry.tracks, isEmpty);
    expect(restored.tracks.single.toJson(), track.toJson());
    final replacement = Uint8List.fromList([...art, 0]);
    final updated = _withTags(audio, '歌曲二', replacement);
    await file.writeAsBytes(updated);
    await restored.pick(folder: true);
    final next = restored.tracks.single;
    expect(next.title, '歌曲二');
    expect(next.historyId, track.historyId);
    final nextImage = await indexedCover(artworkSource(next.cover)!, disk);
    expect(nextImage.path, isNot(image.path));
    expect(await nextImage.readAsBytes(), replacement);
    expect(await image.exists(), isFalse);
    await restored.forget(next);
    await restored.saveAccess();
    expect(disk.grants, isEmpty);
    expect(await nextImage.exists(), isFalse);
    expect(await file.readAsBytes(), updated);
    await restored.restore();
    expect(restored.tracks, isEmpty);
  });
  testWidgets('The player bar opens each file selection as a distinct queue', (
    tester,
  ) async {
    final a = (await fixture(seconds: 60)).path!;
    final b = (await fixture(seconds: 60)).path!;
    final catalog = FixtureCatalog();
    await tester.pumpWidget(IeyApp(catalog: catalog));
    Workspace workspace() =>
        tester.widget<Workspace>(find.byType(Workspace).first);
    final player = workspace().player;
    Future<void> open(List<String> paths) async {
      catalog.selection = paths;
      final before = player.selection;
      await tester.tap(find.bySemanticsLabel('打开本地音乐'));
      for (
        var i = 0;
        i < 50 && (player.selection == before || player.busy);
        i++
      ) {
        await tester.pump(const Duration(milliseconds: 80));
      }
      expect(player.queue.map((song) => song.path), paths);
      expect(player.playing, isTrue, reason: player.error);
      expect(player.index, 0);
    }

    await open([a]);
    await open([a, b]);
    await open([b]);
    expect(player.source, isNull);
    // Opening files starts an independent queue. The matching library row
    // still reports actual playback even though a tap would switch queues.
    workspace().go('local', '本地音乐');
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 550));
    expect(find.bySemanticsLabel(RegExp('正在播放')), findsWidgets);
    await player.toggle();
    await tester.pump(const Duration(milliseconds: 150));
    expect(find.bySemanticsLabel(RegExp('已暂停')), findsWidgets);
    const all = PlaySource('local', '本地音乐');
    await player.fromSource(all, workspace().local);
    expect(player.queue.map((song) => song.path), [a, b]);
    expect(player.owns(all), isTrue);
    workspace().forget(workspace().local.last);
    await tester.pump(const Duration(milliseconds: 100));
    expect(workspace().local.single.path, a);
    expect(player.owns(all), isFalse);
    expect(player.playing, isTrue);
    await player.fromSource(all, workspace().local);
    expect(player.queue.single.path, a);
    player.clear();
    await tester.pump(const Duration(milliseconds: 300));
  });

  testWidgets(
    'The player bar queue takes one selection per mouse double-click',
    (tester) async {
      final paths = <String>[];
      for (final name in ['云海', '星辰', '落日', '远山', '晨雾']) {
        paths.add((await fixture(name: name, seconds: 60)).path!);
      }
      final catalog = FixtureCatalog()..selection = paths;
      await tester.pumpWidget(IeyApp(catalog: catalog));
      final player = tester
          .widget<Workspace>(find.byType(Workspace).first)
          .player;
      await tester.tap(find.bySemanticsLabel('打开本地音乐'));
      for (var i = 0; i < 50 && !player.playing; i++) {
        await tester.pump(const Duration(milliseconds: 80));
      }
      await tester.pump(const Duration(milliseconds: 550));
      expect(player.track?.path, paths.first);
      final position = tester.getCenter(find.text('星辰').first);
      final mouse = await tester.createGesture(kind: PointerDeviceKind.mouse);
      for (final ms in [20, 120]) {
        await mouse.down(position, timeStamp: Duration(milliseconds: ms));
        await mouse.up(timeStamp: Duration(milliseconds: ms + 30));
        await tester.pump(const Duration(milliseconds: 80));
        expect(player.track?.path, paths[1]);
      }
      await tester.pump(const Duration(milliseconds: 380));
      await mouse.down(position, timeStamp: const Duration(milliseconds: 600));
      await mouse.up(timeStamp: const Duration(milliseconds: 640));
      await tester.pump(const Duration(milliseconds: 85));
      expect(player.track?.path, paths[2]);
      // A rapid move to the next row is a distinct selection.
      final adjacent = tester.getCenter(find.text('晨雾').first);
      await mouse.down(adjacent, timeStamp: const Duration(milliseconds: 760));
      await mouse.up(timeStamp: const Duration(milliseconds: 800));
      await tester.pump();
      expect(player.track?.path, paths[4]);
      await mouse.removePointer();
      player.clear();
      await tester.pump(const Duration(milliseconds: 300));
    },
  );

  testWidgets('The player bar controls the running decoder', (tester) async {
    await tester.pumpWidget(IeyApp(catalog: FixtureCatalog()));
    await tester.tap(find.bySemanticsLabel('打开本地音乐'));
    for (
      var i = 0;
      i < 50 && find.bySemanticsLabel('暂停').evaluate().isEmpty;
      i++
    ) {
      await tester.pump(const Duration(milliseconds: 80));
    }
    expect(find.byType(PlaybackSeekBar), findsOneWidget);
    await tester.tap(find.bySemanticsLabel('暂停'));
    for (
      var i = 0;
      i < 20 && find.bySemanticsLabel('播放').evaluate().isEmpty;
      i++
    ) {
      await tester.pump(const Duration(milliseconds: 80));
    }
    expect(find.bySemanticsLabel('播放'), findsOneWidget);
    final bar = find.byType(PlaybackSeekBar);
    final slider = find.descendant(of: bar, matching: find.byType(Slider));
    await tester.tap(slider);
    await tester.pump(const Duration(milliseconds: 350));
    final progress = tester.widget<PlaybackSeekBar>(bar);
    expect(progress.clock.value.position, closeTo(2000, 40));
    if (progress.showTimes) expect(find.text('0:02'), findsOneWidget);
  });
  testWidgets(
    'A fresh QR challenge can be cancelled or switched without submitting credentials',
    (tester) async {
      await tester.pumpWidget(IeyApp(catalog: FixtureCatalog()));
      await tester.tap(find.text('登录'));
      for (
        var i = 0;
        i < 100 && find.byType(QrImageView).evaluate().isEmpty;
        i++
      ) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.byType(QrImageView), findsOneWidget);
      await tester.pump(const Duration(milliseconds: 400));
      await tester.tap(find.text('密码'));
      for (var i = 0; i < 80 && find.text('手机号或网易邮箱').evaluate().isEmpty; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.text('手机号或网易邮箱'), findsOneWidget);
      await tester.tap(find.bySemanticsLabel('关闭登录'));
      await tester.pump(const Duration(milliseconds: 500));
      expect(find.text('登录'), findsOneWidget);
    },
  );
}
