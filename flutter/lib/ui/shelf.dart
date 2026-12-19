import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/native.dart';
import '../core/player.dart';
import 'track_row.dart';
import 'workspace.dart';

class ShelfTitle extends StatelessWidget {
  const ShelfTitle(
    this.text,
    this.open, {
    super.key,
    this.trailing,
    this.play,
    this.prominent = false,
    this.playing = false,
  });
  final String text;
  final VoidCallback open;
  final Widget? trailing;
  final VoidCallback? play;
  final bool prominent, playing;
  @override
  Widget build(BuildContext context) => SizedBox(
    height: 52,
    child: Row(
      children: [
        Expanded(
          child: Align(
            alignment: Alignment.centerLeft,
            child: InkWell(
              onTap: open,
              borderRadius: BorderRadius.circular(12),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Flexible(
                    child: Text(
                      text,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: prominent ? 24 : 21,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                  ),
                  const SizedBox(width: 6),
                  const Icon(Icons.arrow_forward_rounded, size: 18),
                ],
              ),
            ),
          ),
        ),
        ?trailing,
        if (play != null)
          IconButton.filled(
            tooltip: playing ? '暂停$text' : '播放$text',
            style: IconButton.styleFrom(
              minimumSize: Size.square(prominent ? 48 : 40),
              backgroundColor: prominent
                  ? null
                  : Theme.of(context).colorScheme.surfaceContainerHigh,
              foregroundColor: prominent
                  ? null
                  : Theme.of(context).colorScheme.primary,
              shape: MaterialShapeBorder(
                shape: playing
                    ? MaterialShapes.cookie12Sided
                    : MaterialShapes.square,
              ),
            ),
            onPressed: play,
            icon: Icon(
              playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
            ),
          ),
      ],
    ),
  );
}

class SongPreview extends StatelessWidget {
  const SongPreview(
    this.rows,
    this.kind,
    this.title, {
    super.key,
    this.args = const {},
    this.limit = 4,
    this.columns = 1,
    this.remaining = const [],
  });
  final List<Track> rows;
  final int limit, columns;
  final List<int> remaining;
  final String kind, title;
  final Json args;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final origin = PlaySource(kind, title, args);
    final count = rows.length.clamp(0, limit);
    Widget tile(int i) => TrackRow(
      rows,
      i,
      origin,
      style: RowStyle.preview,
      onChoose: () =>
          w.player.fromSource(origin, rows, at: i, remaining: remaining),
    );
    return ClipRRect(
      borderRadius: BorderRadius.circular(18),
      child: Column(
        children: [
          for (int i = 0; i < count; i += columns)
            if (columns == 1)
              tile(i)
            else
              Row(
                spacing: 12,
                children: [
                  for (int j = i; j < i + columns; j++)
                    Expanded(
                      child: j < count ? tile(j) : const SizedBox.shrink(),
                    ),
                ],
              ),
        ],
      ),
    );
  }
}

/// ShelfNavigation.kt keeps focus on the song that the keyboard scrolled to.
class ShelfStrip extends StatefulWidget {
  const ShelfStrip({
    super.key,
    required this.length,
    required this.builder,
    this.weights,
    this.itemExtent,
    this.radius = 19,
  }) : assert((weights == null) != (itemExtent == null));
  final int length;
  final Widget Function(BuildContext, int, FocusNode) builder;
  final List<int>? weights;
  final double? itemExtent;
  final double radius;
  @override
  State<ShelfStrip> createState() => _StripState();
}

class _StripState extends State<ShelfStrip> {
  final carousel = CarouselController();
  final list = ScrollController();
  final nodes = <int, FocusNode>{};
  FocusNode node(int i) => nodes.putIfAbsent(i, () => FocusNode());
  @override
  void dispose() {
    for (final n in nodes.values) {
      n.dispose();
    }
    carousel.dispose();
    list.dispose();
    super.dispose();
  }

  void move(int index) {
    if (index < 0 || index >= widget.length) return;
    final reduced = MediaQuery.disableAnimationsOf(context);
    const duration = Duration(milliseconds: 280);
    if (widget.weights != null) {
      carousel.animateToItem(
        index,
        duration: reduced ? const Duration(microseconds: 1) : duration,
        curve: Curves.easeOutCubic,
      );
    } else if (list.hasClients) {
      final offset = (widget.itemExtent! * index).clamp(
        0.0,
        list.position.maxScrollExtent,
      );
      if (reduced) {
        list.jumpTo(offset);
      } else {
        list.animateTo(offset, duration: duration, curve: Curves.easeOutCubic);
      }
    }
    // A FocusNode can be requested before the lazy child is built.
    node(index).requestFocus();
  }

