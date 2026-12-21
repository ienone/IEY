import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';

void main() {
  test(
    'Catalog routes keep chart order, lookup limits and artist credits',
    () async {
      final calls = <(String, Json)>[];
      final songs = <Json>[
        {
          'id': 9,
          'title': '合唱',
          'album': '专辑',
          'duration': 10,
          'artists': ['甲', '乙'],
          'artistRefs': <Json>[
            {'id': 7, 'name': '甲'},
          ],
        },
      ];
      final catalog = Catalog(
        request: (section, fields) async {
          calls.add((section, fields));
          return switch (section) {
            'charts' => <Json>[
              {'id': 2, 'title': '新歌榜'},
            ],
            'playlist' => {'tracks': songs},
            'songs' || 'search' => songs,
            _ => fail(section),
          };
        },
      );
      final chart = (await catalog.charts()).single;
      final song = (await catalog.songs(chart: chart.id)).single;
      expect(song.artist, '甲 / 乙');
      expect(song.artistId, 7);
      expect(Track.online(song.toJson()).artist, song.artist);
      await catalog.songs();
      await catalog.songs(query: '合唱');
      await catalog.search('合唱', 'song', 24);
      expect(calls.map((c) => c.$1), [
        'charts',
        'playlist',
        'songs',
        'search',
        'search',
      ]);
      expect(calls[1].$2, {'id': 2, 'offset': 0});
      expect(calls[3].$2['limit'], 50);
      expect(calls[4].$2['offset'], 24);
      expect(calls[4].$2.containsKey('limit'), isFalse);
    },
  );

  test(
    'Concurrent port replies keep their owners, revisions and 64-bit IDs',
    () async {
      final dir = await Directory.systemTemp.createTemp('iey-port-');
      addTearDown(() => dir.delete(recursive: true));
      Future<Object?> store(int owner, Json action) => send({
        'op': 'checkpoint',
        'directory': dir.path,
        'owner': '$owner',
        'action': action,
      });

      await Future.wait([
        for (var i = 1; i <= 16; i++)
          () async {
            final queue = [
              {'id': (1 << 62) + i, 'name': '歌曲🎵\u0000$i', 'path': null},
            ];
            final revision = await store(i, {
              'kind': 'replace',
              'queue': queue,
              'head': {'index': 0, 'position': i, 'mode': 1},
            });
            final saved = await store(i, {'kind': 'read'}) as Json;
            expect(saved['revision'], revision);
            expect(saved['queue'], queue);
            final items = saved['queue'] as List;
            items.add(queue.single);
            expect(items.removeAt(0), queue.single);
            expect(items, queue);
            expect(saved['head']['position'], i);
          }(),
        expectLater(
          send({'op': 'invalid'}),
          throwsA(isA<MusicError>().having((e) => e.kind, 'kind', 'request')),
        ),
      ]);
    },
  );
}
