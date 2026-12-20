import 'dart:io';

import 'package:flutter/foundation.dart'
    show consolidateHttpClientResponseBytes;

import 'account.dart';
import 'cover_cache.dart';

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
