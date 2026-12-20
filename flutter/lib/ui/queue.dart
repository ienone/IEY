import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/player.dart';
import 'actions.dart';
import 'art_ink.dart';
import 'design.dart';
import 'moving_label.dart';
import 'playlist_destination.dart';
import 'room_songs.dart';
import 'row_swipe.dart';
import 'song_cover.dart';
import 'transport.dart';
import 'workspace.dart';
import 'iey_ink.dart';

class QueuePanel extends StatefulWidget {
  const QueuePanel({super.key, this.pinned = false});
  final bool pinned;
  @override
  State<QueuePanel> createState() => _QueuePanelState();
}

class _QueuePanelState extends State<QueuePanel> {
  bool searching = false, editing = false;
  String query = '';
  final scroll = ScrollController();
  final wheelAxis = RowWheelAxis();
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  void top() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && scroll.hasClients) scroll.jumpTo(0);
    });
  }

  void remove(Player p, int at) {
    final song = p.queue[p.order.pendingSlot(at)];
    final undo = p.removePending(at);
    if (undo == null) return;
    ScaffoldMessenger.of(context)
      ..removeCurrentSnackBar()
      ..showSnackBar(
        SnackBar(
          content: Text('已从队列移除《${song.title}》'),
          action: SnackBarAction(label: '撤销', onPressed: undo),
        ),
      );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final room = w.room;
    if (room != null && room.active) {
      return RoomSongs(room, standalone: true, key: ValueKey(room.roomId));
    }
    final p = w.player;
    final song = p.track;
    if (song == null) return const Notice('队列还是空的');
    final order = p.order;
    final songs = p.queue;
    final current = p.index;
    final count = order.pendingCount;
    final radio = p.source?.kind == 'fm';
    final editable = count > 0 && !radio && p.roomSelect == null;
    final sorting = editing && editable;
    final colors = Theme.of(context).colorScheme;
    final theme = Theme.of(context).textTheme;
    final matches = searching && query.isNotEmpty
        ? [
            for (int i = 0; i < count; i++)
              if (_matches(songs[order.pendingSlot(i)], query)) i,
          ]
        : null;
    final length = matches?.length ?? count;
    bool valid() => mounted && songs == p.queue && current == p.index;

    Widget row(BuildContext context, int i) {
      final at = matches?[i] ?? i;
      final slot = order.pendingSlot(at);
      final t = songs[slot];
      final key = ValueKey(order.key(slot));
      final menu = GlobalKey<SongActionState>();
      void move(int to) {
        if (!valid()) return;
        p.reorder(at, to);
        if (to == 0) top();
      }

      void drop() {
        if (valid()) remove(p, at);
      }

      final options = <String, VoidCallback>{
        if (editable) ...{
          if (at > 0) '下一首播放': () => move(0),
          if (at > 1) '上移一位': () => move(at - 1),
          if (at < count - 1) '下移一位': () => move(at + 1),
          if (at < count - 2) '移到队尾': () => move(count - 1),
          '移出队列': drop,
        },
      };
      final shape = BorderRadius.vertical(
        top: Radius.circular(i == 0 ? 18 : 4),
        bottom: Radius.circular(i == length - 1 ? 18 : 4),
      );
      final tile = Material(
        color: colors.surfaceContainer,
        borderRadius: shape,
        clipBehavior: Clip.antiAlias,
        child: ArtInk(
          artworkUrl: t.cover,
          onSecondaryTapUp: (e) => menu.currentState?.open(e.globalPosition),
          onLongPress: () => menu.currentState?.open(),
          onTap: () {
            if (sorting) {
              menu.currentState?.open();
              return;
            }
            if (valid()) {
              p.step(at + 1);
              top();
            }
          },
          child: Container(
            constraints: const BoxConstraints(minHeight: 62),
            padding: const EdgeInsets.fromLTRB(10, 2, 4, 2),
            child: Row(
              children: [
                SongCover(t.cover, size: 42, preview: sorting ? false : null),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      MovingLabel(
                        t.title,
                        hoverOnly: true,
                        maxLines: 2,
                        style: theme.titleMedium,
                      ),
                      MovingLabel(
                        t.artist,
                        hoverOnly: true,
                        style: theme.bodySmall?.copyWith(
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 10),
                SongActions(
                  song: t,
                  key: menu,
                  queueActions: options,
                  child: sorting
                      ? ReorderableDragStartListener(
                          index: i,
                          child: const MouseRegion(
                            cursor: SystemMouseCursors.grab,
                            child: SizedBox.square(
                              dimension: 48,
                              child: Icon(Icons.drag_handle_rounded),
                            ),
                          ),
                        )
                      : Container(
                          alignment: Alignment.centerRight,
                          padding: const EdgeInsets.only(right: 10),
                          constraints: const BoxConstraints(minHeight: 48),
                          child: Text(
                            timeLabel(t.duration),
                            style: theme.labelLarge?.copyWith(
                              color: colors.onSurfaceVariant,
                            ),
                          ),
                        ),
                ),
              ],
            ),
          ),
        ),
      );
      return Padding(
        key: key,
        padding: const EdgeInsets.only(bottom: 2),
        child: editable && !sorting
            ? RowSwipe(
                axis: wheelAxis,
                corners: shape,
                onStart: drop,
                onEnd: at > 0 ? () => move(0) : null,
                child: tile,
              )
            : tile,
      );
    }

    final canSave =
        sorting && w.session.id != null && songs.every((t) => t.id != null);
    Future<void> save() => perform(
      context,
      () => saveSongs(context, w.session, [
        for (int at = 0; at < count; at++) songs[order.pendingSlot(at)],
      ]),
    );
    Future<void> clear() async {
      if (await confirm(context, '清空待播歌曲？', '当前歌曲会继续播放。') && valid()) {
        p.clearPending();
        setState(() => editing = false);
      }
    }

    final list = Column(
      children: [
        Padding(
          padding: const EdgeInsets.only(left: 6),
          child: Row(
            children: [
              if (searching)
                Expanded(
                  child: TextField(
                    autofocus: true,
                    decoration: const InputDecoration(
                      hintText: '查找待播歌曲',
                      prefixIcon: Icon(Icons.search),
                    ),
                    onChanged: (v) {
                      setState(() => query = v.toLowerCase().trim());
                      top();
                    },
                  ),
                )
              else
                Expanded(
                  child: Text(
                    count > 0
                        ? '$count 首'
                        : radio
                        ? '下一首由私人 FM 推荐'
                        : '没有待播歌曲',
                    style: theme.titleSmall,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              if (!sorting && (count > 0 || searching))
                QuietIconButton(
                  tooltip: searching ? '结束查找' : '列表内查找',
                  icon: Icon(searching ? Icons.close : Icons.search_rounded),
                  onPressed: () {
                    setState(() {
                      query = '';
                      searching = !searching;
                    });
                    top();
                  },
                ),
              if (!searching) ...[
                if (sorting) ...[
                  if (canSave)
                    QuietIconButton(
                      tooltip: '保存到歌单',
                      onPressed: save,
                      icon: const Icon(Icons.bookmark_border_rounded),
                    ),
                  QuietIconButton(
                    tooltip: '清空待播',
                    onPressed: clear,
                    icon: const Icon(Icons.delete_outline_rounded),
                  ),
                  FilledButton.tonal(
                    onPressed: () => setState(() => editing = false),
                    child: const Text('完成'),
                  ),
                ] else ...[
                  if (!radio && p.roomSelect == null) _QueueMode(p),
                  if (editable)
                    QuietIconButton(
                      tooltip: '编辑待播队列',
                      onPressed: () => setState(() => editing = true),
                      icon: const Icon(Icons.edit_outlined),
                    ),
                ],
              ],
            ],
          ),
        ),
        Expanded(
          child: searching && length == 0
              ? const Notice('没有匹配的曲目')
              : CustomScrollView(
                  controller: scroll,
                  slivers: [
                    if (sorting)
                      SliverReorderableList(
                        itemCount: length,
                        itemBuilder: row,
                        onReorderItem: (from, to) {
                          if (valid()) p.reorder(from, to);
                        },
                      )
                    else
                      SliverList.builder(itemCount: length, itemBuilder: row),
                    const SliverToBoxAdapter(child: SizedBox(height: 16)),
                  ],
                ),
        ),
      ],
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 0),
      child: LayoutBuilder(
        builder: (_, box) {
          if (searching) return list;
          final card = _Current(p, song);
          if (box.maxWidth >= 760) {
            return Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(width: box.maxWidth * .39, child: card),
                const SizedBox(width: 20),
                Expanded(child: list),
              ],
            );
          }
          return Column(
            children: [
              if (box.maxHeight > 210) card,
              Expanded(child: list),
            ],
          );
        },
      ),
    );
  }

  bool _matches(Track t, String q) =>
      '${t.title} ${t.artist} ${t.album}'.toLowerCase().contains(q);
}

