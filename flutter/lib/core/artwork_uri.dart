/// Only public CDN artwork can be resized, cached on disk or sent to the
/// system media session. Preserve other network URLs for in-app display.
final _thumbnail = RegExp(r'^param=\d+y\d+$');

bool isPublicCover(Uri uri) =>
    uri.scheme == 'https' &&
    uri.host.endsWith('.music.126.net') &&
    uri.userInfo.isEmpty &&
    !uri.hasPort &&
    !uri.hasFragment &&
    (!uri.hasQuery || _thumbnail.hasMatch(uri.query));

Uri? networkArtwork(String? value) {
  if (value == null || value.isEmpty) return null;
  final uri = Uri.tryParse(value);
  if (uri == null ||
      uri.host.isEmpty ||
      uri.userInfo.isNotEmpty ||
      (uri.scheme != 'http' && uri.scheme != 'https')) {
    return null;
  }
  return uri.replace(scheme: 'https');
}
