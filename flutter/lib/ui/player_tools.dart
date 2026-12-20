import 'package:material_ui/material_ui.dart';

import 'detail_options.dart';
import '../core/catalog.dart';
import 'actions.dart';
import 'action_button.dart';
import 'quality_menu.dart';
import 'song_popup.dart';

import '../core/account.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'login.dart';
import 'playback_options.dart';
import 'settings.dart';
import 'player_tool_editor.dart';
import 'transport.dart';
import 'workspace.dart';
import 'iey_ink.dart';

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
        () => SongActions(song: song).show(context, sound: true),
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
        () => showSongPopup(context, width: 210, child: VolumeMenu(player)),
      ),
      'settings': (
        Icons.display_settings_rounded,
        '播放器显示选项',
        () => detailOptions(
          context,
          DetailOptions('播放器显示', child: PlayerOptions(player)),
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
      if (id == 'favorite') return Heart(song, withCount: true, player: true);
      if (id == 'volume') return VolumeButton(player);
      if (id == 'quality') {
        return Builder(
          builder: (ctx) => QuietIconButton(
            tooltip: label,
            onPressed: () => SongActions(song: song).show(ctx, sound: true),
            icon: Icon(icon),
          ),
        );
      }
      if (id == 'timer') {
        return Builder(
          builder: (ctx) => Badge(
            isLabelVisible: timer,
            child: QuietIconButton(
              tooltip: label,
              onPressed: () => _timer(ctx, player),
              icon: Icon(icon),
            ),
          ),
        );
      }

      final button = QuietIconButton(
        tooltip: label,
        onPressed: run,
        icon: Icon(icon),
      );
      if (id == 'comments') {
        return _Comments(
          key: ValueKey(song.id),
          id: song.id!,
          label: label,
          onTap: run,
        );
      }
      return button;
    }

    final overflow = <String, (IconData, String, VoidCallback)>{
      for (final name in hidden) name: actions[name]!,
      'lyrics': (
        Icons.lyrics_outlined,
        '校准歌词',
        () => adjustLyrics(context, song),
      ),
      'tools': (
        Icons.sort_rounded,
        '编辑快捷按钮',
        () => detailOptions(context, const PlayerToolEditor()),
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
            child: Builder(
              builder: (anchor) => QuietIconButton(
                tooltip: '更多播放操作',
                icon: const Icon(Icons.more_horiz_rounded),
                onPressed: () => showSongPopup(
                  anchor,
                  child: _More(
                    song: song,
                    workspace: w,
                    actions: overflow,
                    reduced: MediaQuery.disableAnimationsOf(anchor),
                  ),
                ),
              ),
            ),
          ),
          ActionButton(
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
  const _Comments({
    required super.key,
    required this.id,
    required this.label,
    required this.onTap,
  });
  final int id;
  final String label;
  final VoidCallback onTap;
  @override
  State<_Comments> createState() => _CommentsState();
}

class _CommentsState extends State<_Comments> {
  late final count = library('comment_count', {'id': widget.id});
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: count,
    builder: (_, snap) => SongMetric(
      label: widget.label,
      onTap: widget.onTap,
      player: true,
      count: snap.data as int?,
    ),
  );
}

enum _ToolMenu { more, quality }

class _More extends StatefulWidget {
  const _More({
    required this.song,
    required this.workspace,
    required this.actions,
    required this.reduced,
  });
  final Track song;
  final Workspace workspace;
  final bool reduced;
  final Map<String, (IconData, String, VoidCallback)> actions;
  @override
  State<_More> createState() => _MoreState();
}

class _MoreState extends State<_More> {
  bool quality = false;
  late final w = widget.workspace;
  late final song = widget.song;
  late final levels = song.id == null ? null : w.session.qualitiesFor(song.id!);
  late final lyrics = w.player.lyrics.load(song);
  late final comments = library('comment_count', {'id': song.id});
  @override
  Widget build(BuildContext context) {
    final p = w.player;
    return FutureBuilder(
      future: levels,
      builder: (context, available) {
        final child =
            quality && available.connectionState != ConnectionState.waiting;
        void back() => setState(() => quality = false);
        Widget tool(String id) {
          final (icon, label, run) = widget.actions[id]!;
          final count = switch (id) {
            'favorite' => w.session.hearts(song.id!),
            'comments' => comments,
            _ => null,
          };
          return SongMenuItem(
            label,
            leading: id == 'quality' && quality
                ? const SizedBox.square(
                    dimension: 20,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : Icon(icon, size: 20),
            trailing: count == null
                ? null
                : FutureBuilder(
                    future: count,
                    builder: (_, snap) => snap.data is int
                        ? Text(compactCount(snap.data! as int))
                        : const SizedBox.shrink(),
                  ),
            run: () {
              if (id == 'quality') {
                setState(() => quality = true);
              } else {
                Navigator.pop(context);
                run();
              }
            },
          );
        }

        return SongMenuPages(
          page: child ? _ToolMenu.quality : _ToolMenu.more,
          back: quality ? back : null,
          reduced: widget.reduced,
          child: child
              ? ListenableBuilder(
                  listenable: p,
                  builder: (_, _) => QualityMenu(
                    song: song,
                    player: p,
                    current: true,
                    levels: available.data ?? qualities.keys.toSet(),
                    back: back,
                    standalone: false,
                  ),
                )
              : Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (final id in widget.actions.keys)
                      if (id != 'lyrics' && id != 'tools') tool(id),
                    FutureBuilder(
                      future: lyrics,
                      builder: (_, snap) => snap.data?.isNotEmpty == true
                          ? tool('lyrics')
                          : const SizedBox.shrink(),
                    ),
                    if (widget.actions.length > 2) const Divider(height: 1),
                    tool('tools'),
                  ],
                ),
        );
      },
    );
  }
}

Future<void> _timer(BuildContext context, Player player) => showSongPopup(
  context,
  width: 224,
  child: Builder(
    builder: (popup) {
      void choose(int minutes) {
        Navigator.pop(popup);
        if (minutes < 0) {
          player.afterSong();
        } else {
          player.sleep(minutes);
        }
      }

      return SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 10),
              child: Text(
                '定时停止播放',
                style: Theme.of(popup).textTheme.titleMedium,
              ),
            ),
            for (final minutes in [15, 30, 45, 60])
              SongMenuItem('$minutes 分钟后', run: () => choose(minutes)),
            const Divider(height: 1, indent: 16, endIndent: 16),
            if (player.track != null && player.roomSelect == null)
              SongMenuItem('播完这首歌', run: () => choose(-1)),
            if (player.stopAt != null || player.sleepAfterSong)
              TextButton(
                style: TextButton.styleFrom(
                  foregroundColor: Theme.of(popup).colorScheme.error,
                  overlayColor: Colors.transparent,
                  alignment: Alignment.centerLeft,
                  minimumSize: const Size(48, 48),
                  padding: const EdgeInsets.symmetric(horizontal: 16),
                ),
                onPressed: () => choose(0),
                child: const Text('取消定时'),
              ),
          ],
        ),
      );
    },
  ),
);
