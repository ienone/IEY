import 'dart:io';

import 'package:flutter/foundation.dart'
    show consolidateHttpClientResponseBytes;

import 'account.dart';
import 'artwork_uri.dart';
import 'cover_cache.dart';
import 'desktop_platform.dart';

// Only numeric IDs in the private index may address a local cover. Never
// accept file paths from the network, history or a restored queue.
Uri? artworkSource(String? value) {
  if (value == null || !value.startsWith('iey-cover:')) {
    return networkArtwork(value);
  }
  final uri = Uri.tryParse(value);
  return uri != null && _indexedFile(uri) != null ? uri : null;
}

final _revision = RegExp(r'^v=([0-9a-f]{16})$');

String? _indexedFile(Uri uri) {
  if (uri.scheme != 'iey-cover' || uri.hasAuthority || uri.hasFragment) {
    return null;
  }
  final id = int.tryParse(uri.path, radix: 10);
  final version = _revision.firstMatch(uri.query)?.group(1);
  if (id == null || id < 1 << 62 || uri.path != '$id' || version == null) {
    return null;
  }
  return '$id-$version.cover';
}

Future<File> indexedCover(Uri source, DesktopPlatform platform) async {
  final name = _indexedFile(source);
  if (name == null) throw const FormatException('Invalid local cover');
  final root = Directory(await platform.libraryDirectory);
  return File.fromUri(root.uri.resolve(name));
}

final _covers = HttpClient()..connectionTimeout = const Duration(seconds: 10);

Future<DownloadedCover> downloadCover(Uri uri) async {
  const timeout = Duration(seconds: 15);
  final request = await _covers.getUrl(uri);
  final response = await request.close().timeout(timeout);
  if (response.statusCode != HttpStatus.ok) {
    await response.drain<void>().timeout(timeout);
    throw HttpException('Cover request failed (${response.statusCode})');
  }
  final control = response.headers[HttpHeaders.cacheControlHeader] ?? const [];
  final store =
      response.redirects.isEmpty &&
      !control.any(
        (v) => RegExp(
          r'no-store|no-cache|private',
          caseSensitive: false,
        ).hasMatch(v),
      );
  final bytes = await consolidateHttpClientResponseBytes(response)
      .timeout(timeout);
  return (bytes: bytes, cacheable: store);
}

class ArtworkRecovery {
  static final _recovered = <(int, String), Future<String?>>{};
  static Future<String?> fallback(int id, String url) {
    final k = (id, url);
    if (_recovered.length >= 64 && !_recovered.containsKey(k)) {
      _recovered.remove(_recovered.keys.first);
    }
    return _recovered.putIfAbsent(k, () async {
      try {
        return await library('track_cover', {'id': id}) as String?;
      } catch (_) {
        _recovered.remove(k);
        return null;
      }
    });
  }
}
