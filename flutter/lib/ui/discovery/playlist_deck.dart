import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/gestures.dart';
import 'package:flutter/semantics.dart' show CustomSemanticsAction;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../shell/page_deck.dart';
import '../shell/workspace.dart';

class PlaylistDeck extends StatefulWidget {
  const PlaylistDeck({super.key, required this.items});
  final List<Json> items;
  @override
  State<PlaylistDeck> createState() => _DeckState();
}

class _DeckState extends State<PlaylistDeck> {
  int index = 0, direction = 1;
  bool restored = false;
  Timer? preload;
  Future<PlaylistSample>? preview;
  Json get current => relative(0);
  Json relative(int delta) =>
      widget.items[(index + delta) % widget.items.length];

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (!restored) {
      final saved = PageStorage.maybeOf(context)?.readState(context) as int?;
      index = (saved ?? 0).clamp(0, widget.items.length - 1);
      restored = true;
    }
  }

  void select(int delta) {
    preload?.cancel();
    setState(() {
      if (delta != 0) direction = delta.sign;
      index = (index + delta) % widget.items.length;
      PageStorage.maybeOf(context)?.writeState(context, index);
      preview = null;
    });
  }

  Future<PlaylistSample> load(Session session) async {
    final id = current['id'];
    final page = await session.playlistPreview(id);
    if (mounted && current['id'] == id && widget.items.length > 1) {
      preload?.cancel();
      preload = Timer(const Duration(milliseconds: 500), () async {
        for (final delta in [1, if (widget.items.length > 2) -1]) {
          if (!mounted ||
              current['id'] != id ||
              !TickerMode.valuesOf(context).enabled) {
            return;
          }
          try {
            await session.playlistPreview(relative(delta)['id']);
          } on MusicError {
            // Retry in the foreground if the user actually picks this card.
          }
        }
      });
    }
    return sample(page);
  }

  @override
  void dispose() {
    preload?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final item = current;
    final args = MediaRef(item['id'], item: item);
    final origin = PlaySource('playlist', item['title'], args);
    void open() => w.go('playlist', item['title'], args);
    return FutureBuilder(
      future: preview ??= load(w.session),
      builder: (context, snap) {
        final ready = snap.connectionState == ConnectionState.done;
        final page = ready ? snap.data : null;
        final rows = page?.rows ?? const <Track>[];
        final rest = page?.remaining ?? const <int>[];
        Widget list(bool wide) => ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 290),
          child: Center(
            child: !ready
                ? const Busy()
                : snap.hasError
                ? Notice('歌单加载失败', action: '重试', onTap: () => select(0))
                : rows.isEmpty
                ? const Notice('暂无曲目')
                : SongPreview(
                    rows,
                    'playlist',
                    item['title'],
                    args: args,
                    limit: 5,
                    wide: wide,
                    remaining: rest,
                  ),
          ),
        );
        return Column(
          spacing: 16,
          children: [
            ShelfTitle(
              '推荐歌单',
              () => w.go('recommended', '推荐歌单'),
              play: rows.isEmpty
                  ? null
                  : () => w.player.fromSource(origin, rows, remaining: rest),
              playing: w.player.playing && w.player.owns(origin),
            ),
            LayoutBuilder(
              builder: (context, box) {
                final deck = _StackedDeck(
                  width: math.min(248, box.maxWidth),
                  item: item,
                  rear: [
                    for (var i = 1; i < math.min(widget.items.length, 3); i++)
                      relative(i),
                  ],
                  index: index,
                  count: widget.items.length,
                  total: page?.total ?? item['size'],
                  direction: direction,
                  select: select,
                  open: open,
                );
                return box.maxWidth >= 570
                    ? Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        spacing: 24,
                        children: [
                          deck,
                          Expanded(child: list(true)),
                        ],
                      )
                    : Column(spacing: 16, children: [deck, list(false)]);
              },
            ),
          ],
        );
      },
    );
  }
}

class _StackedDeck extends StatefulWidget {
  const _StackedDeck({
    required this.item,
    required this.rear,
    required this.width,
    required this.index,
    required this.count,
    required this.total,
    required this.direction,
    required this.select,
    required this.open,
  });
  final Json item;
  final List<Json> rear;
  final double width;
  final int index, count, direction;
  final int? total;
  final ValueChanged<int> select;
  final VoidCallback open;
  @override
  State<_StackedDeck> createState() => _StackState();
}

