import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/preferences.dart';
import 'design.dart';
import 'comments.dart';
import '../core/discussion.dart';
import '../core/inbox.dart';
import 'inbox.dart';
import 'lyrics.dart';
import 'queue.dart';
import 'song_details.dart';
import 'workspace.dart';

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
    final active = w.player.track;
    final settings = Prefs.of(context);
    final tabs = {
      'queue': ('队列', Icons.queue_music_rounded),
      if (active != null) 'lyrics': ('歌词', Icons.lyrics_outlined),
      if (song?.id != null)
        'comments': ('评论', Icons.chat_bubble_outline_rounded),
      if (w.session.id != null) 'room': ('一起听', Icons.headphones_rounded),
      if (song != null) 'details': ('详情', Icons.info_outline_rounded),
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
      child: Material(
        color: Theme.of(context).colorScheme.surfaceContainerLow,
        elevation: pinned ? 0 : 5,
        borderRadius: pinned
            ? null
            : const BorderRadius.horizontal(left: Radius.circular(28)),
        clipBehavior: Clip.antiAlias,
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(4, 8, 4, 4),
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
                                      MediaQuery.textScalerOf(context)
                                          .scale(64);
                              return SingleChildScrollView(
                                scrollDirection: Axis.horizontal,
                                child: Row(
                                  children: [
                                    for (final tab in tabs.entries)
                                      if (tab.key == selected && labels)
                                        FilledButton.tonalIcon(
                                          onPressed: () {},
                                          label: Text(tab.value.$1),
                                          icon: Icon(tab.value.$2, size: 20),
                                        )
                                      else
                                        SizedBox.square(
                                          dimension: target,
                                          child: IconButton(
                                            tooltip: tab.value.$1,
                                            isSelected: tab.key == selected,
                                            selectedIcon: Icon(
                                              tab.value.$2,
                                              color: Theme.of(context)
                                                  .colorScheme
                                                  .primary,
                                            ),
                                            onPressed: () => tab.key == 'room'
                                                ? w.together()
                                                : choose(tab.key),
                                            icon: Icon(tab.value.$2, size: 22),
                                          ),
                                        ),
                                  ],
                                ),
                              );
                            },
                          ),
                  ),
                  if (canPin)
                    IconButton(
                      tooltip: pinned ? '取消固定' : '固定侧栏',
                      icon: Icon(
                        pinned
                            ? Icons.push_pin_rounded
                            : Icons.push_pin_outlined,
                      ),
                      onPressed: () => settings.set('pinPanel', !pinned),
                    ),
                  IconButton(
                    tooltip: selected == 'queue' && !pinned ? '关闭队列' : '关闭侧栏',
                    onPressed: close,
                    icon: const Icon(Icons.close_rounded),
                  ),
                ],
              ),
            ),
            Expanded(child: content),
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
  bool history = false;
  @override
  Widget build(BuildContext context) => Column(
    children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(16, 6, 16, 8),
        child: SegmentedButton<bool>(
          expandedInsets: EdgeInsets.zero,
          showSelectedIcon: false,
          segments: const [
            ButtonSegment(value: false, label: Text('待播')),
            ButtonSegment(value: true, label: Text('历史')),
          ],
          selected: {history},
          onSelectionChanged: (v) => setState(() => history = v.single),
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
        itemBuilder: (_, i) => PanelSong(songs, 'recent', i),
      );
    },
  );
}
