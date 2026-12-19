import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'login.dart';
import 'playback_options.dart';
import 'settings.dart';
import 'transport.dart';
import 'workspace.dart';

class PlayerTools extends StatelessWidget {
  const PlayerTools({super.key, required this.width, required this.close});
  final double width;
  final VoidCallback close;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final player = w.player, song = player.track!;
    final prefs = Prefs.of(context);
    final liked = w.session.liked.contains(song.id);
    final timer = player.stopAt != null || player.sleepAfterSong;
    final actions = <String, (IconData, String, VoidCallback)>{
      if (song.id != null)
        'favorite': (
          liked ? Icons.favorite_rounded : Icons.favorite_outline_rounded,
          liked ? '取消喜欢' : '喜欢这首歌',
          () {
            if (w.session.id == null) {
              login(context, w.session);
              return;
            }
            perform(context, () => w.session.toggle(song));
          },
        ),
      'queue': (Icons.queue_music_rounded, '待播队列', w.queue),
      if (song.id != null)
        'comments': (
          Icons.chat_bubble_outline_rounded,
          '歌曲评论',
          () => w.go('comments', song.title, {'id': song.id, 'song': song}),
        ),
      'quality': (
        Icons.graphic_eq_rounded,
        '音质',
        () => audioSettings(context, player),
      ),
      if (w.session.id != null)
        'together': (Icons.headphones_rounded, '一起听', w.together),
      'timer': (
        Icons.bedtime_outlined,
        '定时停止播放',
        () => _timer(context, player),
      ),
      'volume': (
        player.volume == 0 ? Icons.volume_off_rounded : Icons.volume_up_rounded,
        '调节音量',
        () => showDialog<void>(
          context: context,
          builder: (_) =>
              AlertDialog(title: const Text('音量'), content: VolumeMenu(player)),
        ),
      ),
      'settings': (
        Icons.display_settings_rounded,
        '播放器显示选项',
        () => showDialog<void>(
          context: context,
          builder: (ctx) => AlertDialog(
            scrollable: true,
            title: const Text('播放器显示'),
            content: SizedBox(width: 400, child: PlayerOptions(player)),
            actions: [
              FilledButton(
                onPressed: () => Navigator.pop(ctx),
                child: const Text('完成'),
              ),
            ],
          ),
        ),
      ),
    };
    final pinned = prefs.playerTools.where(actions.containsKey);
    final ordered = [
      ...pinned,
      ...actions.keys.where((k) => !pinned.contains(k)),
    ];
    final count = prefs.get('showTools') == false
        ? 0
        : ((width / 52).floor() - 2).clamp(0, pinned.length);
    final hidden = ordered.skip(count);
    Widget control(String id) {
      final (icon, label, run) = actions[id]!;
      if (id == 'favorite') return Heart(song, withCount: true);
      if (id == 'volume') return VolumeButton(player);
      final button = IconButton(
        tooltip: label,
        onPressed: run,
        icon: Icon(icon),
      );
      if (id == 'comments') {
        return _Comments(key: ValueKey(song.id), id: song.id!, child: button);
      }
      return id == 'timer'
          ? Badge(isLabelVisible: timer, child: button)
          : button;
    }

    final overflow = <String, (IconData, String, VoidCallback)>{
      for (final name in hidden) name: actions[name]!,
      'lyrics': (
        Icons.timer_outlined,
        '校准歌词',
        () => adjustLyrics(context, song),
      ),
      'tools': (
        Icons.sort_rounded,
        '编辑快捷按钮',
        () => showDialog<void>(
          context: context,
          builder: (_) => const PlayerToolEditor(),
        ),
      ),
    };
    return Material(
      color: Theme.of(context).colorScheme.surfaceContainerHigh
          .withValues(alpha: .76),
      borderRadius: BorderRadius.circular(28),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        spacing: 4,
        children: [
          for (final tool in ordered.take(count))
            SizedBox.square(dimension: 48, child: Center(child: control(tool))),
          Badge(
            isLabelVisible: timer && hidden.contains('timer'),
            child: PopupMenuButton<String>(
              tooltip: '更多播放操作',
              icon: const Icon(Icons.more_horiz_rounded),
              onSelected: (key) => overflow[key]!.$3(),
              itemBuilder: (_) => [
                for (final item in overflow.entries)
                  PopupMenuItem(
                    value: item.key,
                    child: Row(
                      spacing: 12,
                      children: [
                        Icon(item.value.$1, size: 20),
                        Text(item.value.$2),
                      ],
                    ),
                  ),
              ],
            ),
          ),
          IconButton.filledTonal(
            tooltip: '收起舞台',
            onPressed: close,
            icon: const Icon(Icons.keyboard_arrow_down_rounded),
          ),
        ],
      ),
    );
  }
}

class _Comments extends StatefulWidget {
  const _Comments({required super.key, required this.id, required this.child});
  final int id;
  final Widget child;
  @override
  State<_Comments> createState() => _CommentsState();
}

class _CommentsState extends State<_Comments> {
  late final count = library('comment_count', {'id': widget.id});
  @override
  Widget build(BuildContext context) => Stack(
    clipBehavior: Clip.none,
    children: [
      widget.child,
      Positioned(
        right: -3,
        top: 0,
        child: IgnorePointer(
          child: FutureBuilder(
            future: count,
            builder: (_, snap) => Text(
              snap.data is int ? compactCount(snap.data as int) : '',
              style: const TextStyle(fontSize: 10, fontWeight: FontWeight.w600),
            ),
          ),
        ),
      ),
    ],
  );
}

Future<void> _timer(BuildContext context, Player player) async {
  final end = player.stopAt;
  final minutes = await showDialog<int>(
    context: context,
    builder: (ctx) => SimpleDialog(
      title: Text(
        end != null
            ? '剩余 ${(end.difference(DateTime.now()).inSeconds / 60).ceil()} 分钟'
            : player.sleepAfterSong
            ? '播完这首歌后停止'
            : '定时停止播放',
      ),
      children: [
        for (final m in [
          15,
          30,
          45,
          60,
          if (player.roomSelect == null) -1,
          if (player.sleepAfterSong || end != null) 0,
        ])
          SimpleDialogOption(
            onPressed: () => Navigator.pop(ctx, m),
            child: Text(
              m > 0
                  ? '$m 分钟后'
                  : m < 0
                  ? '播完这首歌'
                  : '取消定时',
            ),
          ),
      ],
    ),
  );
  if (minutes == null || !context.mounted) return;
  if (minutes < 0) {
    player.afterSong();
  } else {
    player.sleep(minutes);
  }
}
