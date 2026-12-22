import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/native.dart';
import '../design/iey_ink.dart';
import '../shell/workspace.dart';

Future<void> editList(BuildContext context, Session session) async {
  final created = await createPlaylist(context, session);
  if (!context.mounted || created == null) return;
  Workspace.of(context)
      .go('playlist', created['title'], MediaRef(created['id'], item: created));
  message(context, '已创建《${created['title']}》');
}

Future<Json?> createPlaylist(
  BuildContext context,
  Session session, {
  String? destination,
}) => showDialog<Json>(
  context: context,
  builder: (_) => _CreatePlaylist(session, destination),
);

class _CreatePlaylist extends StatefulWidget {
  const _CreatePlaylist(this.session, this.destination);
  final Session session;
  final String? destination;
  @override
  State<_CreatePlaylist> createState() => _CreatePlaylistState();
}

class _CreatePlaylistState extends State<_CreatePlaylist> {
  // The core uses the same token to recover a creation on a retry of this draft.
  final draft = DateTime.now().microsecondsSinceEpoch.toString();
  String name = '';
  bool hidden = true, saving = false;
  String? error;
  bool get enabled => !saving && name.isNotEmpty && widget.session.id != null;

  Future<void> submit() async {
    if (!enabled) return;
    setState(() {
      saving = true;
      error = null;
    });
    try {
      final list = await widget.session.change('create', {
        'name': name,
        'private': hidden,
        'draft': draft,
      }) as Json;
      if (mounted) Navigator.pop(context, list);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        saving = false;
        error = e is MusicError ? e.message : '未能确认歌单已创建，请重试';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final destination = widget.destination;
    return PopScope(
      canPop: !saving,
      child: AlertDialog(
        scrollable: true,
        title: Column(
          spacing: 5,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('新建歌单'),
            if (destination != null)
              Text(
                '$destination将加入新歌单',
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: t.textTheme.bodyMedium?.copyWith(
                  color: c.onSurfaceVariant,
                ),
              ),
          ],
        ),
        content: SizedBox(
          width: 360,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            spacing: 8,
            children: [
              TextField(
                autofocus: true,
                enabled: !saving,
                textInputAction: TextInputAction.done,
                onChanged: (value) => setState(() {
                  name = value.trim();
                  error = null;
                }),
                onSubmitted: (_) => submit(),
                decoration: InputDecoration(
                  labelText: '歌单名称',
                  border: const OutlineInputBorder(),
                  errorText: error,
                  errorMaxLines: 3,
                ),
              ),
              MergeSemantics(
                child: IeyInk(
                  borderRadius: BorderRadius.circular(12),
                  onTap: saving ? null : () => setState(() => hidden = !hidden),
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 56),
                    padding: const EdgeInsets.symmetric(horizontal: 6),
                    child: Row(
                      spacing: 12,
                      children: [
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text('仅自己可见', style: t.textTheme.bodyLarge),
                              Text(
                                hidden ? '私密歌单' : '公开歌单',
                                style: t.textTheme.bodySmall?.copyWith(
                                  color: c.onSurfaceVariant,
                                ),
                              ),
                            ],
                          ),
                        ),
                        ExcludeFocus(
                          child: IgnorePointer(
                            child: Switch(
                              value: hidden,
                              onChanged: saving
                                  ? null
                                  : (v) => setState(() => hidden = v),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: saving ? null : () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: enabled ? submit : null,
            child: Row(
              mainAxisSize: MainAxisSize.min,
              spacing: 8,
              children: [
                if (saving)
                  const SizedBox.square(
                    dimension: 18,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  ),
                Text(destination == null ? '创建' : '创建并收藏'),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
