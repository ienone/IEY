import 'dart:ffi';
import 'dart:io';

import 'package:code_assets/code_assets.dart';
import 'package:hooks/hooks.dart';

// Let Flutter embed and sign the Rust library with the app, including tests.
Future<void> main(List<String> args) => build(args, (input, output) async {
  if (!input.config.buildCodeAssets) return;
  final target = input.config.code;
  if (target.targetOS != OS.macOS) throw UnsupportedError('IEY requires macOS');
  final arch = switch (target.targetArchitecture) {
    Architecture.arm64 => 'aarch64',
    Architecture.x64 => 'x86_64',
    _ => throw UnsupportedError('Unsupported macOS architecture'),
  };
  final rust = input.packageRoot.resolve('../rust/');
  for (final path in ['Cargo.toml', 'Cargo.lock']) {
    output.dependencies.add(rust.resolve(path));
  }
  for (final crate in ['iey-flutter', 'iey-core', 'iey-audio']) {
    final dir = Directory.fromUri(rust.resolve('crates/$crate/'));
    await for (final file in dir.list(recursive: true)) {
      if (file is File) output.dependencies.add(file.uri);
    }
  }
  final host = Abi.current() == Abi.macosArm64 ? 'aarch64' : 'x86_64';
  final triple = '$arch-apple-darwin';
  final result = await Process.run(
    'cargo',
    [
      'build',
      '--locked',
      '--release',
      '-p',
      'iey-flutter',
      if (host != arch) ...['--target', triple],
    ],
    workingDirectory: rust.toFilePath(),
    environment: {'CARGO_TARGET_DIR': rust.resolve('target/').toFilePath()},
  );
  if (result.exitCode != 0) throw StateError(result.stderr.toString());
  final path = host == arch ? 'target/' : 'target/$triple/';
  final lib = input.outputDirectory.resolve('libiey_flutter.dylib');
  await File.fromUri(rust.resolve('${path}release/libiey_flutter.dylib'))
      .copy(lib.toFilePath());
  output.assets.code.add(
    CodeAsset(
      package: input.packageName,
      name: 'core/native.dart',
      linkMode: DynamicLoadingBundled(),
      file: lib,
    ),
  );
});
