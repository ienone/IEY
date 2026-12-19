import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import 'workspace.dart';

Future<bool> editList(BuildContext context, Session session) async {
  var title = '';
  bool hidden = false;
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => StatefulBuilder(
      builder: (context, set) => AlertDialog(
        title: const Text('新建歌单'),
        scrollable: true,
        content: SizedBox(
          width: 360,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                autofocus: true,
                onChanged: (v) => set(() => title = v.trim()),
                decoration: const InputDecoration(
                  labelText: '歌单名称',
                  border: OutlineInputBorder(),
                ),
              ),
              SwitchListTile(
                value: hidden,
                onChanged: (v) => set(() => hidden = v),
                title: const Text('设为隐私歌单'),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: title.isEmpty
                ? null
                : () => Navigator.pop(context, true),
            child: const Text('保存'),
          ),
        ],
      ),
    ),
  );
  if (ok != true || !context.mounted) return false;
  return perform(context, () async {
    await session.change('create', {
      'name': title,
      'private': hidden,
      'draft': DateTime.now().microsecondsSinceEpoch.toString(),
    });
    await session.refresh();
  });
}
