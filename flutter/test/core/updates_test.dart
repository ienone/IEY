import 'dart:ffi';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/updates.dart';

void main() {
  const repo = 'https://github.com/ienone/IEY';
  const tag = 'v1.2.3';
  const downloads = '$repo/releases/download/$tag';
  const packages = {
    Abi.macosArm64: 'macOS-arm64.dmg',
    Abi.windowsX64: 'Windows-x64.msi',
    Abi.linuxX64: 'Ubuntu-amd64.deb',
    Abi.linuxArm64: 'Ubuntu-arm64.deb',
  };
  Map<String, String> asset(String suffix) => {
    'name': 'IEY-$tag-$suffix',
    'browser_download_url': '$downloads/IEY-$tag-$suffix',
  };

  test(
    'Updates only select the installer matching the running ABI and tag',
    () {
      final data = {
        'tag_name': tag,
        'assets': [asset('Android-arm64.apk'), ...packages.values.map(asset)],
      };
      for (final entry in packages.entries) {
        final release = Release.fromJson(data, entry.key);
        expect(release.download?.url, '$downloads/IEY-$tag-${entry.value}');
      }
      expect(
        Release.fromJson(data, Abi.macosX64).link.url,
        '$repo/releases/tag/$tag',
      );
    },
  );

  test('Missing, mismatched and external downloads open the release page', () {
    for (final entry in [
      null,
      asset('Ubuntu-amd64.deb'),
      {
        ...asset('Windows-x64.msi'),
        'browser_download_url': 'https://github.com.invalid/IEY.exe',
      },
      {...asset('Windows-x64.msi'), 'name': 'IEY-v1.1.0-Windows-x64.msi'},
      {
        ...asset('Windows-x64.msi'),
        'browser_download_url': '$repo/releases/latest',
      },
    ]) {
      final release = Release.fromJson({
        'tag_name': tag,
        'assets': [entry],
      }, Abi.windowsX64);
      expect(release.download, isNull);
      expect(release.link.url, '$repo/releases/tag/$tag');
    }
    for (final bad in [
      'v1.2.3/../../',
      'v1.2.3-alpha.1',
      'v01.2.3',
      'v1.2.3#',
    ]) {
      expect(
        () => Release.fromJson({'tag_name': bad}, Abi.linuxX64),
        throwsFormatException,
      );
    }
  });
}
