import 'account.dart';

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
