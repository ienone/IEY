import 'package:material_ui/material_ui.dart';

import '../core/track_view.dart';
import 'workspace.dart';

class TrackTools extends StatefulWidget {
  const TrackTools(
    this.view, {
    super.key,
    required this.changed,
    required this.close,
    this.hint = '歌名、歌手或专辑',
    this.exitLabel = '退出查找',
  });
  final TrackView view;
  final String hint, exitLabel;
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
              prefixIcon: IconButton(
                tooltip: widget.exitLabel,
                icon: const Icon(Icons.arrow_back_rounded),
                onPressed: widget.close,
              ),
              suffixIcon: input.text.isEmpty
                  ? null
                  : IconButton(
                      tooltip: '清除搜索词',
                      icon: const Icon(Icons.close_rounded),
                      onPressed: () {
                        input.clear();
                        change('');
                        focus.requestFocus();
                      },
                    ),
            ),
          ),
        ),
        PopupMenuButton<TrackOrder>(
          tooltip: view.order.label,
          icon: Icon(
            Icons.sort_rounded,
            color: view.order == TrackOrder.original
                ? null
                : theme.colorScheme.primary,
          ),
          onSelected: (o) {
            view.set(sort: o);
            widget.changed();
          },
          itemBuilder: (_) => [
            for (final item in TrackOrder.values)
              CheckedPopupMenuItem(
                checked: item == view.order,
                value: item,
                child: Text(item.label),
              ),
          ],
        ),
      ],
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
  });
  final VoidCallback? play, shuffle;
  final bool resume, playing, busy, filtered;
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
    final icon = Icon(playing ? Icons.pause_rounded : Icons.play_arrow_rounded);
    final textWidth =
        MediaQuery.textScalerOf(context).scale(14) *
        (startLabel.length + 0.6).clamp(4.6, 8.6);
    return Wrap(
      spacing: 8,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        if (available < (shuffle == null ? 76 : 132) + textWidth)
          IconButton.filled(tooltip: label, onPressed: play, icon: icon)
        else
          FilledButton.icon(
            style: FilledButton.styleFrom(minimumSize: const Size(48, 48)),
            onPressed: play,
            icon: icon,
            label: SizedBox(
              width: textWidth,
              child: Text(label, textAlign: TextAlign.center),
            ),
          ),
        if (shuffle != null)
          IconButton.filledTonal(
            tooltip: busy ? '正在准备随机播放' : '随机播放',
            onPressed: busy ? null : shuffle,
            icon: busy
                ? const SizedBox.square(
                    dimension: 20,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : const Icon(Icons.shuffle_rounded),
          ),
      ],
    );
  }
}