class _Current extends StatelessWidget {
  const _Current(this.player, this.song);
  final Player player;
  final Track song;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final status = player.error != null
        ? '播放出错'
        : player.busy
        ? '正在缓冲'
        : player.playing
        ? '正在播放'
        : '已暂停';
    return Container(
      margin: const EdgeInsets.symmetric(vertical: 8),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: Color.lerp(
          theme.colorScheme.surfaceContainer,
          theme.colorScheme.primary,
          theme.brightness == Brightness.dark ? .15 : .10,
        ),
        borderRadius: const BorderRadius.horizontal(
          left: Radius.circular(18),
          right: Radius.circular(32),
        ),
      ),
      child: Row(
        children: [
          SongCover(
            song.cover,
            size: 60,
            current: true,
            playing: player.playing,
            onTap: player.toggle,
            label: player.playing ? "暂停" : "播放",
          ),
          const SizedBox(width: 12),
          Expanded(
            child: IeyInk(
              borderRadius: BorderRadius.circular(12),
              onTap: player.source == null
                  ? null
                  : () => Workspace.of(context).visit(
                      Destination.source(
                        player.source!,
                        song,
                        player.order.position(player.index),
                      ),
                    ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    status,
                    style: theme.textTheme.labelMedium?.copyWith(
                      color: theme.colorScheme.primary,
                    ),
                  ),
                  MovingLabel(
                    song.title,
                    maxLines: 2,
                    style: theme.textTheme.titleMedium,
                  ),
                  MovingLabel(
                    song.artist,
                    style: theme.textTheme.bodySmall?.copyWith(
                      color: theme.colorScheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(width: 12),
          PlaybackToggle(
            clock: player.clock,
            playing: player.playing,
            busy: player.busy,
            toggle: player.toggle,
            label: player.playing ? '暂停当前歌曲' : '继续播放当前歌曲',
          ),
        ],
      ),
    );
  }
}

class _QueueMode extends StatelessWidget {
  const _QueueMode(this.player);
  final Player player;
  static const labels = ['列表循环', '单曲循环', '随机播放', '顺序播放'];
  static const icons = [
    Icons.repeat_rounded,
    Icons.repeat_one_rounded,
    Icons.shuffle_rounded,
    Icons.arrow_forward_rounded,
  ];
  @override
  Widget build(BuildContext context) {
    final selected = player.mode;
    return MenuAnchor(
      menuChildren: [
        for (final i in [0, 3, 1, 2])
          MenuItemButton(
            leadingIcon: Icon(icons[i]),
            trailingIcon: selected == i ? const Icon(Icons.check) : null,
            onPressed: () => player.changeMode(i),
            child: Text(labels[i]),
          ),
      ],
      builder: (_, controller, _) => TextButton.icon(
        style: TextButton.styleFrom(
          padding: const EdgeInsets.symmetric(horizontal: 8),
        ),
        onPressed: () =>
            controller.isOpen ? controller.close() : controller.open(),
        icon: Icon(icons[selected], size: 20),
        label: Text(
          labels[selected],
          semanticsLabel: '播放模式，${labels[selected]}',
        ),
      ),
    );
  }
}
