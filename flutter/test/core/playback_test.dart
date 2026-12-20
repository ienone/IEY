import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/audio_output.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/listening_history.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/core/player.dart';

const songs = [
  Track(id: 101, title: 'one', artist: 'test', duration: 60000),
  Track(id: 102, title: 'two', artist: 'test', duration: 60000),
];

class _Decoder extends AudioOutput {
  int duration = 60000;
  int position = 0;
  int loads = 0;
  bool playing = false;
  bool ended = false;
  bool failed = false;
  AudioFormat format = const AudioFormat();
  bool reject = false;
  bool rejectPause = false;
  Completer<void>? loading;

  @override
  PlaybackSample get sample => (
    position: position,
    duration: duration,
    playing: playing,
    ended: ended,
    failed: failed,
  );

  @override
  void beginSelection() {
    playing = false;
  }

  @override
  void cancel() {
    playing = false;
  }

  @override
  void volume(double level) {}
  @override
  void equalizer(List<int> bands, int balance) {}
  @override
  Future<AudioFormat> load(Track song, String quality) async {
    loads++;
    await loading?.future;
    position = 0;
    playing = ended = failed = false;
    return format;
  }

  @override
  Future<QualityChange> changeQuality(
    int id,
    String quality,
    AudioFormat current,
  ) async {
    duration = 1200;
    position = 0;
    playing = false;
    return (format: AudioFormat(quality: quality), kept: null);
  }

  @override
  Future<void> seek(int ms) async {
    if (reject || ms > duration) throw const MusicError('跳转失败');
    position = ms;
    ended = ms == duration;
    if (ended) playing = false;
  }

  @override
  Future<void> play() async {
    if (ended) throw const MusicError('已经结束');
    playing = true;
  }

  @override
  Future<void> pause() async {
    if (rejectPause) throw const MusicError('片段已结束');
    playing = false;
  }
}

