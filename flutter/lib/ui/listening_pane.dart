import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/player.dart';
import 'glyph.dart';
import 'track_row.dart';
import '../core/preferences.dart';
import 'design.dart';
import 'comments.dart';
import '../core/discussion.dart';
import '../core/inbox.dart';
import 'inbox.dart';
import 'lyrics.dart';
import 'queue.dart';
import 'shelf.dart';
import 'motion.dart';
import 'action_button.dart';
import 'song_details.dart';
import 'workspace.dart';
import 'iey_ink.dart';

class ListeningPane extends StatelessWidget {
  const ListeningPane({
    super.key,
    required this.selected,
    required this.song,
    this.discussion,
    this.mail,
    this.roomPanel,
    required this.pinned,
    required this.canPin,
    required this.close,
    required this.choose,
  });
  final String selected;
  final Track? song;
  final Discussion? discussion;
  final Mailbox? mail;
  final Widget? roomPanel;
  final bool pinned, canPin;
  final VoidCallback close;
  final ValueChanged<String> choose;

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final c = Theme.of(context).colorScheme;
    final active = w.player.track;
    final settings = Prefs.of(context);
    final tabs = {
      'queue': ('队列', Glyph.queue),
      if (active != null) 'lyrics': ('歌词', Glyph.lyrics),
      if (song?.id != null) 'comments': ('评论', Glyph.comment),
      if (w.session.id != null) 'room': ('一起听', Glyph.together),
      if (song != null) 'details': ('详情', Glyph.info),
    };
    final page = Destination(selected, song?.title ?? '', {'id': song?.id});
    final content = switch (selected) {
      'room' => roomPanel!,
      'lyrics' => Lyrics(
        key: ObjectKey(active),
        pinned: true,
        track: active!,
        player: w.player,
      ),
      'inbox' => InboxPanel(mail!),
      'comments' => CommentsPanel(song!, discussion!, key: ValueKey(song!.id)),
      'details' => SongDetails(key: ObjectKey(song), song: song!),
      _ =>
        w.room?.active == true
            ? const QueuePanel(pinned: true)
            : const _Queue(),
    };
    final toolbar = SizedBox(
      height: 62,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4),
        child: Row(
          children: [
            Expanded(
              child: selected == 'inbox'
                  ? InboxHeader(mail!)
                  : LayoutBuilder(
                      builder: (context, box) {
                        final target = canPin ? 44.0 : 48.0;
                        final labels =
                            box.maxWidth >=
                            tabs.length * target +
                                MediaQuery.textScalerOf(context).scale(64);
                        return SingleChildScrollView(
                          scrollDirection: Axis.horizontal,
                          child: Row(
                            children: [
                              for (final tab in tabs.entries)
                                if (tab.key == selected && labels)
                                  FilledButton.tonalIcon(
                                    style: FilledButton.styleFrom(
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 12,
                                      ),
                                    ),
                                    onPressed: () => choose(tab.key),
                                    label: Text(tab.value.$1),
                                    icon: Icon(tab.value.$2, size: 20),
                                  )
                                else if (tab.key == selected)
                                  Semantics(
                                    selected: true,
                                    child: ActionButton(
                                      size: target,
                                      tooltip: tab.value.$1,
                                      fill: c.primaryContainer,
                                      ink: c.onPrimaryContainer,
                                      onPressed: () => choose(tab.key),
                                      icon: Icon(tab.value.$2, size: 22),
                                    ),
                                  )
                                else
                                  QuietIconButton(
                                    size: target,
                                    tooltip: tab.value.$1,
                                    onPressed: () => tab.key == 'room'
                                        ? w.together()
                                        : choose(tab.key),
                                    icon: Badge(
                                      isLabelVisible:
                                          tab.key == 'room' &&
                                          (w.room?.unread ?? 0) > 0,
                                      child: Icon(tab.value.$2, size: 22),
                                    ),
                                  ),
                            ],
                          ),
                        );
                      },
                    ),
            ),
            if (canPin)
              if (pinned)
                ActionButton(
                  tooltip: '取消固定',
                  icon: const Icon(Glyph.unpin),
                  onPressed: () => settings.set('pinPanel', false),
                )
              else
                QuietIconButton(
                  tooltip: '固定侧栏',
                  icon: const Icon(Glyph.pin),
                  onPressed: () => settings.set('pinPanel', true),
                ),
            QuietIconButton(
              tooltip: selected == 'queue' && !pinned ? '关闭队列' : '关闭侧栏',
              onPressed: close,
              icon: const Icon(Glyph.close),
            ),
          ],
        ),
      ),
    );
    final panel = CoverTheme(
      url: selected == 'inbox' || settings.get('ambient') == 0
          ? null
          : song?.cover,
      child: Builder(
        builder: (context) {
          final colors = Theme.of(context).colorScheme;
          return Material(
            color: colors.surfaceContainerLow,
            borderRadius: pinned
                ? BorderRadius.circular(36)
                : const BorderRadius.horizontal(left: Radius.circular(28)),
            clipBehavior: Clip.antiAlias,
            child: Column(
              children: [
                if (!pinned) toolbar,
                Expanded(child: content),
              ],
            ),
          );
        },
      ),
    );
    return Workspace(
      session: w.session,
      daily: w.daily,
      room: w.room,
      player: w.player,
      visit: w.visit,
      page: page,
      back: close,
      files: w.files,
      queue: w.queue,
      together: w.together,
      forget: w.forget,
      dismissSong: w.dismissSong,
      local: w.local,
      child: Padding(
        padding: EdgeInsets.only(
          right: pinned ? 14 : 0,
          bottom: pinned ? 14 : 0,
        ),
        child: Column(
          children: [
            if (pinned) toolbar,
            Expanded(child: panel),
          ],
        ),
      ),
    );
  }
}

