import 'package:material_ui/material_ui.dart';

import '../../core/track_view.dart';
import '../design/action_button.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../shell/workspace.dart';

class TrackTools extends StatefulWidget {
  const TrackTools(
    this.view, {
    super.key,
    required this.changed,
    required this.close,
    this.hint = '歌名、歌手或专辑',
    this.exitLabel = '退出查找',
    this.original,
  });
  final TrackView view;
  final String hint, exitLabel;
  final String? original;
  final VoidCallback changed, close;
  @override
  State<TrackTools> createState() => _ToolsState();
}

class _ToolsState extends State<TrackTools> {
  final focus = FocusNode();
  late final input = TextEditingController(text: widget.view.query);
  late final entry = context.getInheritedWidgetOfExactType<Workspace>()!.entry;
  @override
  void initState() {
    super.initState();
    entry?.onBack = widget.close;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) focus.requestFocus();
    });
  }

  @override
  void dispose() {
    focus.dispose();
    input.dispose();
    entry?.onBack = null;
    super.dispose();
  }

  @override
  void didUpdateWidget(TrackTools oldWidget) {
    super.didUpdateWidget(oldWidget);
    final query = widget.view.query;
    if (input.text != query) {
      input.value = TextEditingValue(
        text: query,
        selection: TextSelection.collapsed(offset: query.length),
      );
    }
  }

  void change(String value) {
    widget.view.set(text: value);
    widget.changed();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final view = widget.view;
    return Row(
      spacing: 10,
      children: [
        Expanded(
          child: TextField(
            controller: input,
            focusNode: focus,
            autofocus: true,
            onChanged: change,
            onSubmitted: (_) => focus.unfocus(),
            decoration: InputDecoration(
              filled: true,
              fillColor: theme.colorScheme.surfaceContainerHigh,
              border: OutlineInputBorder(
                borderSide: BorderSide.none,
                borderRadius: BorderRadius.circular(40),
              ),
              hintText: widget.hint,
              prefixIcon: QuietIconButton(
                tooltip: widget.exitLabel,
                icon: const Icon(Glyph.back),
                onPressed: widget.close,
              ),
              suffixIcon: input.text.isEmpty
                  ? null
                  : QuietIconButton(
                      tooltip: '清除搜索词',
                      icon: const Icon(Glyph.close),
                      onPressed: () {
                        input.clear();
                        change('');
                        focus.requestFocus();
                      },
                    ),
            ),
          ),
        ),
        TrackSortMenu(view, changed: widget.changed, original: widget.original),
      ],
    );
  }
}

class TrackSortMenu extends StatelessWidget {
  const TrackSortMenu(
    this.view, {
    super.key,
    required this.changed,
    this.original,
  });
  final TrackView view;
  final String? original;
  final VoidCallback changed;
  String label(TrackOrder order) =>
      order == TrackOrder.original ? original ?? order.label : order.label;

  @override
  Widget build(BuildContext context) {
    final options = original == null
        ? TrackOrder.values
        : const [TrackOrder.original, TrackOrder.title, TrackOrder.artist];
    return IeyMenuAnchor(
      menuChildren: [
        for (final item in options)
          ChoiceMenuItem(
            selected: item == view.order,
            label: label(item),
            onPressed: () {
              if (item == view.order) return;
              view.set(sort: item);
              changed();
            },
          ),
      ],
      builder: (_, menu, _) {
        final toggle = menu.isOpen ? menu.close : menu.open;
        final hint = label(view.order);
        const icon = Icon(Glyph.sort);
        return original == null && view.order != TrackOrder.original
            ? ActionButton(tooltip: hint, icon: icon, onPressed: toggle)
            : QuietIconButton(tooltip: hint, icon: icon, onPressed: toggle);
      },
    );
  }
}

class CollectionPlayback extends StatelessWidget {
  const CollectionPlayback({
    super.key,
    required this.play,
    required this.resume,
    required this.playing,
    this.shuffle,
    this.busy = false,
    this.filtered = false,
    this.available = double.infinity,
    this.startLabel = '播放全部',
    this.tonal = false,
  });
  final VoidCallback? play, shuffle;
  final bool resume, playing, busy, filtered, tonal;
  final double available;
  final String startLabel;

  @override
  Widget build(BuildContext context) {
    final label = playing
        ? '暂停'
        : resume
        ? '继续播放'
        : filtered
        ? '播放结果'
        : startLabel;
    final colors = Theme.of(context).colorScheme;
    final icon = Icon(playing ? Glyph.pause : Glyph.play, size: 22);
    final textWidth =
        MediaQuery.textScalerOf(context).scale(14) *
        startLabel.length.clamp(4, 8);
    return Wrap(
      spacing: 8,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        if (available < (shuffle == null ? 76 : 132) + textWidth)
          IconButton.filled(
            style: IconButton.styleFrom(fixedSize: const Size.square(48)),
            tooltip: label,
            onPressed: play,
            icon: icon,
          )
        else
          FilledButton(
            style: FilledButton.styleFrom(
              minimumSize: Size(textWidth + 76, 48),
              visualDensity: VisualDensity.standard,
              backgroundColor: tonal ? colors.tertiaryContainer : null,
              foregroundColor: tonal ? colors.onTertiaryContainer : null,
              overlayColor: Colors.transparent,
              padding: const EdgeInsets.symmetric(horizontal: 24),
            ),
            onPressed: play,
            child: Row(
              mainAxisSize: MainAxisSize.min,
              spacing: 6,
              children: [icon, Text(label, maxLines: 1, softWrap: false)],
            ),
          ),
        if (shuffle != null)
          IconButton.filledTonal(
            style: IconButton.styleFrom(
              fixedSize: const Size.square(48),
              backgroundColor: colors.tertiaryContainer,
              foregroundColor: colors.onTertiaryContainer,
              overlayColor: Colors.transparent,
            ),
            tooltip: busy ? '正在准备随机播放' : '随机播放',
            onPressed: busy ? null : shuffle,
            icon: busy
                ? const SizedBox.square(
                    dimension: 18,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : const Icon(Glyph.shuffle, size: 22),
          ),
      ],
    );
  }
}
