import 'package:material_ui/material_ui.dart';

import '../core/inbox.dart';
import '../core/multi.dart';
import '../core/native.dart';
import 'design.dart';
import 'moving_label.dart';
import 'shelf.dart';
import 'workspace.dart';
import 'iey_ink.dart';

BorderRadius roomCorners(int index, int count) => BorderRadius.vertical(
  top: Radius.circular(index == 0 ? 20 : 4),
  bottom: Radius.circular(index == count - 1 ? 20 : 4),
);

class RoomVote extends StatelessWidget {
  const RoomVote(this.m, this.item, {super.key, required this.queue});
  final MultiSession m;
  final Json item;
  final bool queue;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final voted = item[queue ? 'voted' : 'liked'] == true;
    final count = item[queue ? 'up' : 'likes'] as int?;
    final pending = m.voting(item);
    final label = queue ? (voted ? '已顶歌' : '顶歌') : '点赞当前歌曲';
    final color = voted || pending ? c.primary : c.onSurface;
    final enabled = !pending && !(queue && voted);
    final reduced = MediaQuery.disableAnimationsOf(context);
    return Tooltip(
      message: label,
      child: Semantics(
        selected: voted,
        button: true,
        label: label,
        value: pending
            ? '提交中'
            : count == null
            ? (voted ? '已提交' : '')
            : queue
            ? '顶歌 $count 次'
            : '共 $count 赞',
        child: TextButton(
          style: TextButton.styleFrom(
            minimumSize: const Size.square(48),
            padding: const EdgeInsets.symmetric(horizontal: 6),
          ),
          onPressed: enabled ? () => m.operate(queue ? 2 : 3, item) : null,
          child: Row(
            mainAxisSize: MainAxisSize.min,
            spacing: 3,
            children: [
              AnimatedScale(
                scale: pending ? 1.18 : 1,
                curve: Curves.easeOutBack,
                duration: reduced
                    ? Duration.zero
                    : const Duration(milliseconds: 200),
                child: Icon(
                  queue
                      ? Icons.arrow_upward_rounded
                      : voted
                      ? Icons.thumb_up_rounded
                      : Icons.thumb_up_outlined,
                  color: color,
                  size: 21,
                ),
              ),
              if (count != null)
                Text(
                  compactCount(count),
                  style: t.textTheme.labelMedium?.copyWith(color: color),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

class RoomSongs extends StatefulWidget {
  const RoomSongs(this.m, {super.key, this.standalone = false});
  final MultiSession m;
  final bool standalone;
  @override
  State<RoomSongs> createState() => _RoomSongsState();
}

class _RoomSongsState extends State<RoomSongs> {
  bool history = false;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.m,
    builder: (context, _) {
      final m = widget.m, t = Theme.of(context), c = t.colorScheme;
      final rows = history ? m.played : m.waiting;
      return Padding(
        padding: EdgeInsets.symmetric(horizontal: widget.standalone ? 12 : 0),
        child: Column(
          children: [
            if (widget.standalone)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 8),
                child: ConnectedChoices(
                  choices: const {false: '房间待播', true: '已播'},
                  selected: history,
                  onSelect: (v) => setState(() => history = v),
                ),
              )
            else
              Row(
                children: [
                  Expanded(
                    child: Text(
                      history ? '已播放' : '接下来播放',
                      style: t.textTheme.titleSmall,
                    ),
                  ),
                  TextButton.icon(
                    onPressed: () => setState(() => history = !history),
                    icon: Icon(
                      history
                          ? Icons.queue_music_rounded
                          : Icons.history_rounded,
                      size: 18,
                    ),
                    label: Text(history ? '回到待播' : '已播'),
                  ),
                ],
              ),
            Expanded(
              child: rows.isEmpty
                  ? Center(
                      child: Text(
                        history ? '暂无已播歌曲' : '还没有待播歌曲',
                        style: t.textTheme.bodyMedium?.copyWith(
                          color: c.onSurfaceVariant,
                        ),
                      ),
                    )
                  : ListView.separated(
                      key: PageStorageKey(('room-songs', m.roomId, history)),
                      padding: const EdgeInsets.only(bottom: 12),
                      itemCount: rows.length,
                      separatorBuilder: (_, _) => const SizedBox(height: 2),
                      itemBuilder: (context, i) {
                        final item = rows[i],
                            mine = m.mine(item),
                            by = mine ? '我' : item['by'];
                        final subtitle = [
                          if ((item['artist'] as String?)?.isNotEmpty == true)
                            item['artist'],
                          if (by != null) by == '系统推荐' ? by : '$by 点的',
                        ].join('  ');
                        return Material(
                          key: ValueKey(item['entry']),
                          color: c.surfaceContainer,
                          borderRadius: roomCorners(i, rows.length),
                          child: Padding(
                            padding: const EdgeInsets.fromLTRB(10, 8, 4, 8),
                            child: Row(
                              children: [
                                Artwork(item['cover'], size: 42, radius: 10),
                                Expanded(
                                  child: Padding(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 10,
                                    ),
                                    child: Column(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.start,
                                      children: [
                                        MovingLabel(
                                          item['title'],
                                          maxLines: 2,
                                          hoverOnly: true,
                                          style: t.textTheme.titleSmall,
                                        ),
                                        if (subtitle.isNotEmpty)
                                          MovingLabel(
                                            subtitle,
                                            hoverOnly: true,
                                            style: t.textTheme.bodySmall
                                                ?.copyWith(
                                                  color: c.onSurfaceVariant,
                                                ),
                                          ),
                                      ],
                                    ),
                                  ),
                                ),
                                if (!history) ...[
                                  RoomVote(m, item, queue: true),
                                  if (mine)
                                    QuietIconButton(
                                      tooltip: '移出队列',
                                      onPressed: m.busy || m.voting(item)
                                          ? null
                                          : () => m.operate(7, item),
                                      icon: const Icon(Icons.close_rounded),
                                    ),
                                ],
                              ],
                            ),
                          ),
                        );
                      },
                    ),
            ),
          ],
        ),
      );
    },
  );
}

class RoomActivity extends StatelessWidget {
  const RoomActivity(this.message, {super.key});
  final Letter message;
  String? caption(String? title) {
    if (title == null) return null;
    final text = message.text;
    if (text.contains(title)) {
      if (text.contains('来了，带来歌曲')) {
        return '${text.split('来了，带来歌曲').first} 加入并点歌';
      }
      if (text.contains('推荐了歌曲')) return '${text.split('推荐了歌曲').first} 点歌';
      if (text.contains('被切掉了')) return '投票切歌';
      if (text.contains('大家也可能喜欢') || text.contains('大家可能也喜欢')) return '房间推荐';
    }
    return text == title ? null : text;
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context), c = t.colorScheme;
    final song = message.song;
    if (song == null) {
      return Center(
        child: Text(
          message.text,
          style: t.textTheme.bodySmall?.copyWith(color: c.onSurfaceVariant),
        ),
      );
    }
    final card = message.attachment!;
    final title = card['title'] as String?;
    final time = DateTime.fromMillisecondsSinceEpoch(message.time);
    final clock =
        '${time.hour.toString().padLeft(2, '0')}:${time.minute.toString().padLeft(2, '0')}';
    final subtitle = [
      caption(title) ?? message.sender?.name,
      card['artist'],
    ].whereType<String>().where((s) => s.isNotEmpty).join('  ');
    return Material(
      color: c.surfaceContainerHigh,
      borderRadius: BorderRadius.circular(16),
      clipBehavior: Clip.antiAlias,
      child: Semantics(
        label: '打开歌曲',
        button: true,
        child: IeyInk(
          onTap: () => w.go('single', title ?? '歌曲', {'id': song}),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
            child: Row(
              spacing: 12,
              children: [
                Artwork(card['cover'], size: 40, radius: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      MovingLabel(
                        title ?? message.text,
                        style: t.textTheme.titleSmall,
                        hoverOnly: true,
                        maxLines: 2,
                      ),
                      if (subtitle.isNotEmpty)
                        MovingLabel(
                          subtitle,
                          style: t.textTheme.bodySmall?.copyWith(
                            color: c.onSurfaceVariant,
                          ),
                          hoverOnly: true,
                        ),
                    ],
                  ),
                ),
                Text(
                  clock,
                  style: t.textTheme.labelSmall?.copyWith(
                    color: c.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