void main() {
  test(
    'Resuming a selection refreshes its time but replaying the row adds a play',
    () async {
      final history = ListeningHistory(null, null);
      final player = Player(output: _Decoder());
      addTearDown(player.dispose);
      var now = 1000;
      player.onPlayed = (song, {required selection}) =>
          history.record(song, now, selection: selection);
      await player.select(songs, 0);
      now = 2000;
      await player.seek(500);
      await player.toggle();
      expect(history.stats(101)?.at, 1000);
      now = 3000;
      await player.toggle();
      expect(history.stats(101)?.at, 3000);
      expect(history.stats(101)?.firstAt, 1000);
      expect(history.stats(101)?.count, 1);
      now = 4000;
      await player.select(player.queue, 0);
      expect(history.stats(101)?.at, 4000);
      expect(history.stats(101)?.count, 2);
    },
  );

  test(
    'Preview timestamps are clipped against the actual decoder duration',
    () {
      const excerpt = AudioFormat(start: 30000, end: 60000, origin: 30000);
      expect(excerpt.decoderPosition(1000, 29990), 0);
      expect(excerpt.decoderPosition(36000, 29990), 6000);
      expect(excerpt.decoderPosition(60000, 29990), 29990);
      expect(excerpt.decoderPosition(80000, null), 30000);
      const full = AudioFormat(start: 30000, end: 60000);
      expect(full.decoderPosition(1000, 80000), 30000);
      expect(full.decoderPosition(70000, 80000), 60000);
    },
  );

  test(
    'Rejected seeks preserve the running decoder and real pause action',
    () async {
      final audio = _Decoder();
      final player = Player(output: audio);
      addTearDown(player.dispose);
      await player.select(songs, 0);
      audio.position = 1000;
      audio.reject = true;
      await player.seek(2000);
      expect(player.error, '跳转失败');
      expect(player.playing, isTrue);
      expect(player.canSeek, isTrue);
      expect(player.clock.value.position, 1000);
      await player.toggle();
      expect(audio.playing, isFalse);
      expect(audio.loads, 1);
      await player.seek(100);
      expect(player.playing, isFalse);
      expect(player.canSeek, isTrue);
      audio.failed = true;
      await player.seek(50);
      expect(player.canSeek, isFalse);
    },
  );

  test(
    'A shorter replacement stream resumes within its playable portion',
    () async {
      final audio = _Decoder();
      final player = Player(output: audio);
      addTearDown(player.dispose);
      await player.select(songs, 0, start: 1300);
      expect(await player.setQuality('higher'), isNull);
      expect(player.format.quality, 'higher');
      expect(player.playing, isTrue);
      expect(audio.position, 1199);
    },
  );

  test(
    'Only the last selection can play when an earlier load completes late',
    () async {
      final audio = _Decoder()..loading = Completer<void>();
      final player = Player(output: audio);
      addTearDown(player.dispose);
      final first = player.select(songs, 0);
      await Future<void>.delayed(Duration.zero);
      expect(audio.loads, 1);
      final next = player.select(songs, 1);
      audio.loading!.complete();
      await Future.wait([first, next]);
      expect(player.track, same(songs[1]));
      expect(player.playing, isTrue);
      player.clear();
      expect(audio.playing, isFalse);
    },
  );

  testWidgets('Finishing a preview never sends pause to the next song', (
    tester,
  ) async {
    final audio = _Decoder()
      ..format = const AudioFormat(start: 0, end: 30000)
      ..rejectPause = true;
    final player = Player(output: audio);
    await player.select(songs, 0);
    audio.format = const AudioFormat();
    audio.position = 30000;
    await tester.pump(const Duration(milliseconds: 250));
    expect(player.index, 1);
    expect(player.playing, isTrue);
    expect(player.error, isNull);
    player.dispose();
  });

  testWidgets(
    'A timer expiring during a load catches the replacement selection',
    (tester) async {
      final audio = _Decoder()..loading = Completer<void>();
      final player = Player(output: audio);
      player.sleep(1);
      final first = player.select(songs, 0);
      await tester.pump();
      expect(audio.loads, 1);
      await tester.pump(const Duration(minutes: 1));
      final next = player.select(songs, 1);
      audio.loading!.complete();
      await Future.wait([first, next]);
      await tester.pump();
      expect(player.index, 1);
      expect(player.busy, isFalse);
      expect(audio.playing, isFalse);
      expect(player.playing, isFalse);
      player.dispose();
    },
  );

  testWidgets('An expired timer clears the badge even while paused', (
    tester,
  ) async {
    final audio = _Decoder();
    final player = Player(output: audio);
    await player.select(songs, 0, play: false);
    player.sleep(1);
    var elapsed = false;
    player.addListener(() => elapsed = player.stopAt == null);
    await tester.pump(const Duration(minutes: 1));
    expect(elapsed, isTrue);
    expect(audio.playing, isFalse);
    player.dispose();
  });

  testWidgets('A timer waiting for the decoder cannot call a disposed player', (
    tester,
  ) async {
    final audio = _Decoder()..loading = Completer<void>();
    final player = Player(output: audio);
    player.sleep(1);
    final task = player.select(songs, 0);
    await tester.pump(const Duration(minutes: 1));
    player.dispose();
    audio.loading!.complete();
    await task;
    await tester.pump();
    expect(tester.takeException(), isNull);
    expect(audio.playing, isFalse);
  });

  test(
    'Sleep after song resumes with the next row and respects repeat',
    () async {
      final audio = _Decoder();
      final player = Player(output: audio);
      addTearDown(player.dispose);
      await player.select(songs, 0);
      player.afterSong();
      await player.seek(60000);
      expect(player.sleepAfterSong, isFalse);
      expect(player.playing, isFalse);
      expect(player.index, 0);
      await player.toggle();
      expect(player.index, 1);
      expect(player.playing, isTrue);
      player.changeMode(1);
      player.afterSong();
      await player.seek(60000);
      await player.toggle();
      expect(player.index, 1);
      expect(player.playing, isTrue);
      expect(audio.position, 0);
      player.afterSong();
      await player.select(songs, 0);
      expect(player.sleepAfterSong, isFalse);
    },
  );

  testWidgets('Seek discontinuities do not count toward the listening report', (
    tester,
  ) async {
    final audio = _Decoder();
    final player = Player(output: audio);
    final reports = <int>[];
    player.listenerId = 17;
    player.syncListening = () => true;
    player.onReport = (report) => reports.add(report.seconds);
    await player.select(songs, 0);
    audio.position = 1100;
    await tester.pump(const Duration(milliseconds: 250));
    await player.seek(2500);
    player.afterSong();
    await player.seek(60000);
    expect(reports, [1]);
    player.dispose();
  });
}
