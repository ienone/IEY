import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/catalog.dart';
import '../core/account.dart';
import '../core/native.dart';
import 'avatar.dart';
import 'cloud_tools.dart';
import 'design.dart';
import 'login.dart';
import 'manager.dart';
import 'moving_label.dart';
import 'playback_options.dart';
import 'quality_menu.dart';
import 'search.dart';
import 'song_popup.dart';
import 'workspace.dart';

const radioModes = {
  'default': '默认',
  'FAMILIAR': '熟悉',
  'EXPLORE': '探索',
  'EXERCISE': '运动',
  'FOCUS': '专注',
  'NIGHT_EMO': '深夜',
};

class SongMenuKeys extends StatelessWidget {
  const SongMenuKeys({super.key, required this.open, required this.child});
  final VoidCallback open;
  final Widget child;

  @override
  Widget build(BuildContext context) => CallbackShortcuts(
    bindings: {
      const SingleActivator(LogicalKeyboardKey.f10, shift: true): open,
      const SingleActivator(LogicalKeyboardKey.contextMenu): open,
    },
    child: child,
  );
}

class SongMenuRegion extends StatelessWidget {
  const SongMenuRegion({
    super.key,
    required this.song,
    this.focusNode,
    required this.onTap,
    required this.child,
  });
  final Track song;
  final FocusNode? focusNode;
  final VoidCallback onTap;
  final Widget child;
  @override
  Widget build(BuildContext context) {
    void open([Offset? at]) => SongActions(song: song).show(context, at: at);
    return SongMenuKeys(
      open: open,
      child: InkWell(
        focusNode: focusNode,
        onTap: onTap,
        onSecondaryTapUp: (e) => open(e.globalPosition),
        onLongPress: open,
        child: child,
      ),
    );
  }
}

enum SongMenuOrigin { list, radio, dock, narrowDock }

class SongActions extends StatefulWidget {
  const SongActions({
    super.key,
    required this.song,
    this.refresh,
    this.origin = SongMenuOrigin.list,
    this.queueActions,
    this.child,
    this.onOpen,
  });
  final Track song;
  final SongMenuOrigin origin;
  final Widget? child;
  final Map<String, VoidCallback>? queueActions;
  final VoidCallback? refresh;
  final ValueChanged<bool>? onOpen;
  Future<void> show(BuildContext source, {Offset? at, bool sound = false}) =>
      showSongPopup(
        source,
        at: at,
        child: _Menu(
          source: source,
          actions: this,
          workspace: Workspace.of(source),
          sound: sound,
          reduced: MediaQuery.disableAnimationsOf(source),
        ),
      );
  @override
  State<SongActions> createState() => SongActionState();
}

