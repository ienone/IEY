import 'dart:async';

import 'package:flutter/gestures.dart';
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/player.dart';
import 'actions.dart';
import 'design.dart';
import 'manager.dart';
import 'workspace.dart';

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
      final menu = GlobalKey<PopupMenuButtonState<String>>();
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
      final tile = Material(
        color: colors.surfaceContainer,
        borderRadius: BorderRadius.vertical(
          top: Radius.circular(i == 0 ? 20 : 6),
          bottom: Radius.circular(i == length - 1 ? 20 : 6),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onSecondaryTap: () => menu.currentState?.showButtonMenu(),
          onLongPress: () => menu.currentState?.showButtonMenu(),
          onTap: () {
            if (sorting) {
              menu.currentState?.showButtonMenu();
              return;
            }
            if (valid()) {
              p.step(at + 1);
              top();
            }
          },
          child: Padding(
            padding: const EdgeInsets.fromLTRB(10, 8, 4, 8),
            child: Row(
              children: [
                Artwork(t.cover, size: 46),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        t.title,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: theme.titleSmall,
                      ),
                      Text(
                        t.artist,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: theme.bodySmall?.copyWith(
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                if (!widget.pinned && !sorting)
                  Text(timeLabel(t.duration), style: theme.labelMedium),
                if (sorting)
                  ReorderableDragStartListener(
                    index: i,
                    child: const MouseRegion(
                      cursor: SystemMouseCursors.grab,
                      child: SizedBox.square(
                        dimension: 42,
                        child: Icon(Icons.drag_handle_rounded),
                      ),
                    ),
                  ),
                SongActions(
                  song: t,
                  index: slot,
                  menuKey: menu,
                  queueActions: options,
                ),
              ],
            ),
          ),
        ),
      );
      return Padding(
        key: key,
        padding: const EdgeInsets.only(bottom: 3),
        child: editable && !sorting
            ? _SwipeRow(
                onRemove: drop,
                onNext: at > 0 ? () => move(0) : null,
                child: tile,
              )
            : tile,
      );
    }

    final list = Column(
      children: [
        Row(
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
              IconButton(
                tooltip: searching ? '结束查找' : '列表内查找',
                icon: Icon(
                  searching ? Icons.close : Icons.manage_search_rounded,
                ),
                onPressed: () {
                  setState(() {
                    query = '';
                    searching = !searching;
                  });
                  top();
                },
              ),
            if (!searching) ...[
              if (!sorting && !radio && p.roomSelect == null)
                IconButton(
                  tooltip: const ['列表循环', '单曲循环', '随机播放', '顺序播放'][p.mode],
                  onPressed: p.cycle,
                  icon: Icon(
                    const [
                      Icons.repeat_rounded,
                      Icons.repeat_one_rounded,
                      Icons.shuffle_rounded,
                      Icons.arrow_forward_rounded,
                    ][p.mode],
                  ),
                ),
              if (editable)
                IconButton(
                  tooltip: sorting ? '完成' : '编辑待播队列',
                  onPressed: () => setState(() => editing = !sorting),
                  icon: Icon(
                    sorting ? Icons.check_rounded : Icons.edit_outlined,
                  ),
                ),
              if (editable || p.source != null || w.session.id != null)
                PopupMenuButton<String>(
                  tooltip: '队列操作',
                  itemBuilder: (_) => [
                    if (p.source != null)
                      const PopupMenuItem(value: 'source', child: Text('回到来源')),
                    if (w.session.id != null &&
                        songs.every((t) => t.id != null))
                      const PopupMenuItem(value: 'save', child: Text('保存到歌单')),
                    if (editable)
                      const PopupMenuItem(value: 'clear', child: Text('清空待播')),
                  ],
                  onSelected: (key) async {
                    if (!valid()) return;
                    if (key == 'source' && p.source != null) {
                      final source = p.source!;
                      w.visit(
                        Destination.source(
                          source,
                          p.track!,
                          p.order.position(p.index),
                        ),
                      );
                    } else if (key == 'save') {
                      await perform(
                        context,
                        () => saveSongs(context, w.session, songs),
                      );
                    } else if (key == 'clear' &&
                        await confirm(context, '清空待播歌曲？', '当前歌曲会继续播放。') &&
                        valid()) {
                      p.clearPending();
                      setState(() => editing = false);
                    }
                  },
                ),
            ],
          ],
        ),
        const SizedBox(height: 6),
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
                  ],
                ),
        ),
      ],
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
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
        color: theme.colorScheme.secondaryContainer,
        borderRadius: const BorderRadius.horizontal(
          left: Radius.circular(18),
          right: Radius.circular(32),
        ),
      ),
      child: Row(
        children: [
          InkWell(onTap: player.toggle, child: Artwork(song.cover, size: 60)),
          const SizedBox(width: 12),
          Expanded(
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
                Text(
                  song.title,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.titleMedium,
                ),
                Text(
                  song.artist,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.bodySmall,
                ),
              ],
            ),
          ),
          IconButton.filled(
            tooltip: player.playing ? '暂停当前歌曲' : '继续播放当前歌曲',
            onPressed: player.busy ? null : player.toggle,
            icon: Icon(
              player.playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
            ),
          ),
        ],
      ),
    );
  }
}

