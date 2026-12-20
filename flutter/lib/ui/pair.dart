import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/inbox.dart';
import '../core/lyrics.dart';
import '../core/multi.dart';
import '../core/native.dart';
import 'action_button.dart';
import 'avatar.dart';
import 'chat.dart';
import 'design.dart';
import 'moving_label.dart';
import 'pane_stack.dart';
import 'room_picker.dart';
import 'room_songs.dart';
import 'shelf.dart';
import 'workspace.dart';
import 'iey_ink.dart';

class RoomButton extends StatelessWidget {
  const RoomButton(this.room, this.open, {super.key});
  final MultiSession room;
  final VoidCallback open;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: room,
    builder: (context, _) {
      final c = Theme.of(context).colorScheme;
      if (!room.live) {
        return QuietIconButton(
          tooltip: room.problem ?? '一起听',
          onPressed: open,
          icon: const Icon(Icons.headphones_outlined),
        );
      }
      return Tooltip(
        message: '打开一起听',
        child: TextButton.icon(
          style: TextButton.styleFrom(
            backgroundColor: c.secondaryContainer,
            foregroundColor: c.onSecondaryContainer,
            overlayColor: Colors.transparent,
            minimumSize: const Size(48, 36),
            padding: const EdgeInsets.symmetric(horizontal: 13),
          ),
          onPressed: open,
          icon: const Icon(Icons.headphones_rounded, size: 18),
          label: Badge.count(
            count: room.unread,
            isLabelVisible: room.unread > 0,
            offset: const Offset(14, -5),
            child: Text(
              room.memberCount > 1 ? '${room.memberCount} 人一起听' : '等待好友',
            ),
          ),
        ),
      );
    },
  );
}

enum _Page { pick, members }

enum _Tab { chat, queue, activity }

class RoomPanel extends StatefulWidget {
  const RoomPanel(
    this.room, {
    super.key,
    required this.expanded,
    this.invitation,
  });
  final MultiSession room;
  final bool expanded;
  final String? invitation;
  @override
  State<RoomPanel> createState() => RoomPanelState();
}

class RoomPanelState extends State<RoomPanel> {
  MultiSession get m => widget.room;
  final picker = GlobalKey<RoomPickerState>();
  _Page? _page;
  _Tab _tab = _Tab.chat;
  String? roomId;
  @override
  void initState() {
    super.initState();
    roomId = m.roomId;
    m.addListener(_roomChanged);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      m.setVisible(true);
      if (!m.connected) m.restore();
      _reading();
    });
  }

  void _roomChanged() {
    if (m.roomId == roomId) return;
    roomId = m.roomId;
    _page = null;
    _tab = _Tab.chat;
    _reading();
  }

  void windowVisible(bool value) {
    m.setVisible(value);
    _reading();
  }

  void _reading() =>
      m.setReading(m.live && _tab == _Tab.chat && _page == null && m.visible);
  void _navigate(_Page? target) {
    FocusScope.of(context).unfocus();
    setState(() => _page = target);
    if (target == _Page.members) m.refreshMembers();
    _reading();
  }

  bool back() {
    if (_page == null) return false;
    if (_page == _Page.pick && picker.currentState?.up() == true) return true;
    _navigate(null);
    return true;
  }

  @override
  void dispose() {
    m.removeListener(_roomChanged);
    m.setVisible(false);
    super.dispose();
  }

  Future<void> leave() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('退出一起听？'),
        content: const Text('收起面板可以继续一起听。退出后将离开当前房间。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('退出'),
          ),
        ],
      ),
    );
    if (ok == true && mounted) await m.leave();
  }

  void _select(_Tab value) {
    setState(() => _tab = value);
    _reading();
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: m,
    builder: (context, _) {
      final c = Theme.of(context).colorScheme;
      final main = Column(
        children: [
          if (m.live)
            _Header(
              m,
              members: () => _navigate(_Page.members),
              pick: () => _navigate(_Page.pick),
              leave: leave,
            ),
          if (m.problem case final error?) RoomError(error),
          Expanded(
            child: m.live
                ? _Live(
                    m,
                    _tab,
                    _select,
                    () => _navigate(_Page.pick),
                    expanded: widget.expanded,
                  )
                : m.matching
                ? Center(
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      spacing: 16,
                      children: [
                        const CircularProgressIndicator(),
                        const Text('正在匹配听友'),
                        OutlinedButton(
                          onPressed: m.busy ? null : m.leave,
                          child: const Text('取消匹配'),
                        ),
                      ],
                    ),
                  )
                : _Lobby(
                    m,
                    widget.invitation,
                    key: ValueKey(widget.invitation),
                  ),
          ),
        ],
      );
      return Stack(
        fit: StackFit.expand,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 12),
            child: PaneStack(
              main: main,
              detail: switch (_page) {
                _Page.members => _Members(m, back),
                _Page.pick => RoomPicker(m, back, key: picker),
                null => null,
              },
            ),
          ),
          if (m.busy)
            const Align(
              alignment: Alignment.topCenter,
              child: LinearProgressIndicator(minHeight: 2),
            ),
          if (m.feedback case final feedback?)
            Positioned(
              left: 12,
              right: 12,
              bottom: 12,
              child: IgnorePointer(
                child: Material(
                  color: c.inverseSurface,
                  borderRadius: BorderRadius.circular(14),
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Text(
                      feedback,
                      style: TextStyle(color: c.onInverseSurface),
                    ),
                  ),
                ),
              ),
            ),
        ],
      );
    },
  );
}