class SongActionState extends State<SongActions> {
  bool visible = false;
  Future<void> open([Offset? at]) async {
    if (visible) return;
    setState(() => visible = true);
    widget.onOpen?.call(true);
    try {
      await widget.show(context, at: at);
    } finally {
      if (mounted) {
        setState(() => visible = false);
        widget.onOpen?.call(false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final child = widget.child;
    return child != null
        ? InkWell(onTap: open, child: child)
        : IconButton(
            tooltip: '${widget.song.title}的更多操作',
            onPressed: open,
            icon: const Icon(Icons.more_horiz_rounded),
            iconSize: MediaQuery.textScalerOf(context).scale(16) > 20 ? 26 : 20,
            style: IconButton.styleFrom(
              fixedSize: const Size.square(48),
              foregroundColor: visible
                  ? colors.onSecondaryContainer
                  : colors.onSurfaceVariant,
              backgroundColor: visible
                  ? colors.secondaryContainer
                  : Colors.transparent,
            ),
          );
  }
}

enum _Page { actions, quality, artists, tuning }

class _Menu extends StatefulWidget {
  const _Menu({
    required this.source,
    required this.workspace,
    required this.actions,
    required this.sound,
    required this.reduced,
  });
  final BuildContext source;
  final Workspace workspace;
  final SongActions actions;
  final bool sound, reduced;
  @override
  State<_Menu> createState() => _MenuState();
}

class _MenuState extends State<_Menu> {
  late _Page page = widget.sound ? _Page.quality : _Page.actions;
  late final Workspace w = widget.workspace;
  late final SongActions action = widget.actions;
  Track get song => action.song;
  late final BuildContext source = widget.source;
  bool get current => song.id != null
      ? w.player.track?.id == song.id
      : w.player.track?.path == song.path;
  late final comments = library('comment_count', {'id': song.id});
  Set<String>? levels;
  bool waiting = false;

  @override
  void initState() {
    super.initState();
    final id = song.id;
    if (id == null) {
      levels = const {};
    } else {
      w.session.qualitiesFor(id).then((value) {
        if (!mounted) return;
        setState(() {
          levels = value ?? qualities.keys.toSet();
          if (waiting) page = _Page.quality;
          waiting = false;
        });
      });
    }
  }

  void back() => setState(() {
    page = _Page.actions;
    waiting = false;
  });

  void finish(VoidCallback run) {
    Navigator.of(context).pop();
    if (source.mounted) run();
  }

  Widget item(
    String text,
    IconData icon,
    VoidCallback? run, {
    Widget? trailing,
    bool close = true,
    Widget? leading,
  }) {
    return SongMenuItem(
      text,
      leading: leading ?? Icon(icon, size: 22),
      trailing: trailing,
      run: run == null
          ? null
          : close
          ? () => finish(run)
          : run,
    );
  }

  Widget get heading {
    final compact = MediaQuery.sizeOf(context).width < 600;
    final theme = Theme.of(context);
    return Padding(
      padding: EdgeInsets.fromLTRB(compact ? 12 : 16, compact ? 0 : 6, 12, 12),
      child: Row(
        spacing: 10,
        children: [
          Artwork(song.cover, size: compact ? 48 : 36, radius: 7),
          Expanded(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                MovingLabel(
                  song.title,
                  maxLines: 2,
                  style: compact
                      ? theme.textTheme.titleMedium
                      : theme.textTheme.titleSmall,
                ),
                MovingLabel(
                  song.artist,
                  hoverOnly: true,
                  style: theme.textTheme.bodySmall?.copyWith(
                    color: theme.colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget count(Future<dynamic> value) => FutureBuilder(
    future: value,
    builder: (context, snap) {
      final number = snap.data;
      return number is int
          ? Text(compactCount(number))
          : const SizedBox.shrink();
    },
  );

  Widget get divider => const Divider(height: 1);

  @override
  Widget build(BuildContext context) {
    final p = w.player;
    final source = widget.source;
    return ListenableBuilder(
      listenable: Listenable.merge([p, w.session, p.radio]),
      builder: (context, _) {
        final root = page == _Page.actions || widget.sound;
        return SongMenuPages(
          page: page,
          back: root ? null : back,
          reduced: widget.reduced,
          child: page == _Page.quality
              ? QualityMenu(
                  song: song,
                  player: p,
                  levels: levels,
                  current: current,
                  back: widget.sound ? () => Navigator.of(context).pop() : back,
                  standalone: widget.sound,
                )
              : Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    heading,
                    if (MediaQuery.sizeOf(context).width >= 600) divider,
                    if (!root)
                      item(
                        '返回歌曲操作',
                        Icons.arrow_back_rounded,
                        back,
                        close: false,
                      ),
                    if (page == _Page.artists)
                      for (final ref in song.artists)
                        item(
                          ref['name'],
                          Icons.person_rounded,
                          () => w.go('artist', ref['name'], {'id': ref['id']}),
                          leading: FutureBuilder(
                            future: w.session.music.portrait(ref['id']),
                            builder: (_, snap) => AccountAvatar(
                              snap.data,
                              size: 32,
                              name: ref['name'],
                            ),
                          ),
                        ),
                    if (page == _Page.tuning)
                      for (final station in radioModes.entries)
                        SongMenuItem(
                          station.value,
                          trailing: station.key == p.radio.mode
                              ? const Icon(Icons.check_rounded)
                              : null,
                          run: () => finish(() async {
                            await p.radio.prepare(station: station.key);
                            if (source.mounted && p.radio.error != null) {
                              message(source, p.radio.error!);
                            }
                          }),
                        ),
                    if (root) ...entries(),
                  ],
                ),
        );
      },
    );
  }

  List<Widget> entries() {
    final source = widget.source;
    final s = w.session, p = w.player;
    final origin = action.origin;
    final lists = w.page.kind == 'playlist'
        ? s.lists.where((el) => el['id'] == w.page.args['id']).firstOrNull ??
              w.page.args['item'] as Json?
        : null;
    final mine =
        origin == SongMenuOrigin.list &&
        lists != null &&
        s.id != null &&
        lists['owner'] == s.id &&
        lists['favorites'] != true;
    final id = song.id;
    final liked = s.liked.contains(id);
    final playback =
        origin == SongMenuOrigin.dock || origin == SongMenuOrigin.narrowDock;
    final room = p.roomSelect;
    final radio = p.radio;
    final inDaily = w.daily?.current?.songs.any((row) => row.id == id) == true;
    final queue = action.queueActions;
    bool same(Track t) => id != null ? id == t.id : song.path == t.path;
    bool queued() {
      for (var i = 0; i < p.order.pendingCount; i++) {
        if (same(p.queue[p.order.pendingSlot(i)])) return true;
      }
      return false;
    }

    final inQueue = !playback && queue == null && room == null && queued();
    final from = p.source;

    Future<void> add() async {
      if (s.id == null) {
        login(source, s);
        return;
      }
      final selected = await choosePlaylist(source, s, title: '收藏到歌单');
      if (selected == null || !source.mounted) return;
      await perform(source, () async {
        final present = await s.change('add', {'id': selected, 'song': id});
        if (source.mounted) {
          message(source, present == true ? '这首歌已在歌单中' : '已添加到歌单');
        }
        if (lists?['id'] == selected) action.refresh?.call();
        await s.refresh();
      });
    }

    void advance(bool discard) {
      if (s.id == null && discard) {
        login(source, s);
        return;
      }
      perform(source, () => radio.advance(s, discard: discard));
    }

    return [
      if (origin == SongMenuOrigin.radio) ...[
        if (s.id != null)
          item(
            '调频',
            Icons.radio_rounded,
            radio.loading ? null : () => setState(() => page = _Page.tuning),
            trailing: Text(radioModes[radio.mode] ?? ''),
            close: false,
          ),
        item(
          '下一首 FM',
          Icons.skip_next_rounded,
          radio.loading ? null : () => advance(false),
        ),
        item(
          '丢弃这首歌',
          Icons.delete_outline_rounded,
          radio.loading ? null : () => advance(true),
        ),
        divider,
      ] else if (playback) ...[
        if (origin == SongMenuOrigin.narrowDock) ...[
          item(
            '上一首',
            Icons.skip_previous_rounded,
            room != null ? null : () => p.step(-1),
          ),
          item('待播队列', Icons.queue_music_rounded, w.queue),
        ],
        if (from != null && from.kind != 'fm' && current)
          item(
            '返回${from.title}',
            Icons.arrow_back_rounded,
            () => w.visit(
              Destination.source(from, song, p.order.position(p.index)),
            ),
          ),
      ] else if (queue != null) ...[
        for (final entry in queue.entries)
          item(entry.key, switch (entry.key) {
            '下一首播放' => Icons.playlist_play_rounded,
            '上移一位' => Icons.arrow_upward_rounded,
            '下移一位' => Icons.arrow_downward_rounded,
            '移到队尾' => Icons.vertical_align_bottom_rounded,
            _ => Icons.playlist_remove_rounded,
          }, entry.value),
      ] else if (room == null) ...[
        item(
          '下一首播放',
          Icons.playlist_play_rounded,
          current
              ? null
              : () {
                  if (p.enqueue(song, next: true)) {
                    message(source, '下一首播放《${song.title}》');
                  }
                },
        ),
        item(
          inQueue ? '已在播放队列' : '添加到播放队列',
          Icons.queue_music_rounded,
          inQueue
              ? null
              : () {
                  if (p.enqueue(song)) message(source, '已加入队列');
                },
        ),
      ],
      if (room != null && id != null)
        item('加入房间队列', Icons.headphones_rounded, () => room(song)),
      if (id != null || current)
        item(
          current ? '音质' : '首选音质',
          Icons.graphic_eq_rounded,
          () => setState(() {
            if (levels == null) {
              waiting = true;
            } else {
              page = _Page.quality;
            }
          }),
          close: false,
          trailing: waiting
              ? const SizedBox.square(
                  dimension: 18,
                  child: CircularProgressIndicator(strokeWidth: 2),
                )
              : Text(
                  qualities[current ? p.format['quality'] : p.quality] ?? '',
                ),
        ),
      if (song.path != null && w.local.any(same))
        item('从本地音乐移除', Icons.close_rounded, () async {
          if (await confirm(
                source,
                '从本地音乐移除？',
                '《${song.title}》将从 IEY 曲库移除，设备上的原文件会保留。',
              ) &&
              source.mounted) {
            w.forget(song);
          }
        }),
      if (id != null) ...[
        divider,
        item(
          liked ? '取消喜欢' : '喜欢这首歌',
          liked ? Icons.favorite_rounded : Icons.favorite_outline_rounded,
          s.syncing && !s.likesReady
              ? null
              : () {
                  if (s.id == null) {
                    login(source, s);
                  } else {
                    perform(source, () => s.toggle(song));
                  }
                },
          trailing: count(s.hearts(id)),
        ),
        item('收藏到歌单', Icons.bookmark_border_rounded, add),
        item(
          '相似歌曲',
          Icons.explore_outlined,
          () => w.go('similar', '相似歌曲', {'id': id}),
        ),
        if (s.id != null && inDaily)
          item('日推减少此类推荐', Icons.not_interested_rounded, () async {
            if (!await confirm(source, '减少此类推荐？', song.title) ||
                !source.mounted) {
              return;
            }
            await perform(source, () async {
              await s.change('dislike', {
                'id': id,
                'seconds': current ? p.clock.value.position ~/ 1000 : 0,
              });
              if (source.mounted) w.dismissSong(song);
            });
          }),
        item(
          '歌曲评论',
          Icons.chat_bubble_outline_rounded,
          () => w.go('comments', song.title, {'id': id, 'song': song}),
          trailing: count(comments),
        ),
        item(
          '复制歌曲链接',
          Icons.content_copy_rounded,
          () => copyLink(source, 'song', id),
        ),
      ],
      item(
        '歌曲详情',
        Icons.info_outline_rounded,
        () => w.go('details', song.title, {'song': song}),
      ),
      if (song.artists.isNotEmpty)
        item('查看歌手', Icons.person_outline_rounded, () {
          if (song.artists.length == 1) {
            final artist = song.artists.single;
            finish(() => w.go('artist', artist['name'], {'id': artist['id']}));
          } else {
            setState(() => page = _Page.artists);
          }
        }, close: false),
      if (song.albumId != null)
        item(
          '查看专辑',
          Icons.album_outlined,
          () => w.go('album', song.album, {
            'id': song.albumId,
            'item': {
              'id': song.albumId,
              'title': song.album,
              'cover': song.cover,
              'by': song.artist,
            },
          }),
        ),
      if (mine || playback && room == null || id != null) divider,
      if (id != null) ...[
        item(
          '收录歌单',
          Icons.library_music_outlined,
          () => w.go('context', '收录歌单', {'id': id}),
        ),
        item(
          '制作人员',
          Icons.groups_outlined,
          () => w.go('info', '制作人员', {'id': id}),
        ),
        if (!playback && w.page.kind == 'cloud') ...[
          item(
            '纠正匹配',
            Icons.edit_outlined,
            () => manageCloud(source, song: song, refresh: action.refresh),
          ),
          item(
            '从云盘删除',
            Icons.cloud_off_outlined,
            () => manageCloud(
              source,
              song: song,
              deleting: true,
              refresh: action.refresh,
            ),
          ),
        ],
        if (mine)
          item('从歌单移除', Icons.playlist_remove_rounded, () async {
            if (!await confirm(source, '从歌单移除？', song.title) ||
                !source.mounted) {
              return;
            }
            await perform(source, () async {
              await s.change('remove', {'id': lists['id'], 'song': id});
              action.refresh?.call();
              await s.refresh();
            });
          }),
      ],
      if (playback && room == null) ...[
        item(
          '播放模式',
          Icons.repeat_rounded,
          p.cycle,
          trailing: Text(const ['列表循环', '单曲循环', '随机播放', '顺序播放'][p.mode]),
        ),
        if (p.source?.kind != 'fm')
          item('移出队列', Icons.playlist_remove_rounded, p.removeCurrent),
      ],
    ];
  }
}

class SongMenuItem extends StatelessWidget {
  const SongMenuItem(
    this.label, {
    super.key,
    required this.run,
    this.leading,
    this.trailing,
  });
  final String label;
  final Widget? leading, trailing;
  final VoidCallback? run;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final ink = run == null ? c.onSurface.withValues(alpha: .38) : c.onSurface;
    return Semantics(
      button: true,
      enabled: run != null,
      child: InkWell(
        onTap: run,
        child: Container(
          constraints: const BoxConstraints(minHeight: 48),
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
          child: Row(
            spacing: 12,
            children: [
              if (leading != null)
                IconTheme.merge(
                  data: IconThemeData(
                    color: run == null ? ink : c.onSurfaceVariant,
                  ),
                  child: leading!,
                ),
              Expanded(
                child: MovingLabel(
                  label,
                  style: t.textTheme.bodyLarge?.copyWith(color: ink),
                  hoverOnly: true,
                ),
              ),
              if (trailing != null)
                DefaultTextStyle.merge(
                  style: t.textTheme.labelLarge?.copyWith(
                    color: c.onSurfaceVariant,
                  ),
                  child: trailing!,
                ),
            ],
          ),
        ),
      ),
    );
  }
}