class _SwipeRow extends StatefulWidget {
  const _SwipeRow({
    required this.onRemove,
    required this.onNext,
    required this.child,
  });
  final VoidCallback onRemove;
  final VoidCallback? onNext;
  final Widget child;
  @override
  State<_SwipeRow> createState() => _SwipeRowState();
}

class _SwipeRowState extends State<_SwipeRow>
    with SingleTickerProviderStateMixin {
  late final motion = AnimationController.unbounded(vsync: this);
  Timer? wheel;
  bool? horizontal;
  void drag(double dx) {
    motion.value = (motion.value + dx / context.size!.width).clamp(
      -1.0,
      widget.onNext == null ? 0.0 : 1.0,
    );
  }

  Future<void> finish({bool cancel = false}) async {
    if (motion.value == 0) return;
    final commit = !cancel && motion.value.abs() >= .4;
    // Keep a sliver inside the clip until the list commits the move. macOS
    // accessibility otherwise drops the focused row mid-animation.
    final end = commit ? motion.value.sign * .99 : 0.0;
    final action = end < 0 ? widget.onRemove : widget.onNext;
    if (!MediaQuery.disableAnimationsOf(context)) {
      try {
        await motion
            .animateTo(
              end,
              duration: const Duration(milliseconds: 155),
              curve: Curves.easeOutCubic,
            )
            .orCancel;
      } on TickerCanceled {
        return;
      }
    }
    if (!mounted) return;
    motion.value = 0;
    if (commit) action?.call();
  }

  @override
  void dispose() {
    wheel?.cancel();
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    return Listener(
      onPointerDown: (_) {
        wheel?.cancel();
        horizontal = null;
        motion.stop();
      },
      onPointerSignal: (event) {
        if (event is! PointerScrollEvent) return;
        final delta = event.scrollDelta;
        horizontal ??= delta.dx.abs() > delta.dy.abs() * 1.35;
        if (horizontal!) {
          GestureBinding.instance.pointerSignalResolver.register(
            event,
            (_) => drag(-delta.dx),
          );
        }
        wheel?.cancel();
        wheel = Timer(const Duration(milliseconds: 170), () {
          if (horizontal == true) finish();
          horizontal = null;
        });
      },
      child: GestureDetector(
        dragStartBehavior: DragStartBehavior.down,
        onHorizontalDragStart: (_) {
          wheel?.cancel();
          horizontal = null;
          motion.stop();
        },
        onHorizontalDragUpdate: (event) => drag(event.delta.dx),
        onHorizontalDragCancel: () => finish(cancel: true),
        onHorizontalDragEnd: (_) => finish(),
        child: Semantics(
          container: true,
          explicitChildNodes: true,
          child: AnimatedBuilder(
            animation: motion,
            child: widget.child,
            builder: (_, child) {
              final remove = motion.value < 0;
              final armed = motion.value.abs() >= .4;
              return ClipRect(
                child: Stack(
                  children: [
                    Positioned.fill(
                      child: motion.value == 0
                          ? const SizedBox.shrink()
                          : ExcludeSemantics(
                              child: Container(
                                alignment: remove
                                    ? Alignment.centerRight
                                    : Alignment.centerLeft,
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 20,
                                ),
                                decoration: BoxDecoration(
                                  color: remove
                                      ? colors.errorContainer
                                      : colors.primaryContainer,
                                  borderRadius: BorderRadius.circular(40),
                                ),
                                child: AnimatedScale(
                                  duration: reduced
                                      ? Duration.zero
                                      : const Duration(milliseconds: 160),
                                  curve: Curves.easeOutBack,
                                  scale: armed ? 1.22 : .9,
                                  child: Icon(
                                    remove
                                        ? Icons.delete_outline_rounded
                                        : Icons.queue_play_next_rounded,
                                    color: remove
                                        ? colors.onErrorContainer
                                        : colors.onPrimaryContainer,
                                  ),
                                ),
                              ),
                            ),
                    ),
                    FractionalTranslation(
                      translation: Offset(motion.value, 0),
                      child: child,
                    ),
                  ],
                ),
              );
            },
          ),
        ),
      ),
    );
  }
}
