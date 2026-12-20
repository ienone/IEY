import 'dart:convert';
import 'dart:io';

Future<String?> latestRelease() async {
  final http = HttpClient()
    ..userAgent = 'IEY Flutter'
    ..connectionTimeout = const Duration(seconds: 10);
  try {
    final request = await http.getUrl(
      Uri.https('api.github.com', '/repos/ienone/IEY/releases/latest'),
    );
    const timeout = Duration(seconds: 12);
    final response = await request.close().timeout(timeout);
    if (response.statusCode == 404) return null;
    if (response.statusCode != 200) {
      throw HttpException('Release check failed (${response.statusCode})');
    }
    final data = jsonDecode(
      await response.transform(utf8.decoder).join().timeout(timeout),
    );
    return data['tag_name'] as String;
  } finally {
    http.close(force: true);
  }
}

bool isNewerRelease(String tag, String? current) {
  List<int> parts(String value) {
    final match = RegExp(r'^v?(\d+)\.(\d+)\.(\d+)$').firstMatch(value);
    if (match == null) throw const FormatException('Invalid release version');
    return [for (var i = 1; i <= 3; i++) int.parse(match[i]!)];
  }

  final next = parts(tag);
  if (current == null) return true;
  final local = current.split('+').first;
  final now = parts(local.split('-').first);
  for (final (i, number) in next.indexed) {
    if (number != now[i]) return number > now[i];
  }
  return local.contains('-');
}
