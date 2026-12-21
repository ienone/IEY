import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/player.dart';
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../design/moving_label.dart';
import '../design/row_swipe.dart';
import '../design/theme.dart';
import '../library/actions.dart';
import '../library/playlist_destination.dart';
import '../library/song_cover.dart';
import '../shell/workspace.dart';
import 'transport.dart';

class QueuePanel extends StatefulWidget {
  const QueuePanel({super.key});
  @override
  State<QueuePanel> createState() => _QueuePanelState();
}

class _QueuePanelState extends State<QueuePanel> {
  bool searching = false, editing = false;
  String query = '';
  final unfiltered = ScrollController();
  final filtered = ScrollController();
  ScrollController get scroll => searching ? filtered : unfiltered;
  final wheelAxis = RowWheelAxis();
  final clicks = MouseClickSequence();
  @override
  void dispose() {
    unfiltered.dispose();
    filtered.dispose();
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
    final w = Workspace.listening(context);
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

      void move(int to) {
        if (!valid()) return;
        p.reorder(at, to);
        if (to == 0) top();
      }

      void drop() {
        if (valid()) remove(p, at);
      }

      final moves = <String, VoidCallback>{
        if (editable) ...{
          if (at > 0) '上移一位': () => move(at - 1),
          if (at < count - 1) '下移一位': () => move(at + 1),
          if (at > 1) '下一首播放': () => move(0),
          if (at < count - 2) '移到队尾': () => move(count - 1),
        },
      };
      final shape = BorderRadius.vertical(
        top: Radius.circular(i == 0 ? 18 : 4),
        bottom: Radius.circular(i == length - 1 ? 18 : 4),
      );
      final tile = _PendingTile(
        song: t,
        index: i,
        shape: shape,
        moves: moves,
        remove: editable ? drop : null,
        sorting: sorting,
        clicks: clicks,
        play: () {
          if (valid()) {
            if (searching) {
              setState(() {
                searching = false;
                query = '';
              });
            }
            p.step(at + 1);
            top();
          }
        },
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
                      prefixIcon: Icon(Glyph.search),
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
                    style: theme.titleSmall?.copyWith(
                      color: colors.onSurfaceVariant,
                    ),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              if (!sorting && (count > 0 || searching))
                QuietIconButton(
                  tooltip: searching ? '结束查找' : '列表内查找',
                  icon: Icon(searching ? Glyph.close : Glyph.search),
                  onPressed: () {
                    setState(() {
                      query = '';
                      searching = !searching;
                    });
                    if (searching) top();
                  },
                ),
              if (!searching) ...[
                if (sorting) ...[
                  if (canSave)
                    QuietIconButton(
                      tooltip: '保存到歌单',
                      onPressed: save,
                      icon: const Icon(Glyph.bookmarkOutline),
                    ),
                  QuietIconButton(
                    tooltip: '清空待播',
                    onPressed: clear,
                    icon: const Icon(Glyph.delete),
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
                      icon: const Icon(Glyph.edit),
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
                  key: ValueKey(searching),
                  controller: scroll,
                  slivers: [
                    if (sorting)
                      SliverReorderableList(
                        proxyDecorator: (child, index, animation) =>
                            _LiftedEntry(child: child),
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
      padding: const EdgeInsets.symmetric(horizontal: listeningInset),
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

class _PendingTile extends StatelessWidget {
  const _PendingTile({
    required this.song,
    required this.index,
    required this.shape,
    required this.moves,
    required this.remove,
    required this.clicks,
    required this.sorting,
    required this.play,
  });

  final Track song;
  final int index;
  final BorderRadius shape;
  final Map<String, VoidCallback> moves;
  final VoidCallback? remove;
  final MouseClickSequence clicks;
  final bool sorting;
  final VoidCallback play;

  Widget buildTile(BuildContext context, [MenuController? sortingMenu]) {
    final t = song;
    final colors = Theme.of(context).colorScheme;
    final theme = Theme.of(context).textTheme;
    void menu([Offset? position]) {
      if (sortingMenu != null) {
        sortingMenu.open();
        return;
      }
      SongActions(
        song: t,
        queueActions: {...moves, '移出队列': ?remove},
      ).show(context, at: position);
    }

    return _QueueTile(
      shape: shape,
      child: IeyInk(
        artwork: true,
        artworkUrl: t.cover,
        mouseClicks: sorting ? null : clicks,
        onSecondaryTapUp: (e) => menu(e.globalPosition),
        onLongPress: () => menu(),
        onTap: () {
          if (sorting) {
            menu();
            return;
          }
          play();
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
                      style: theme.titleSmall,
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
              if (sorting)
                ReorderableDragStartListener(
                  index: index,
                  child: MouseRegion(
                    cursor: SystemMouseCursors.grab,
                    child: QuietIconButton(
                      tooltip: '${t.title}的队列操作',
                      foreground: colors.onSurfaceVariant,
                      onPressed: menu,
                      icon: const Icon(Glyph.dragHandle),
                    ),
                  ),
                )
              else
                Padding(
                  padding: const EdgeInsets.only(right: 10),
                  child: Text(
                    timeLabel(t.duration),
                    style: theme.bodySmall?.copyWith(
                      color: colors.onSurfaceVariant,
                      fontFeatures: const [FontFeature.tabularFigures()],
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (!sorting) return buildTile(context);
    return IeyMenuAnchor(
      style: const MenuStyle(alignment: AlignmentDirectional.bottomEnd),
      menuChildren: [
        for (final action in moves.entries)
          MenuItemButton(onPressed: action.value, child: Text(action.key)),
      ],
      builder: (context, menu, _) => buildTile(context, menu),
    );
  }
}

// ReorderableList moves the row into an overlay. Keep drag styling local
// to the overlay so neighbouring entries retain their group corners.
class _LiftedEntry extends InheritedWidget {
  const _LiftedEntry({required super.child});

  @override
  bool updateShouldNotify(_LiftedEntry oldWidget) => false;
}

class _QueueTile extends StatelessWidget {
  const _QueueTile({required this.shape, required this.child});
  final BorderRadius shape;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final lifted =
        context.dependOnInheritedWidgetOfExactType<_LiftedEntry>() != null;
    final tile = Material(
      animationDuration: Duration.zero,
      elevation: lifted ? 5 : 0,
      color: lifted ? colors.secondaryContainer : colors.surfaceContainer,
      borderRadius: lifted ? BorderRadius.circular(14) : shape,
      clipBehavior: Clip.antiAlias,
      child: child,
    );
    if (!lifted) return tile;
    return DecoratedBox(
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(12),
        color: colors.secondaryContainer.withValues(alpha: .45),
      ),
      child: CustomPaint(
        painter: _DropMarker(colors.secondary),
        child: Transform.scale(scaleX: .97, child: tile),
      ),
    );
  }
}

class _DropMarker extends CustomPainter {
  const _DropMarker(this.color);
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()
      ..color = color
      ..strokeWidth = 3;
    const start = Offset(3, 2);
    canvas.drawLine(start, Offset(size.width - 3, 2), paint);
    canvas.drawCircle(start, 3, paint);
  }

  @override
  bool shouldRepaint(_DropMarker oldDelegate) => color != oldDelegate.color;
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
        color: selectionSurface(
          theme.colorScheme.surfaceContainer,
          theme.colorScheme.primary,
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
    Glyph.repeat,
    Glyph.repeatOne,
    Glyph.shuffle,
    Glyph.inOrder,
  ];
  @override
  Widget build(BuildContext context) {
    final selected = player.mode;
    return IeyMenuAnchor(
      menuChildren: [
        for (final i in [0, 3, 1, 2])
          ChoiceMenuItem(
            selected: selected == i,
            leading: Icon(icons[i]),
            label: labels[i],
            onPressed: () => player.changeMode(i),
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
