import 'dart:ffi';
import 'dart:io';

import 'package:code_assets/code_assets.dart';
import 'package:hooks/hooks.dart';

// Let Flutter embed and sign the Rust library with the app, including tests.
Future<void> main(List<String> args) => build(args, (input, output) async {
  if (!input.config.buildCodeAssets) return;
  final target = input.config.code;
  final (platform, filename) = switch (target.targetOS) {
    OS.macOS => ('apple-darwin', 'libiey_flutter.dylib'),
    OS.linux => ('unknown-linux-gnu', 'libiey_flutter.so'),
    OS.windows => ('pc-windows-msvc', 'iey_flutter.dll'),
    _ => throw UnsupportedError('IEY requires a desktop target'),
  };
  final arch = switch (target.targetArchitecture) {
    Architecture.arm64 => 'aarch64',
    Architecture.x64 => 'x86_64',
    _ => throw UnsupportedError('Unsupported desktop architecture'),
  };
  final rust = input.packageRoot.resolve('../rust/');
  for (final path in ['Cargo.toml', 'Cargo.lock', '../version.properties']) {
    output.dependencies.add(rust.resolve(path));
  }
  for (final crate in ['iey-flutter', 'iey-core', 'iey-audio']) {
    final dir = Directory.fromUri(rust.resolve('crates/$crate/'));
    await for (final file in dir.list(recursive: true)) {
      if (file is File) output.dependencies.add(file.uri);
    }
  }
  final host = switch (Abi.current()) {
    Abi.macosArm64 || Abi.linuxArm64 || Abi.windowsArm64 => 'aarch64',
    _ => 'x86_64',
  };
  final triple = '$arch-$platform';
  final environment = {
    'CARGO_TARGET_DIR': rust.resolve('target/').toFilePath(),
  };
  if (target.targetOS == OS.macOS) {
    // Xcode can put its toolchain clang ahead of the SDK-aware /usr/bin shim.
    // The hook runs with a filtered environment, so restore the SDK explicitly.
    final sdk = await Process.run('xcrun', [
      '--sdk',
      'macosx',
      '--show-sdk-path',
    ]);
    final path = (sdk.stdout as String).trim();
    if (sdk.exitCode != 0 || path.isEmpty) {
      throw StateError('Cannot locate the macOS SDK: ${sdk.stderr}');
    }
    environment['SDKROOT'] = path;
    // Match Runner's deployment target, independently of the installed SDK.
    environment['MACOSX_DEPLOYMENT_TARGET'] = '12.0';
  }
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
    environment: environment,
  );
  if (result.exitCode != 0) throw StateError(result.stderr.toString());
  final path = host == arch ? 'target/' : 'target/$triple/';
  final lib = input.outputDirectory.resolve(filename);
  await File.fromUri(rust.resolve('${path}release/$filename'))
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