class _Queue extends StatefulWidget {
  const _Queue();
  @override
  State<_Queue> createState() => _QueueState();
}

class _QueueState extends State<_Queue> {
  static const _tab = 'listening-queue-history';
  late bool history;
  @override
  void initState() {
    super.initState();
    history =
        PageStorage.of(context).readState(context, identifier: _tab) == true;
  }

  void select(bool next) {
    PageStorage.of(context).writeState(context, next, identifier: _tab);
    setState(() => history = next);
  }

  @override
  Widget build(BuildContext context) => Column(
    children: [
      Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
        child: ConnectedChoices<bool>(
          choices: const {false: '待播', true: '历史'},
          selected: history,
          onSelect: select,
        ),
      ),
      Expanded(
        child: history ? const _History() : const QueuePanel(pinned: true),
      ),
    ],
  );
}

class _History extends StatelessWidget {
  const _History();
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: Workspace.of(context).session.recent(),
    builder: (context, snap) {
      final songs = Prefs.of(context).mergedRecent(snap.data ?? const []);
      if (songs.isEmpty) {
        return snap.connectionState == ConnectionState.done
            ? const Notice('暂无播放记录')
            : const Busy();
      }
      return ListView.builder(
        itemCount: songs.length,
        key: const PageStorageKey('listening-history'),
        padding: const EdgeInsets.symmetric(horizontal: 16),
        itemBuilder: (_, i) =>
            TrackRow(songs, i, const PlaySource('recent', '最近播放')),
      );
    },
  );
}

/// ListeningWorkspace keeps the outgoing pane alive while it slides offscreen.
/// One continuous spring also handles a click that reverses an unfinished exit.
class ListeningFrame extends StatefulWidget {
  const ListeningFrame({
    super.key,
    required this.owner,
    required this.pinned,
    required this.paneWidth,
    required this.main,
    required this.pane,
    required this.close,
  });
  final int? owner;
  final bool pinned;
  final double paneWidth;
  final Widget main;
  final Widget? pane;
  final VoidCallback close;
  @override
  State<ListeningFrame> createState() => _ListeningFrameState();
}

class _ListeningFrameState extends State<ListeningFrame> {
  Widget? leaving;
  bool wasPinned = false;
  double lastWidth = 420;
  @override
  void didUpdateWidget(ListeningFrame old) {
    super.didUpdateWidget(old);
    if (widget.owner != old.owner || widget.pane != null) {
      leaving = null;
    } else if (old.pane != null) {
      leaving = old.pane;
      lastWidth = old.paneWidth;
      wasPinned = old.pinned;
    }
  }

  @override
  Widget build(BuildContext context) {
    final open = widget.pane != null;
    final pin = open ? widget.pinned : wasPinned;
    final width = open ? widget.paneWidth : lastWidth;
    final shade = Theme.of(context).colorScheme.scrim;
    return SpringProgress(
      active: open,
      child: ExcludeFocus(excluding: open && !pin, child: widget.main),
      builder: (context, p, main) {
        if (p == 0 && !open) leaving = null;
        final pane = widget.pane ?? leaving;
        return Stack(
          fit: StackFit.expand,
          children: [
            Padding(
              padding: EdgeInsets.only(
                right: pin && pane != null ? width * p : 0,
              ),
              child: main,
            ),
            if (pane != null && !pin)
              IgnorePointer(
                ignoring: !open,
                child: ModalBarrier(
                  color: shade.withValues(alpha: .42 * p),
                  onDismiss: widget.close,
                  semanticsLabel: '关闭侧栏',
                ),
              ),
            if (pane != null)
              Positioned(
                top: 0,
                bottom: 0,
                right: 0,
                width: width,
                child: FractionalTranslation(
                  translation: Offset(1 - p, 0),
                  child: IgnorePointer(
                    ignoring: !open,
                    child: ExcludeFocus(
                      excluding: !open,
                      child: ExcludeSemantics(
                        excluding: !open,
                        child: RepaintBoundary(child: pane),
                      ),
                    ),
                  ),
                ),
              ),
          ],
        );
      },
    );
  }
}