class RoomError extends StatelessWidget {
  const RoomError(this.text, {super.key});
  final String text;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 8),
    child: Text(
      text,
      style: Theme.of(context).textTheme.bodySmall
          ?.copyWith(color: Theme.of(context).colorScheme.error),
    ),
  );
}

class _Lobby extends StatefulWidget {
  const _Lobby(this.room, this.invitation, {super.key});
  final MultiSession room;
  final String? invitation;
  @override
  State<_Lobby> createState() => _LobbyState();
}

class _LobbyState extends State<_Lobby> {
  late final input = TextEditingController(text: widget.invitation);
  final focus = FocusNode();
  bool public = false;
  @override
  void dispose() {
    input.dispose();
    focus.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final m = widget.room, online = m.pair.player.track?.id != null;
    final available = !m.busy && online;
    final t = Theme.of(context), c = t.colorScheme;
    Widget row(
      IconData icon,
      String title,
      VoidCallback? tap, {
      bool first = false,
      Widget? trailing,
    }) {
      final color = tap != null
          ? c.onSurface
          : c.onSurface.withValues(alpha: .38);
      return Material(
        clipBehavior: Clip.antiAlias,
        color: c.surfaceContainer,
        borderRadius: BorderRadius.vertical(
          top: Radius.circular(first ? 22 : 4),
          bottom: const Radius.circular(4),
        ),
        child: Row(
          children: [
            Expanded(
              child: IeyInk(
                onTap: tap,
                child: ConstrainedBox(
                  constraints: const BoxConstraints(minHeight: 66),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 14),
                    child: Row(
                      spacing: 12,
                      children: [
                        Icon(icon, color: tap == null ? color : c.primary),
                        Expanded(
                          child: Text(
                            title,
                            style: t.textTheme.titleMedium?.copyWith(
                              color: color,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
            ?trailing,
          ],
        ),
      );
    }

    return ListView(
      padding: const EdgeInsets.symmetric(vertical: 8),
      children: [
        row(
          Icons.groups_rounded,
          '创建多人房间',
          available ? () => m.enter('create', public: public) : null,
          first: true,
          trailing: Semantics(
            label: '允许陌生人匹配加入',
            toggled: public,
            child: IeyInk(
              borderRadius: const BorderRadius.horizontal(
                left: Radius.circular(14),
              ),
              onTap: available ? () => setState(() => public = !public) : null,
              child: Container(
                constraints: const BoxConstraints(minHeight: 56),
                padding: const EdgeInsets.fromLTRB(6, 6, 12, 6),
                child: Row(
                  spacing: 6,
                  children: [
                    Text(
                      '公开',
                      style: t.textTheme.labelMedium?.copyWith(
                        color: c.onSurfaceVariant,
                      ),
                    ),
                    ExcludeFocus(
                      child: IgnorePointer(
                        child: Switch(
                          value: public,
                          onChanged: available
                              ? (v) => setState(() => public = v)
                              : null,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
        const SizedBox(height: 2),
        row(
          Icons.headphones_rounded,
          '创建双人房间',
          m.busy ? null : () => m.enter('pair'),
        ),
        const SizedBox(height: 2),
        row(
          Icons.shuffle_rounded,
          '匹配听友',
          available ? () => m.enter('match') : null,
        ),
        const SizedBox(height: 2),
        ValueListenableBuilder(
          valueListenable: input,
          builder: (_, value, _) {
            final invite = parseInvitation(value.text);
            final invalid = value.text.trim().isNotEmpty && invite == null;
            void join() {
              if (invite == null || m.busy) return;
              focus.unfocus();
              m.enter('join', invitation: invite['link']);
            }

            final shape = BorderRadius.vertical(
              top: const Radius.circular(4),
              bottom: Radius.circular(invalid ? 4 : 22),
            );
            return Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Material(
                  borderRadius: shape,
                  clipBehavior: Clip.antiAlias,
                  color: c.surfaceContainer,
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(minHeight: 66),
                    child: Row(
                      children: [
                        const SizedBox(width: 14),
                        Icon(Icons.link_rounded, color: c.primary),
                        const SizedBox(width: 12),
                        Expanded(
                          child: TextField(
                            controller: input,
                            focusNode: focus,
                            inputFormatters: [
                              LengthLimitingTextInputFormatter(4096),
                            ],
                            textInputAction: TextInputAction.go,
                            onSubmitted: (_) => join(),
                            style: t.textTheme.titleMedium,
                            decoration: const InputDecoration.collapsed(
                              hintText: '粘贴链接加入',
                            ),
                          ),
                        ),
                        if (invite != null)
                          FilledButton(
                            onPressed: m.busy ? null : join,
                            child: const Text('加入'),
                          )
                        else if (value.text.isNotEmpty)
                          QuietIconButton(
                            tooltip: '清空邀请链接',
                            onPressed: input.clear,
                            icon: const Icon(Icons.close_rounded),
                          ),
                        const SizedBox(width: 8),
                      ],
                    ),
                  ),
                ),
                if (invalid) const RoomError('没有识别到网易云一起听邀请链接'),
              ],
            );
          },
        ),
        if (!online)
          Padding(
            padding: const EdgeInsets.all(12),
            child: Text(
              '多人建房和匹配需要先播放一首在线歌曲',
              style: t.textTheme.bodySmall?.copyWith(color: c.onSurfaceVariant),
            ),
          ),
      ],
    );
  }
}

class _Header extends StatelessWidget {
  const _Header(
    this.m, {
    required this.members,
    required this.pick,
    required this.leave,
  });
  final MultiSession m;
  final VoidCallback members, pick, leave;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    return LayoutBuilder(
      builder: (context, box) {
        final tight =
            box.maxWidth < 330 ||
            MediaQuery.textScalerOf(context).scale(14) > 16.8;
        final stack =
            box.maxWidth >= 345 &&
            MediaQuery.textScalerOf(context).scale(14) <= 15.4;
        final people = m.members.isEmpty ? [m.me] : m.members;
        final shown = people.take(stack ? 2 : 1).toList();
        return SizedBox(
          height: 56,
          child: Row(
            children: [
              Expanded(
                child: Semantics(
                  label: '在线成员',
                  button: true,
                  child: IeyInk(
                    onTap: members,
                    borderRadius: BorderRadius.circular(22),
                    child: SizedBox(
                      height: 48,
                      child: Row(
                        spacing: 6,
                        children: [
                          if (!tight)
                            SizedBox(
                              width: 36 + (shown.length - 1) * 24.0,
                              height: 36,
                              child: Stack(
                                children: [
                                  for (final (i, person) in shown.indexed)
                                    Positioned(
                                      left: i * 24.0,
                                      child: AccountAvatar(
                                        person['avatar'] ??
                                            (person['id'] == m.me['id']
                                                ? m.me['avatar']
                                                : null),
                                        size: 36,
                                        border: c.surfaceContainerLow,
                                      ),
                                    ),
                                ],
                              ),
                            ),
                          Flexible(
                            child: MovingLabel(
                              m.memberCount > 1
                                  ? '${m.memberCount} 人一起听'
                                  : '等待好友',
                              style: t.textTheme.titleSmall,
                            ),
                          ),
                          const Icon(Icons.expand_more_rounded, size: 16),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
              if (!m.active)
                QuietIconButton(
                  tooltip: '点歌',
                  onPressed: m.busy ? null : pick,
                  icon: const Icon(Icons.add_rounded),
                )
              else if (m.current case final item?)
                RoomVote(m, item, queue: false),
              if (m.invite case final link?)
                QuietIconButton(
                  tooltip: '复制邀请',
                  onPressed: () async {
                    await Clipboard.setData(ClipboardData(text: link));
                    if (context.mounted) m.notice('已复制邀请链接');
                  },
                  icon: const Icon(Icons.link_rounded),
                ),
              QuietIconButton(
                tooltip: '退出房间',
                onPressed: m.busy ? null : leave,
                icon: const Icon(Icons.logout_rounded),
              ),
            ],
          ),
        );
      },
    );
  }
}

class _Members extends StatelessWidget {
  const _Members(this.m, this.back);
  final MultiSession m;
  final VoidCallback back;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    final missing = m.memberCount - m.members.length;
    return Column(
      children: [
        Row(
          children: [
            QuietIconButton(
              tooltip: '返回一起听',
              onPressed: back,
              icon: const Icon(Icons.arrow_back_rounded),
            ),
            Text('在线成员', style: t.textTheme.titleLarge),
          ],
        ),
        Expanded(
          child: ListView.separated(
            padding: const EdgeInsets.symmetric(vertical: 10),
            itemCount: m.members.length + (missing > 0 ? 1 : 0),
            separatorBuilder: (_, _) => const SizedBox(height: 2),
            itemBuilder: (context, i) {
              if (i == m.members.length) {
                return Padding(
                  padding: const EdgeInsets.all(16),
                  child: Text('还有 $missing 位听友的信息正在同步'),
                );
              }
              final person = m.members[i];
              final mine = person['id'] == m.me['id'];
              final Contact who = (
                id: person['id'],
                name: person['name'],
                avatar: person['avatar'] ?? (mine ? m.me['avatar'] : null),
              );
              return Material(
                color: t.colorScheme.surfaceContainer,
                borderRadius: roomCorners(i, m.members.length),
                clipBehavior: Clip.antiAlias,
                child: IeyInk(
                  onTap: () => openContact(context, who),
                  child: Padding(
                    padding: const EdgeInsets.all(12),
                    child: Row(
                      spacing: 12,
                      children: [
                        PersonIcon(who),
                        Expanded(
                          child: MovingLabel(
                            who.name,
                            style: t.textTheme.titleSmall,
                          ),
                        ),
                        if (mine) Text('我', style: t.textTheme.labelMedium),
                        const Icon(Icons.chevron_right_rounded, size: 18),
                      ],
                    ),
                  ),
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}

class _Live extends StatelessWidget {
  const _Live(
    this.m,
    this.tab,
    this.select,
    this.pick, {
    required this.expanded,
  });
  final MultiSession m;
  final _Tab tab;
  final ValueChanged<_Tab> select;
  final VoidCallback pick;
  final bool expanded;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final queue = m.active && tab == _Tab.queue;
    final activity = m.active && tab == _Tab.activity;
    return Column(
      children: [
        Expanded(
          child: LayoutBuilder(
            builder: (context, box) => Column(
              children: [
                if (!expanded && box.maxHeight > 310 && w.player.track != null)
                  _PlaybackBar(m),
                if (m.active)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 8),
                    child: Row(
                      spacing: 10,
                      children: [
                        Expanded(
                          child: ConnectedChoices(
                            choices: {
                              _Tab.chat: m.unread > 0 ? '聊天 ${m.unread}' : '聊天',
                              _Tab.queue: m.waiting.isNotEmpty
                                  ? '队列 ${m.waiting.length}'
                                  : '队列',
                              _Tab.activity: '动态',
                            },
                            selected: tab,
                            onSelect: select,
                          ),
                        ),
                        ActionButton(
                          fill: Theme.of(context).colorScheme.primaryContainer,
                          ink: Theme.of(context).colorScheme.onPrimaryContainer,
                          onPressed: pick,
                          tooltip: '点歌',
                          icon: const Icon(Icons.add_rounded),
                        ),
                      ],
                    ),
                  ),
                Expanded(child: queue ? RoomSongs(m) : _Chat(m, activity)),
              ],
            ),
          ),
        ),
        if (m.active && !queue && !activity)
          Composer(
            value: m.draft,
            change: (v) => m.draft = v,
            busy: m.busy || m.chat == null,
            limit: 100,
            send: () => m.post(m.draft.trim()),
          ),
      ],
    );
  }
}

class _Chat extends StatefulWidget {
  const _Chat(this.room, this.activity);
  final MultiSession room;
  final bool activity;
  @override
  State<_Chat> createState() => _ChatState();
}

class _ChatState extends State<_Chat> {
  List<Json>? last;
  final chat = <Letter>[], events = <Letter>[];
  void update() {
    final rows = widget.room.messages;
    if (identical(rows, last)) return;
    last = rows;
    chat.clear();
    events.clear();
    for (final raw in rows) {
      final author = raw['sender'];
      final Contact? sender = author == null
          ? null
          : (
              id: author['id'],
              name: author['name'] ?? '听友',
              avatar: author['avatar'],
            );
      final item = Letter(
        sender: sender,
        time: raw['time'],
        text: raw['text'],
        id: raw['key'],
        attachment: raw,
        song: raw['song'],
      );
      if (item.song == null && sender != null) {
        chat.add(item);
      } else {
        events.add(item);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final m = widget.room, activity = widget.activity;
    final w = Workspace.of(context);
    final peer = m.active
        ? null
        : m.members.where((u) => u['id'] != m.me['id']).firstOrNull;
    final t = Theme.of(context);
    update();
    final items = activity ? events : chat;
    final older = m.cursor == null || m.loadingMore
        ? null
        : () => m.history(older: true);
    if (items.isEmpty) {
      return Center(
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            spacing: 10,
            children: [
              Icon(
                activity
                    ? Icons.history_rounded
                    : Icons.chat_bubble_outline_rounded,
                size: 32,
                color: t.colorScheme.onSurfaceVariant,
              ),
              Text(
                m.chatError ??
                    (activity
                        ? '暂无房间动态'
                        : peer != null
                        ? '此设备可通过私信与听友聊天'
                        : m.memberCount == 1
                        ? '邀请好友一起听歌吧'
                        : '聊聊正在听的歌吧'),
                style: t.textTheme.bodyMedium,
              ),
              if (peer != null)
                FilledButton.tonal(
                  onPressed: () => w.go('inbox', peer['name'], {
                    'peer': peer['id'],
                    'avatar': peer['avatar'],
                  }),
                  child: Text(
                    '给${peer['name']}发私信',
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              if (older != null)
                TextButton(onPressed: older, child: const Text('加载更早消息')),
            ],
          ),
        ),
      );
    }
    return Column(
      children: [
        if (m.chatError case final error?)
          Text(error, style: t.textTheme.bodySmall),
        Expanded(
          child: ChatList(
            List.unmodifiable(items),
            key: ValueKey(activity),
            storage: (m.room, activity),
            older: older,
            activity: (_, item) => RoomActivity(item),
          ),
        ),
      ],
    );
  }
}

class _PlaybackBar extends StatelessWidget {
  const _PlaybackBar(this.m);
  final MultiSession m;
  @override
  Widget build(BuildContext context) {
    final p = m.pair.player, song = p.track!;
    final t = Theme.of(context), c = t.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: Material(
        color: c.surfaceContainerHigh,
        borderRadius: BorderRadius.circular(22),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(10, 10, 4, 10),
          child: Row(
            children: [
              Artwork(song.cover, size: 52, radius: 14),
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 10),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      MovingLabel(song.title, style: t.textTheme.titleSmall),
                      MovingLabel(
                        song.artist,
                        style: t.textTheme.bodySmall?.copyWith(
                          color: c.onSurfaceVariant,
                        ),
                      ),
                      FutureBuilder(
                        future: p.lyrics.load(song),
                        builder: (_, snapshot) {
                          final lines = snapshot.data;
                          if (lines == null || lines.isEmpty) {
                            return const SizedBox.shrink();
                          }
                          return ValueListenableBuilder(
                            valueListenable: p.clock,
                            builder: (_, time, _) {
                              final i = lyricIndex(lines, time.position);
                              return Text(
                                i < 0 ? '' : lines[i]['text'] ?? '',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: t.textTheme.bodySmall?.copyWith(
                                  color: c.primary,
                                ),
                              );
                            },
                          );
                        },
                      ),
                    ],
                  ),
                ),
              ),
              ActionButton(
                fill: c.primaryContainer,
                ink: c.onPrimaryContainer,
                onPressed: p.toggle,
                tooltip: p.playing ? '暂停' : '播放',
                icon: Icon(
                  p.playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
                ),
              ),
              if (!m.active || m.current != null)
                QuietIconButton(
                  onPressed: () => p.step(1),
                  tooltip: m.active ? '请求切歌' : '下一首',
                  icon: const Icon(Icons.skip_next_rounded),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
