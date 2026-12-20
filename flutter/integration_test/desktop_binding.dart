import 'dart:async';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';

void initializeDesktopTests() {
  final binding = IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  // AppKit can turn on accessibility shortly after launching the runner.
  // Let Flutter register that process-wide handle before the per-test count.
  if (Platform.isMacOS) {
    setUpAll(() async {
      if (binding.platformDispatcher.semanticsEnabled) return;
      final ready = Completer<void>();
      void changed() {
        if (!ready.isCompleted) ready.complete();
      }

      binding.addSemanticsEnabledListener(changed);
      try {
        // The host may also leave accessibility disabled.
        await ready.future.timeout(
          const Duration(seconds: 1),
          onTimeout: () {},
        );
      } finally {
        binding.removeSemanticsEnabledListener(changed);
      }
    });
  }
}
