import 'dart:convert';
import 'dart:ffi' show Abi;
import 'dart:io';

const _repo = 'ienone/IEY';
final _semver = RegExp(r'^v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$');

/// Desktop shells only open links built here. Never forward a release API's
/// arbitrary asset URL to the operating system.
final class ProjectLink {
  const ProjectLink._(this._path);
  final String _path;
  static const home = ProjectLink._('');
  static const issues = ProjectLink._('/issues');
  static const releases = ProjectLink._('/releases');
  String get url => 'https://github.com/$_repo$_path';
}

class Release {
  const Release._(this.tag, this.download);
  final String tag;
  final ProjectLink? download;
  ProjectLink get link => download ?? ProjectLink._('/releases/tag/$tag');

  factory Release.fromJson(Map<String, dynamic> data, Abi abi) {
    final tag = data['tag_name'];
    if (tag is! String || !_semver.hasMatch(tag) || !tag.startsWith('v')) {
      throw const FormatException('Invalid release tag');
    }
    final suffix = switch (abi) {
      Abi.macosArm64 => 'macOS-arm64.dmg',
      Abi.windowsX64 => 'Windows-x64.msi',
      Abi.linuxX64 => 'Ubuntu-amd64.deb',
      Abi.linuxArm64 => 'Ubuntu-arm64.deb',
      _ => null,
    };
    if (suffix != null && data['assets'] is List) {
      final name = 'IEY-$tag-$suffix';
      final link = ProjectLink._('/releases/download/$tag/$name');
      for (final item in data['assets'] as List) {
        if (item is Map &&
            item['name'] == name &&
            item['browser_download_url'] == link.url) {
          return Release._(tag, link);
        }
      }
    }
    return Release._(tag, null);
  }
}

Future<Release?> latestRelease() async {
  final http = HttpClient()
    ..userAgent = 'IEY'
    ..connectionTimeout = const Duration(seconds: 10);
  try {
    final request = await http.getUrl(
      Uri.https('api.github.com', '/repos/$_repo/releases/latest'),
    );
    request.headers.set(
      HttpHeaders.acceptHeader,
      'application/vnd.github+json',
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
    if (data is! Map<String, dynamic>) {
      throw const FormatException('Invalid release');
    }
    if (data['draft'] == true || data['prerelease'] == true) return null;
    return Release.fromJson(data, Abi.current());
  } finally {
    http.close(force: true);
  }
}

bool isNewerRelease(String tag, String? current) {
  List<int> parts(String value) {
    final match = _semver.firstMatch(value);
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
