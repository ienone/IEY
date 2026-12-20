import 'package:material_ui/material_ui.dart';

import '../../core/inbox.dart';
import '../account/login.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../room/room_panel.dart';
import 'sidebar.dart';
import 'workspace.dart';

class WorkspaceToolbar extends StatelessWidget {
  const WorkspaceToolbar({
    super.key,
    required this.navigation,
    required this.forward,
    required this.closeDock,
    required this.dock,
    required this.mail,
    required this.search,
  });

  final MusicNavigation navigation;
  final VoidCallback forward, closeDock;
  final String? dock;
  final Mailbox? mail;
  final Widget search;

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final session = w.session;
    final logged = session.id != null;
    return Row(
      children: [
        HistoryControls(
          back: navigation.canBack ? w.back : null,
          forward: navigation.canForward ? forward : null,
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Align(
            alignment: Alignment.centerLeft,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 480),
              child: search,
            ),
          ),
        ),
        const SizedBox(width: 6),
        if (!logged)
          QuietIconButton(
            tooltip: '打开本地音乐',
            onPressed: w.files,
            icon: const Icon(Icons.folder_open_outlined),
          ),
        if (logged && w.player.track == null)
          QuietIconButton(
            tooltip: '播放队列',
            onPressed: () => w.go('queue', '播放队列'),
            icon: const Icon(Glyph.queue),
          ),
        if (w.room case final multi? when logged)
          ListenableBuilder(
            listenable: multi,
            builder: (_, child) =>
                multi.live ? child! : const SizedBox.shrink(),
            child: RoomButton(
              multi,
              () => dock == 'room' ? closeDock() : w.together(),
            ),
          ),
        if (mail case final box?)
          ListenableBuilder(
            listenable: box,
            builder: (_, _) => QuietIconButton(
              tooltip: '消息中心',
              isSelected: dock == 'inbox',
              onPressed: () =>
                  dock == 'inbox' ? closeDock() : w.go('inbox', '消息'),
              icon: Badge.count(
                count: box.total,
                isLabelVisible: box.total > 0,
                child: Icon(
                  dock == 'inbox' ? Glyph.comment : Glyph.commentOutline,
                ),
              ),
            ),
          ),
        if (!session.restoring && !logged)
          Padding(
            padding: const EdgeInsets.only(left: 8),
            child: FilledButton(
              onPressed: () => login(context, session),
              child: const Text('登录'),
            ),
          ),
      ],
    );
  }
}
