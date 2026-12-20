import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/artwork.dart';
import 'package:iey_flutter/core/cached_request.dart';
import 'package:iey_flutter/core/cover_cache.dart';
import 'package:iey_flutter/core/media/controls.dart';
import 'package:iey_flutter/core/preferences.dart';
import 'package:iey_flutter/ui/design/cover_image.dart';
import 'package:iey_flutter/ui/settings/storage_settings.dart';
import 'package:material_ui/material_ui.dart';

final _a = Uri.parse('https://p1.music.126.net/a/1.jpg?param=64y64');
final _b = Uri.parse('https://p2.music.126.net/b/2.jpg');
final _c = Uri.parse('https://p2.music.126.net/c/3.jpg');

Future<int> _read(Uint8List bytes) async {
  if (bytes.isEmpty) throw const FormatException('bad cover');
  return bytes.first;
}

DownloadedCover _response(int value, {bool store = true}) =>
    (bytes: Uint8List.fromList([value, 1]), cacheable: store);

Future<void> _close(CoverCache disk) async {
  disk.dispose();
  await disk.settled;
}

// Widget tests run under a simulated clock. File I/O is covered separately.
class _SettingsCache extends CoverCache {
  _SettingsCache() : super(Future.value(null), Preferences.defaultDiskCache);
  @override
  int limit = Preferences.defaultDiskCache;
  @override
  int used = 4000000;
  @override
  Future<void> resize(int capacity) async {
    limit = capacity;
    notifyListeners();
  }

  @override
  Future<void> clear() async {
    used = 0;
    notifyListeners();
  }
}

