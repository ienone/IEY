import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../library/track_row.dart';
import '../player/transport.dart';
import '../shell/workspace.dart';
import 'glyph.dart';
import 'iey_ink.dart';
import 'motion.dart';
import 'text_scale.dart';

class ShelfTitle extends StatelessWidget {
  const ShelfTitle(
    this.text,
    this.open, {
    super.key,
    this.trailing,
    this.play,
    this.prominent = false,
    this.playing = false,
    this.tonal = false,
  });
  final String text;
  final VoidCallback? open;
  final Widget? trailing;
  final VoidCallback? play;
  final bool prominent, playing, tonal;
  @override
  Widget build(BuildContext context) => SizedBox(
    height: 52,
    child: Row(
      children: [
        Expanded(
          child: Align(
            alignment: Alignment.centerLeft,
            child: IeyInk(
              onTap: open,
              borderRadius: BorderRadius.circular(14),
              child: Container(
                constraints: const BoxConstraints(minHeight: 48),
                padding: const EdgeInsets.only(right: 6),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  spacing: 4,
                  children: [
                    Flexible(
                      child: Semantics(
                        header: true,
                        child: Text(
                          text,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: prominent
                              ? Theme.of(context).textTheme.headlineSmall
                                    ?.copyWith(fontWeight: FontWeight.w700)
                              : tonal
                              ? Theme.of(context).textTheme.titleMedium
                              : Theme.of(context).textTheme.titleLarge,
                        ),
                      ),
                    ),
                    if (open != null)
                      Icon(
                        Glyph.forward,
                        size: 18,
                        color: Theme.of(context).colorScheme.onSurfaceVariant,
                      ),
                  ],
                ),
              ),
            ),
          ),
        ),
        ?trailing,
        if (play != null)
          PlaybackToggle(
            playing: playing,
            label: playing ? '暂停$text' : '播放$text',
            toggle: play,
            sectionSize: prominent ? 48 : 38,
            tonal: tonal,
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
    this.style = RowStyle.track,
    this.wide = false,
    this.remaining = const [],
  });
  final List<Track> rows;
  final int limit, columns;
  final RowStyle style;
  final bool wide;
  final List<int> remaining;
  final String kind, title;
  final Json args;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    final origin = PlaySource(kind, title, args);
    final count = rows.length.clamp(0, limit);
    Widget tile(int i) => TrackRow(
      rows,
      i,
      origin,
      style: style,
      last: i == count - 1,
      wideAt: wide ? 0 : double.infinity,
      titleFlex: 65,
      onChoose: () =>
          w.player.fromSource(origin, rows, at: i, remaining: remaining),
    );
    return Column(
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
    this.linkedPress = false,
    this.enabled = true,
  });
  final Map<T, String> choices;
  final T selected;
  final ValueChanged<T> onSelect;
  final int Function(T)? unread;
  final bool linkedPress, enabled;

  @override
  State<ConnectedChoices<T>> createState() => _ChoiceState<T>();
}

class _ChoiceState<T extends Object> extends State<ConnectedChoices<T>> {
  final scroll = ScrollController();
  // Only the linked pair changes its neighbour's width on press.
  final _linked = <int, WidgetStatesController>{};
  int? pressed;
  WidgetStatesController linkedController(int index) =>
      _linked.putIfAbsent(index, () {
        final states = WidgetStatesController();
        states.listenForMotion(context, () {
          final down = states.value.contains(WidgetState.pressed);
          if (down != (pressed == index)) {
            setState(() => pressed = down ? index : null);
          }
        });
        return states;
      });

  @override
  void dispose() {
    for (final states in _linked.values) {
      states.dispose();
    }
    scroll.dispose();
    super.dispose();
  }

  void reveal() {
    if (!mounted || !scroll.hasClients || widget.choices.length < 2) return;
    final position = scroll.position;
    if (!position.hasContentDimensions || position.maxScrollExtent <= 0) return;
    final index = widget.choices.keys.toList().indexOf(widget.selected);
    if (index >= 0) {
      scroll.jumpTo(
        position.maxScrollExtent * index / (widget.choices.length - 1),
      );
    }
  }