class _StackState extends State<_StackedDeck> {
  final coverFocus = FocusNode();

  @override
  void dispose() {
    coverFocus.dispose();
    super.dispose();
  }

  void move(int delta) {
    coverFocus.requestFocus();
    widget.select(delta);
  }

  Duration? lastWheel;
  bool stepped = false, dragged = false;
  double wheel = 0, drag = 0;
  bool get single => widget.count <= 1;

  void scroll(PointerSignalEvent event) {
    if (event is! PointerScrollEvent || single) return;
    final d = event.scrollDelta;
    final amount = d.dx.abs() > d.dy.abs() ? d.dx : d.dy;
    if (amount == 0) return;
    GestureBinding.instance.pointerSignalResolver.register(event, (_) {
      if (lastWheel == null ||
          event.timeStamp - lastWheel! > const Duration(milliseconds: 220)) {
        stepped = false;
        wheel = 0;
      }
      lastWheel = event.timeStamp;
      wheel += amount;
      if (!stepped && wheel.abs() >= 3) {
        move(wheel.sign.toInt());
        stepped = true;
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final c = theme.colorScheme;
    final item = widget.item;
    final size = widget.width;
    Widget cover(Json p, double side, int layer) => ClipRRect(
      borderRadius: BorderRadius.circular(14),
      child: _DeckCover(p, side, layer == 0 ? widget.direction : 0),
    );
    final label = [
      if ((widget.total ?? -1) >= 0) '${widget.total} 首',
      if ((item['by'] as String?)?.isNotEmpty == true) item['by'],
    ].join('　');
    return CallbackShortcuts(
      bindings: {
        if (!single) ...{
          const SingleActivator(LogicalKeyboardKey.arrowLeft): () => move(-1),
          const SingleActivator(LogicalKeyboardKey.arrowRight): () => move(1),
        },
      },
      child: SizedBox(
        width: size,
        child: Column(
          spacing: 12,
          children: [
            Listener(
              onPointerSignal: scroll,
              child: GestureDetector(
                dragStartBehavior: DragStartBehavior.down,
                onVerticalDragStart: single
                    ? null
                    : (_) {
                        drag = 0;
                        dragged = false;
                      },
                onVerticalDragUpdate: single
                    ? null
                    : (e) {
                        drag += e.delta.dy;
                        if (!dragged && drag.abs() >= 56) {
                          move(drag < 0 ? 1 : -1);
                          dragged = true;
                        }
                      },
                child: SizedBox(
                  height: size + widget.rear.length * 12,
                  child: Stack(
                    alignment: Alignment.topCenter,
                    children: [
                      for (int i = widget.rear.length; i >= 1; i--)
                        Positioned(
                          key: ValueKey(i),
                          left: i * 9.0,
                          top: i * 30.0,
                          child: Semantics(
                            label: '预览${widget.rear[i - 1]['title']}',
                            button: true,
                            child: IeyInk(
                              artwork: true,
                              artworkUrl: widget.rear[i - 1]['cover'],
                              borderRadius: BorderRadius.circular(14),
                              onTap: () => move(i),
                              child: Stack(
                                children: [
                                  cover(widget.rear[i - 1], size - 18 * i, i),
                                  Positioned.fill(
                                    child: DecoratedBox(
                                      decoration: BoxDecoration(
                                        color: c.surface.withValues(
                                          alpha: .16 * i,
                                        ),
                                        borderRadius: BorderRadius.circular(14),
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ),
                      Semantics(
                        button: true,
                        label: '打开${item['title']}',
                        customSemanticsActions: single
                            ? null
                            : {
                                const CustomSemanticsAction(
                                  label: '上一张歌单',
                                ): () =>
                                    move(-1),
                                const CustomSemanticsAction(
                                  label: '下一张歌单',
                                ): () =>
                                    move(1),
                              },
                        child: IeyInk(
                          artwork: true,
                          artworkUrl: item['cover'],
                          borderRadius: BorderRadius.circular(14),
                          focusNode: coverFocus,
                          onTap: widget.open,
                          child: cover(item, size, 0),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
            Row(
              children: [
                Expanded(
                  child: IeyInk(
                    artwork: true,
                    artworkUrl: item['cover'],
                    onTap: widget.open,
                    borderRadius: BorderRadius.circular(8),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 4),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        spacing: 3,
                        children: [
                          SharedArt(
                            'playlist',
                            item['id'],
                            title: item['title'],
                            style: theme.textTheme.titleSmall,
                            child: MovingLabel(
                              item['title'],
                              maxLines: 2,
                              hoverOnly: true,
                              style: theme.textTheme.titleSmall,
                            ),
                          ),
                          if (label.isNotEmpty)
                            MovingLabel(
                              label,
                              hoverOnly: true,
                              style: theme.textTheme.bodySmall?.copyWith(
                                color: c.onSurfaceVariant,
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ),
                if (!single) ...[
                  QuietIconButton(
                    size: 44,
                    iconSize: 44 * .48,
                    tooltip: '上一张歌单',
                    icon: const Icon(Glyph.back),
                    onPressed: () => move(-1),
                  ),
                  const SizedBox(width: 2),
                  SizedBox(
                    width: 36,
                    height: 4,
                    child: DecoratedBox(
                      decoration: BoxDecoration(
                        color: c.outlineVariant,
                        borderRadius: BorderRadius.circular(2),
                      ),
                      child: SpringValue(
                        target: widget.index / (widget.count - 1),
                        spring: Springs.expressiveFastSpatial,
                        builder: (_, t, child) => Align(
                          alignment: Alignment(t.clamp(0, 1) * 2 - 1, 0),
                          child: child,
                        ),
                        child: Container(
                          width: 12,
                          height: 4,
                          decoration: BoxDecoration(
                            color: c.primary,
                            borderRadius: BorderRadius.circular(2),
                          ),
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(width: 2),
                  QuietIconButton(
                    size: 44,
                    iconSize: 44 * .48,
                    tooltip: '下一张歌单',
                    icon: const Icon(Glyph.forward),
                    onPressed: () => move(1),
                  ),
                ],
              ],
            ),
          ],
        ),
      ),
    );
  }
}

// PlaylistPreview.kt slides only the front cover. Keep one entry per playlist
// so a quick reversal retargets the visible cover from its current position.
class _DeckCover extends StatefulWidget {
  const _DeckCover(this.item, this.side, this.direction);
  final Json item;
  final double side;
  final int direction;

  @override
  State<_DeckCover> createState() => _DeckCoverState();
}

class _DeckCoverState extends State<_DeckCover> {
  final outgoing = <int, (Json, int)>{};
  bool first = true, reduced = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) {
      first = true;
      outgoing.clear();
    }
  }

  @override
  void didUpdateWidget(_DeckCover old) {
    super.didUpdateWidget(old);
    if (reduced || old.item['id'] == widget.item['id']) return;
    first = false;
    outgoing.remove(widget.item['id']);
    outgoing[old.item['id']] = (old.item, -widget.direction);
  }

  Widget cover(Json item, {int? exit}) {
    final id = item['id'] as int;
    final front = widget.direction != 0;
    final art = Artwork(
      item['cover'],
      playlistId: id,
      size: widget.side,
      radius: 14,
    );
    final content = front ? SharedArt('playlist', id, child: art) : art;
    if (reduced) return content;
    return TweenAnimationBuilder<double>(
      key: ValueKey(id),
      tween: Tween(begin: first ? 1 : 0, end: exit == null ? 1 : 0),
      curve: MotionCurve.fastEffects,
      duration: MotionCurve.fastEffects.duration,
      onEnd: exit == null ? null : () => setState(() => outgoing.remove(id)),
      builder: (_, value, child) =>
          Opacity(opacity: value.clamp(0, 1), child: child),
      child: !front
          ? art
          : TweenAnimationBuilder<double>(
              tween: Tween(
                begin: first ? 0 : widget.direction / 6,
                end: (exit ?? 0) / 6,
              ),
              curve: MotionCurve.spatial,
              duration: MotionCurve.spatial.duration,
              builder: (_, value, child) => FractionalTranslation(
                translation: Offset(0, value),
                child: child,
              ),
              child: content,
            ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Stack(
      children: [
        for (final (item, direction) in outgoing.values)
          cover(item, exit: direction),
        cover(widget.item),
      ],
    );
  }
}