void main() {
  test(
    'A failed or superseded cover lookup cannot poison the next lookup',
    () async {
      final requests = RequestCache<Uri, String?>(1);
      Future<String?> read(Uri key, Future<String?> Function() get) =>
          requests.read(key, get, keep: (value) => value != null);
      final old = Completer<String?>();
      final pending = read(_a, () => old.future);
      expect(read(_a, () async => 'duplicate'), same(pending));
      expect(await read(_b, () async => null), isNull);
      expect(requests.contains(_b), isFalse);
      await expectLater(
        read(_b, () async => throw const FormatException()),
        throwsFormatException,
      );
      expect(requests.contains(_b), isFalse);
      expect(await read(_a, () async => 'new'), 'new');
      old.complete(null);
      expect(await pending, isNull);
      expect(await read(_a, () async => 'duplicate'), 'new');
    },
  );

  test('Indexed artwork only accepts local track IDs and never file paths', () {
    for (final value in [
      'file:///example/item',
      'iey-cover:../file',
      'iey-cover://host/4611686018427387904',
      'iey-cover:4611686018427387904%2F..',
      'iey-cover:42',
      'iey-cover:4611686018427387904?v=../file',
      'iey-cover:4611686018427387904?v=1234567890abcdez',
    ]) {
      expect(artworkSource(value), isNull);
    }
    expect(
      artworkSource('iey-cover:4611686018427387904?v=1234567890abcdef')?.scheme,
      'iey-cover',
    );
    expect(artworkSource('http://p1.music.126.net/art.jpg')?.scheme, 'https');
  });
  test('Media controls and disk cache drop private and non-CDN URLs', () {
    expect(mediaArtwork('http://p2.music.126.net/b/2.jpg'), _b.toString());
    expect(mediaArtwork(_a.toString()), _a.toString());
    for (final value in [
      'iey-cover:4611686018427387904?v=1234567890abcdef',
      'https://p2.music.126.net/b/2.jpg?token=private',
      'https://p2.music.126.net/b/2.jpg?param=64y64&token=private',
      'https://p2.music.126.net/b/2.jpg#private',
      'https://p2.music.126.net.invalid/b/2.jpg',
      'https://user@p2.music.126.net/b/2.jpg',
      'https://p2.music.126.net:8443/b/2.jpg',
    ]) {
      expect(mediaArtwork(value), isNull, reason: value);
      expect(CoverCache.accepts(Uri.parse(value)), isFalse, reason: value);
    }
  });
  group('Cover files', () {
    late Directory root;
    late CoverCache disk;
    late List<Uri> fetched;
    Future<DownloadedCover> fetch(Uri source) async {
      fetched.add(source);
      return _response(fetched.length);
    }

    setUp(() async {
      root = await Directory.systemTemp.createTemp('iey-covers-');
      fetched = [];
      disk = CoverCache(Future.value(root), 4);
      await disk.settled;
    });
    tearDown(() async {
      await _close(disk);
      await root.delete(recursive: true);
    });

    test(
      'A restart reads existing bytes, with thumbnails kept separate',
      () async {
        expect(await disk.load(_a, fetch, _read), 1);
        await _close(disk);
        disk = CoverCache(Future.value(root), 4);
        expect(await disk.load(_a, fetch, _read), 1);
        final large = _a.replace(query: 'param=384y384');
        expect(await disk.load(large, fetch, _read), 2);
        expect(fetched, [_a, large]);
        expect(disk.used, 4);
      },
    );

    test(
      'Reads promote a file, trimming and clearing respect ownership',
      () async {
        final other = await File.fromUri(root.uri.resolve('other'))
            .writeAsString('keep');
        for (final uri in [_a, _b, _a, _c]) {
          await disk.load(uri, fetch, _read);
        }
        expect(await disk.load(_a, fetch, _read), 1);
        expect(fetched, [_a, _b, _c]);
        expect(await disk.load(_b, fetch, _read), 4);
        await disk.resize(2);
        expect(disk.used, 2);
        expect(await disk.load(_b, fetch, _read), 4);
        await disk.clear();
        expect(disk.used, 0);
        expect(await other.readAsString(), 'keep');
        expect(await disk.load(_a, fetch, _read), 5);
      },
    );

    test(
      'Corrupt files are evicted and failed decodes are never committed',
      () async {
        await disk.load(_a, fetch, _read);
        final file = await root.list().firstWhere(
          (e) => e.path.endsWith('.cover'),
        ) as File;
        await file.writeAsBytes([]);
        expect(await disk.load(_a, fetch, _read), 2);
        await expectLater(
          disk.load(_b, fetch, (bytes) async => throw const FormatException()),
          throwsFormatException,
        );
        expect(disk.used, 2);
        expect(await disk.load(_b, fetch, _read), 4);
      },
    );

    test('Clearing excludes downloads that started before the clear', () async {
      final started = Completer<void>();
      final delayed = Completer<DownloadedCover>();
      final pending = disk.load(_a, (uri) {
        started.complete();
        return delayed.future;
      }, _read);
      await started.future;
      await disk.clear();
      delayed.complete(_response(20));
      expect(await pending, 20);
      expect(disk.used, 0);
      expect(await disk.load(_a, fetch, _read), 1);
    });

    test(
      'Signed links, private responses and unrelated hosts stay off disk',
      () async {
        for (final uri in [
          _a.replace(query: 'token=fixture'),
          _b.replace(userInfo: 'fixture'),
          _b.replace(host: 'music.126.net.invalid'),
          _c.replace(scheme: 'http'),
        ]) {
          expect(CoverCache.accepts(uri), isFalse);
          await disk.load(uri, fetch, _read);
        }
        await disk.load(_a, (_) async => _response(1, store: false), _read);
        expect(disk.used, 0);
      },
    );
  });

  testWidgets('The provider decodes a persisted cover with no network access', (
    tester,
  ) async {
    final size = await tester.runAsync(() async {
      final root = await Directory.systemTemp.createTemp('iey-image-');
      var disk = CoverCache(Future.value(root), 1000000);
      try {
        final bytes = await File('linux/iey.png').readAsBytes();
        await disk.load(
          _a,
          (_) async => (bytes: bytes, cacheable: true),
          _read,
        );
        await _close(disk);
        disk = CoverCache(Future.value(root), 1000000);
        final provider = coverImage(_a, disk);
        final stream = provider.resolve(ImageConfiguration.empty);
        final decoded = Completer<ImageInfo>();
        final listener = ImageStreamListener(
          (image, _) => decoded.complete(image),
          onError: (Object error, StackTrace? stack) =>
              decoded.completeError(error, stack),
        );
        stream.addListener(listener);
        try {
          final frame = await decoded.future;
          final width = frame.image.width;
          frame.dispose();
          return width;
        } finally {
          stream.removeListener(listener);
          await provider.evict();
        }
      } finally {
        await _close(disk);
        await root.delete(recursive: true);
      }
    });
    expect(size, 256);
  });

  testWidgets('Storage settings expose the disk cache limits', (tester) async {
    final disk = _SettingsCache();
    final prefs = Preferences(false);
    addTearDown(prefs.dispose);
    addTearDown(disk.dispose);
    await tester.pumpWidget(
      CoverScope(
        disk: disk,
        child: Prefs(
          settings: prefs,
          child: const MaterialApp(home: Scaffold(body: StorageSettings())),
        ),
      ),
    );
    expect(find.text('封面磁盘缓存'), findsOneWidget);
    await tester.tap(find.text('调整上限').last);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextFormField), '15');
    await tester.pump();
    expect(
      tester
          .widget<FilledButton>(find.widgetWithText(FilledButton, '保存'))
          .onPressed,
      isNull,
    );
    await tester.enterText(find.byType(TextFormField), '32');
    await tester.pump();
    await tester.tap(find.text('保存'));
    await tester.pumpAndSettle();
    expect(prefs.diskBytes, 32000000);
    expect(disk.limit, 32000000);
    await tester.tap(find.text('清理缓存'));
    await tester.pumpAndSettle();
    expect(disk.used, 0);
    expect(find.text('图片缓存已清理'), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });
}
