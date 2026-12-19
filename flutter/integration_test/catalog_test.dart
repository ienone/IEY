import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/player.dart';
import 'package:iey_flutter/main.dart';
import 'package:iey_flutter/ui/seek_bar.dart';
import 'package:integration_test/integration_test.dart';

// Four seconds of silent, mono 16-bit PCM exercise the real decoder and clock.
Future<Track> fixture() async {
  const bytes = 4 * 16000;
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
  final file = await File('${dir.path}/silence.wav')
      .writeAsBytes(wav.buffer.asUint8List());
  return Track(title: 'silence', artist: 'test', path: file.path);
}

class FixtureCatalog extends Catalog {
  @override
  Future<List<Track>> open() async => [await fixture()];
}

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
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
      await Future<void>.delayed(const Duration(milliseconds: 950));
      expect(player.clock.value.position, greaterThan(0));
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
  testWidgets('The player bar controls the running decoder', (tester) async {
    await tester.pumpWidget(IeyApp(catalog: FixtureCatalog()));
    await tester.tap(
      find.byTooltip('打开本地音乐').evaluate().isEmpty
          ? find.text('打开本地音乐')
          : find.byTooltip('打开本地音乐'),
    );
    for (var i = 0; i < 50 && find.byTooltip('暂停').evaluate().isEmpty; i++) {
      await tester.pump(const Duration(milliseconds: 80));
    }
    expect(find.byType(PlaybackSeekBar), findsOneWidget);
    await tester.tap(find.byTooltip('暂停'));
    for (var i = 0; i < 20 && find.byTooltip('播放').evaluate().isEmpty; i++) {
      await tester.pump(const Duration(milliseconds: 80));
    }
    expect(find.byTooltip('播放'), findsOneWidget);
    await tester.tapAt(tester.getCenter(find.byType(PlaybackSeekBar)));
    await tester.pump(const Duration(milliseconds: 350));
    expect(find.text('0:02'), findsOneWidget);
  });
}