  Widget item(BuildContext context, int index) => CallbackShortcuts(
    bindings: {
      const SingleActivator(LogicalKeyboardKey.arrowLeft): () =>
          move(index - 1),
      const SingleActivator(LogicalKeyboardKey.arrowRight): () =>
          move(index + 1),
    },
    child: Listener(
      onPointerDown: (_) => node(index).requestFocus(),
      child: widget.builder(context, index, node(index)),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final scroll = ScrollConfiguration.of(context);
    return ScrollConfiguration(
      behavior: scroll.copyWith(
        dragDevices: {...scroll.dragDevices, PointerDeviceKind.mouse},
      ),
      child: widget.weights == null
          ? ListView.builder(
              controller: list,
              scrollDirection: Axis.horizontal,
              itemExtent: widget.itemExtent,
              itemCount: widget.length,
              itemBuilder: item,
            )
          : CarouselView.weightedBuilder(
              controller: carousel,
              flexWeights: widget.weights!,
              itemCount: widget.length,
              // weightedBuilder delegates the complete tile, including the mask.
              itemBuilder: (context, i) => Padding(
                padding: const EdgeInsets.symmetric(horizontal: 4),
                child: Material(
                  color: Theme.of(context).colorScheme.surfaceContainerHigh,
                  borderRadius: BorderRadius.circular(widget.radius),
                  clipBehavior: Clip.antiAlias,
                  child: item(context, i),
                ),
              ),
              itemSnapping: true,
              enableSplash: false,
            ),
    );
  }
}

/// Controls.kt connected toggle group. Keep the adapter local until
/// material_ui exposes the connected shapes and selection behavior.
class ConnectedChoices<T extends Object> extends StatefulWidget {
  const ConnectedChoices({
    super.key,
    required this.choices,
    required this.selected,
    required this.onSelect,
    this.unread,
  });
  final Map<T, String> choices;
  final T selected;
  final ValueChanged<T> onSelect;
  final int Function(T)? unread;

  @override
  State<ConnectedChoices<T>> createState() => _ChoiceState<T>();
}

class _ChoiceState<T extends Object> extends State<ConnectedChoices<T>> {
  final scroll = ScrollController();
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    final options = widget.choices.entries.toList();
    return LayoutBuilder(
      builder: (context, box) {
        final scale = MediaQuery.textScalerOf(context).scale(14) / 14;
        final tight = box.maxWidth < 60 * options.length * scale;
        final width = box.maxWidth.isFinite ? box.maxWidth : 0.0;
        Widget choice(int i) {
          final item = options[i];
          final selected = widget.selected == item.key;
          final badge = widget.unread?.call(item.key) ?? 0;
          return Expanded(
            child: Semantics(
              selected: selected,
              inMutuallyExclusiveGroup: true,
              child: FilledButton(
                style: ButtonStyle(
                  padding: WidgetStatePropertyAll(
                    EdgeInsets.symmetric(
                      horizontal: tight ? 4 : 10,
                      vertical: 8,
                    ),
                  ),
                  minimumSize: const WidgetStatePropertyAll(Size(40, 40)),
                  animationDuration: reduced
                      ? Duration.zero
                      : const Duration(milliseconds: 180),
                  visualDensity: VisualDensity.standard,
                  backgroundColor: WidgetStatePropertyAll(
                    selected ? c.primary : c.surfaceContainerHigh,
                  ),
                  foregroundColor: WidgetStatePropertyAll(
                    selected ? c.onPrimary : c.onSurface,
                  ),
                  shape: WidgetStateProperty.resolveWith((states) {
                    final pressed = states.contains(WidgetState.pressed);
                    final outer = Radius.circular(pressed ? 12 : 24);
                    final inner = Radius.circular(pressed ? 4 : 8);
                    return RoundedRectangleBorder(
                      borderRadius: BorderRadius.horizontal(
                        left: selected || i == 0 ? outer : inner,
                        right: selected || i == options.length - 1
                            ? outer
                            : inner,
                      ),
                    );
                  }),
                ),
                onPressed: () {
                  if (!selected) widget.onSelect(item.key);
                },
                child: Badge(
                  isLabelVisible: badge > 0,
                  offset: const Offset(5, -3),
                  child: Text(
                    item.value,
                    semanticsLabel: badge > 0
                        ? '${item.value}，$badge 条未读'
                        : null,
                    maxLines: 1,
                    softWrap: false,
                  ),
                ),
              ),
            ),
          );
        }

        final row = Row(
          spacing: 2,
          children: [for (int i = 0; i < options.length; i++) choice(i)],
        );
        if (width == 0) return IntrinsicWidth(child: row);
        return SingleChildScrollView(
          controller: scroll,
          scrollDirection: Axis.horizontal,
          child: ConstrainedBox(
            constraints: BoxConstraints(minWidth: width),
            child: IntrinsicWidth(child: row),
          ),
        );
      },
    );
  }
}
