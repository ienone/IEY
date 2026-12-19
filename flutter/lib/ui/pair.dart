import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/pair.dart';
import 'workspace.dart';

Future<void> showPair(BuildContext context, PairSession pair) =>
    showDialog<void>(context: context, builder: (_) => _PairDialog(pair));

class _PairDialog extends StatefulWidget {
  const _PairDialog(this.pair);
  final PairSession pair;
  @override
  State<_PairDialog> createState() => _PairDialogState();
}

class _PairDialogState extends State<_PairDialog> {
  final invitation = TextEditingController();
  bool copied = false;
  @override
  void dispose() {
    invitation.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final pair = widget.pair;
    return ListenableBuilder(
      listenable: pair,
      builder: (context, _) {
        final link = pair.link;
        return AlertDialog(
          title: const Text('一起听'),
          scrollable: true,
          content: SizedBox(
            width: 400,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                if (link == null) ...[
                  const Text('和一位朋友同步在线歌曲、队列和播放进度。'),
                  const SizedBox(height: 16),
                  FilledButton.icon(
                    icon: const Icon(Icons.headphones_rounded),
                    onPressed: pair.busy ? null : () => pair.connect(null),
                    label: const Text('创建或恢复双人房间'),
                  ),
                  const SizedBox(height: 20),
                  TextField(
                    controller: invitation,
                    decoration: const InputDecoration(labelText: '粘贴邀请链接'),
                    onSubmitted: (q) {
                      if (q.trim().isNotEmpty) pair.connect(q.trim());
                    },
                  ),
                  const SizedBox(height: 8),
                  ValueListenableBuilder(
                    valueListenable: invitation,
                    builder: (_, v, _) => FilledButton.tonal(
                      onPressed: pair.busy || v.text.trim().isEmpty
                          ? null
                          : () => pair.connect(v.text.trim()),
                      child: const Text('加入房间'),
                    ),
                  ),
                ] else ...[
                  const Text('已连接双人房间，关闭此窗口会继续同步。'),
                  const SizedBox(height: 12),
                  FilledButton.tonalIcon(
                    onPressed: () async {
                      await Clipboard.setData(ClipboardData(text: link));
                      if (mounted) setState(() => copied = true);
                    },
                    icon: const Icon(Icons.copy_rounded),
                    label: Text(copied ? '已复制' : '复制邀请链接'),
                  ),
                ],
                if (pair.busy) const LinearProgressIndicator(),
                if (pair.error != null)
                  Text(
                    pair.error!,
                    style: TextStyle(
                      color: Theme.of(context).colorScheme.error,
                    ),
                  ),
              ],
            ),
          ),
          actions: [
            if (link != null)
              TextButton(
                onPressed: pair.busy
                    ? null
                    : () async {
                        if (await confirm(
                          context,
                          '退出一起听？',
                          '结束双人房间并停止同步播放。',
                        )) {
                          await pair.leave();
                          if (mounted) setState(() => copied = false);
                        }
                      },
                child: const Text('退出房间'),
              ),
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('关闭'),
            ),
          ],
        );
      },
    );
  }
}
