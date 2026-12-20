import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/discussion.dart';
import '../../core/inbox.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/action_button.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../library/song_details.dart';
import '../library/track_row.dart';
import '../messages/comments.dart';
import '../messages/inbox.dart';
import '../player/lyrics.dart';
import '../player/queue.dart';
import 'window_header.dart';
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
    final w = Workspace.listening(context);
    final active = w.player.track;
    final settings = Prefs.of(context);
    final tabs = {
      'queue': ('队列', Glyph.queue),
      if (active != null) 'lyrics': ('歌词', Glyph.lyrics),
      if (song?.id != null) 'comments': ('评论', Glyph.commentOutline),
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
    final inbox = selected == 'inbox';
    final toolbar = SizedBox(
      height: WindowHeader.height,
      child: Padding(
        padding: inbox || pinned
            ? const EdgeInsets.symmetric(horizontal: 4)
            : const EdgeInsets.only(left: listeningInset, right: 8),
        child: Row(
          children: [
            Expanded(
              child: inbox
                  ? InboxHeader(mail!)
                  : _ListeningTabs(
                      tabs: tabs,
                      selected: selected,
                      unread: (w.room?.unread ?? 0) > 0,
                      choose: (key) => key == 'room' && selected != key
                          ? w.together()
                          : choose(key),
                    ),
            ),
            if (canPin)
              if (pinned)
                ActionButton(
                  size: inbox ? 48 : 44,
                  tooltip: '取消固定',
                  icon: const Icon(Glyph.unpin),
                  onPressed: () => settings.set('pinPanel', false),
                )
              else
                QuietIconButton(
                  size: inbox ? 48 : 44,
                  tooltip: '固定侧栏',
                  icon: const Icon(Glyph.pinOutline),
                  onPressed: () => settings.set('pinPanel', true),
                ),
            QuietIconButton(
              size: inbox ? 48 : 44,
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

/// Keep the targets centred on a fixed grid while the selected pill expands
/// into the space between icons. Only the pill may move at the outer edges.
class _ListeningTabs extends StatelessWidget {
  const _ListeningTabs({
    required this.tabs,
    required this.selected,
    required this.unread,
    required this.choose,
  });

  final Map<String, (String, IconData)> tabs;
  final String selected;
  final bool unread;
  final ValueChanged<String> choose;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      const target = 40.0;
      final stride = (box.maxWidth / tabs.length).clamp(target, 72.0);
      final width = tabs.length == 1 ? box.maxWidth : stride * tabs.length;
      final theme = Theme.of(context);
      final style = theme.textTheme.labelLarge!;
      final scale = MediaQuery.textScalerOf(context);
      final label = tabs[selected]!.$1;
      final painter = TextPainter(
        text: TextSpan(text: label, style: style),
        textScaler: scale,
        textDirection: Directionality.of(context),
      )..layout();
      final pill = 8 + 20 + 4 + painter.width.ceilToDouble() + 8;
      painter.dispose();
      final edge = selected == tabs.keys.first || selected == tabs.keys.last;
      final showLabel = tabs.length == 1
          ? pill <= width
          : pill <= (edge ? (3 * stride - target) / 2 : 2 * stride - target);
      final colors = theme.colorScheme;
      Widget tab(int index, String key, String title, IconData icon) {
        final active = key == selected;
        final expanded = active && showLabel;
        final size = expanded ? pill : target;
        final left = ((index + .5) * stride - size / 2).clamp(
          0.0,
          width - size,
        );
        return Positioned(
          key: ValueKey(key),
          left: left,
          width: size,
          child: expanded
              ? Semantics(
                  selected: true,
                  child: FilledButton.tonal(
                    style: FilledButton.styleFrom(
                      padding: EdgeInsets.zero,
                      minimumSize: const Size.square(target),
                      textStyle: style,
                    ),
                    onPressed: () => choose(key),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      spacing: 4,
                      children: [
                        Icon(icon, size: 20),
                        Text(title, maxLines: 1),
                      ],
                    ),
                  ),
                )
              : QuietIconButton(
                  size: target,
                  tooltip: title,
                  isSelected: active,
                  selectedColor: active ? colors.secondaryContainer : null,
                  foreground: active
                      ? colors.onSecondaryContainer
                      : colors.onSurfaceVariant,
                  onPressed: () => choose(key),
                  icon: Badge(
                    isLabelVisible: !active && key == 'room' && unread,
                    child: Icon(icon, size: 22),
                  ),
                ),
        );
      }

      return SingleChildScrollView(
        hitTestBehavior: width > box.maxWidth
            ? HitTestBehavior.opaque
            : HitTestBehavior.deferToChild,
        scrollDirection: Axis.horizontal,
        child: SizedBox(
          width: width,
          child: Stack(
            alignment: Alignment.centerLeft,
            children: [
              for (final (index, item) in tabs.entries.indexed)
                tab(index, item.key, item.value.$1, item.value.$2),
            ],
          ),
        ),
      );
    },
  );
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
        padding: const EdgeInsets.symmetric(
          horizontal: listeningInset,
          vertical: 8,
        ),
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
      final songs = Prefs.of(context).plays
          .merge(snap.data ?? const [], Workspace.of(context).local)
          .songs;
      if (songs.isEmpty) {
        return snap.connectionState == ConnectionState.done
            ? const Notice('暂无播放记录')
            : const Busy();
      }
      return ListView.builder(
        itemCount: songs.length,
        key: const PageStorageKey('listening-history'),
        padding: const EdgeInsets.symmetric(horizontal: listeningInset),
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
    required this.forward,
    required this.main,
    required this.pane,
    required this.close,
  });
  final int? owner;
  final bool pinned;
  final VoidCallback forward;
  final Widget main;
  final Widget? pane;
  final VoidCallback close;
  @override
  State<ListeningFrame> createState() => _ListeningFrameState();
}

class _ListeningFrameState extends State<ListeningFrame> {
  Widget? leaving;
  bool wasPinned = false;
  @override
  void didUpdateWidget(ListeningFrame old) {
    super.didUpdateWidget(old);
    if (widget.owner != old.owner || widget.pane != null) {
      leaving = null;
    } else if (old.pane != null) {
      leaving = old.pane;
      wasPinned = old.pinned;
    }
  }

  @override
  Widget build(BuildContext context) {
    final header = WindowHeader(
      platform: Prefs.of(context).platform,
      back: Workspace.of(context).back,
      forward: widget.forward,
    );
    final open = widget.pane != null;
    final pin = open ? widget.pinned : wasPinned;
    final query = MediaQuery.of(context);
    final window = query.size;
    final width = pin ? (window.width * .30).clamp(360.0, 456.0) : 420.0;
    final mainWidth = open && pin ? window.width - width : window.width;
    final shade = Theme.of(context).colorScheme.scrim;
    return SpringProgress(
      active: open,
      child: ExcludeFocus(
        excluding: open && !pin,
        child: MediaQuery(
          data: query.copyWith(size: Size(mainWidth, window.height)),
          child: widget.main,
        ),
      ),
      builder: (context, p, main) {
        if (p == 0 && !open) leaving = null;
        final pane = widget.pane ?? leaving;
        return Stack(
          fit: StackFit.expand,
          children: [
            // Hit-test the toolbar, sidebar and pinned controls before blank space.
            Positioned(
              top: 0,
              left: 0,
              right: 0,
              height: WindowHeader.height,
              child: header,
            ),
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
                        child: RepaintBoundary(
                          child: MediaQuery(
                            data: query.copyWith(
                              size: Size(width, window.height),
                            ),
                            child: pane,
                          ),
                        ),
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
