import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/native.dart';
import 'workspace.dart';

Future<bool> editList(
  BuildContext context,
  Session session, {
  Json? item,
  String? description,
}) async {
  final title = TextEditingController(text: item?['title']);
  final note = TextEditingController(text: description);
  bool hidden = false;
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => StatefulBuilder(
      builder: (context, set) => AlertDialog(
        title: Text(item == null ? '新建歌单' : '编辑歌单'),
        scrollable: true,
        content: SizedBox(
          width: 360,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: title,
                autofocus: true,
                onChanged: (_) => set(() {}),
                decoration: const InputDecoration(labelText: '歌单名称'),
              ),
              if (item == null)
                SwitchListTile(
                  value: hidden,
                  onChanged: (v) => set(() => hidden = v),
                  title: const Text('设为隐私歌单'),
                )
              else
                TextField(
                  controller: note,
                  maxLines: 3,
                  decoration: const InputDecoration(labelText: '简介'),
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
            onPressed: title.text.trim().isEmpty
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
    if (item == null) {
      await session.change('create', {
        'name': title.text.trim(),
        'private': hidden,
        'draft': DateTime.now().microsecondsSinceEpoch.toString(),
      });
    } else {
      await session.change('edit', {
        'id': item['id'],
        'name': title.text.trim(),
        'description': note.text,
      });
    }
    await session.refresh();
  });
}
