import 'package:material_ui/material_ui.dart';

import '../shell/workspace.dart';

/// Account recovery is available from every startup page.
class RestoreNotice extends StatelessWidget {
  const RestoreNotice({super.key});
  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    final error = session.error;
    if (error == null) return const SizedBox.shrink();
    final theme = Theme.of(context);
    return Semantics(
      liveRegion: true,
      child: Padding(
        padding: const EdgeInsets.only(bottom: 8),
        child: Material(
          color: theme.colorScheme.surfaceContainerHigh,
          borderRadius: BorderRadius.circular(16),
          child: Padding(
            padding: const EdgeInsets.fromLTRB(16, 6, 8, 6),
            child: Row(
              spacing: 6,
              children: [
                Expanded(child: Text(error, style: theme.textTheme.bodyMedium)),
                TextButton(
                  onPressed: session.continueAsGuest,
                  child: const Text('以游客继续'),
                ),
                FilledButton.tonal(
                  onPressed: session.restore,
                  child: const Text('重试'),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