  @override
  void didUpdateWidget(ConnectedChoices<T> old) {
    super.didUpdateWidget(old);
    if (!widget.enabled) pressed = null;
    if (old.selected != widget.selected) {
      WidgetsBinding.instance.addPostFrameCallback((_) => reveal());
    }
  }

  @override
  Widget build(BuildContext context) {
    final options = widget.choices.entries.toList();
    final c = Theme.of(context).colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    final scale = bodyTextScale(context);
    return LayoutBuilder(
      builder: (context, box) {
        final width = box.hasBoundedWidth ? box.maxWidth : 0.0;
        final tight = width > 0 && width < 60 * options.length * scale;
        // Only explicitly linked two-choice rows trade width. Never
        // squeeze a neighbour when large text already needs the extra room.
        final linked =
            widget.linkedPress &&
            options.length == 2 &&
            !reduced &&
            scale <= 1.2 &&
            width >= 128 * scale.clamp(1.0, 1.2);

        Widget choice(int i) {
          final item = options[i];
          final selected = widget.selected == item.key;
          final badge = widget.unread?.call(item.key) ?? 0;
          final ink = selected ? c.onPrimary : c.onSurfaceVariant;
          final fill = selected ? c.primary : c.surfaceContainer;
          const edge = Radius.circular(20);
          return Semantics(
            inMutuallyExclusiveGroup: true,
            selected: selected,
            child: FilledButton(
              isSelected: selected,
              statesController: linked ? linkedController(i) : null,
              onPressed: widget.enabled
                  ? () {
                      if (!selected) widget.onSelect(item.key);
                    }
                  : null,
              style:
                  FilledButton.styleFrom(
                    foregroundColor: ink,
                    backgroundColor: fill,
                    textStyle: Theme.of(context).textTheme.labelLarge,
                    disabledForegroundColor: c.onSurfaceVariant.withValues(
                      alpha: .38,
                    ),
                    disabledBackgroundColor: c.onSurface.withValues(alpha: .10),
                    minimumSize: const Size(40, 40),
                    visualDensity: VisualDensity.standard,
                    tapTargetSize: MaterialTapTargetSize.padded,
                    padding: EdgeInsets.symmetric(
                      horizontal: tight ? 4 : 10,
                      vertical: 8,
                    ),
                  ).copyWith(
                    shape: WidgetStateProperty.resolveWith((states) {
                      final inner = Radius.circular(
                        states.contains(WidgetState.pressed)
                            ? 4
                            : selected
                            ? 20
                            : 8,
                      );
                      return RoundedRectangleBorder(
                        borderRadius: BorderRadius.horizontal(
                          left: i == 0 ? edge : inner,
                          right: i == options.length - 1 ? edge : inner,
                        ),
                      );
                    }),
                  ),
              child: Badge(
                isLabelVisible: badge > 0,
                offset: const Offset(5, -3),
                child: Text(
                  item.value,
                  semanticsLabel: badge > 0 ? '${item.value}，$badge 条未读' : null,
                  maxLines: 1,
                  softWrap: false,
                ),
              ),
            ),
          );
        }

        final buttons = List.generate(options.length, choice);
        if (linked) {
          return SpringValue(
            target: pressed == 0
                ? 1
                : pressed == 1
                ? -1
                : 0,
            spring: Springs.expressiveFastSpatial,
            builder: (context, t, _) {
              final amount = (t * 150).round();
              return Row(
                spacing: 2,
                children: [
                  Expanded(flex: 1000 + amount, child: buttons[0]),
                  Expanded(flex: 1000 - amount, child: buttons[1]),
                ],
              );
            },
          );
        }
        return NotificationListener<ScrollMetricsNotification>(
          onNotification: (_) {
            WidgetsBinding.instance.addPostFrameCallback((_) => reveal());
            return false;
          },
          child: SingleChildScrollView(
            controller: scroll,
            scrollDirection: Axis.horizontal,
            child: ConstrainedBox(
              constraints: BoxConstraints(minWidth: width),
              child: IntrinsicWidth(
                child: Row(
                  spacing: 2,
                  children: [
                    for (final button in buttons) Expanded(child: button),
                  ],
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}
