import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/multi.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import 'workspace.dart';

Future<void> showPair(
  BuildContext context,
  MultiSession multi,
  ValueChanged<Destination> visit, {
  String? invitation,
}) async {
  final target = await showDialog<Destination>(
    context: context,
    builder: (_) => _RoomDialog(multi, invitation),
  );
  if (context.mounted && target != null) visit(target);
}

class _RoomDialog extends StatefulWidget {
  const _RoomDialog(this.multi, this.invitation);
  final MultiSession multi;
  final String? invitation;
  @override
  State<_RoomDialog> createState() => _RoomState();
}

class _RoomState extends State<_RoomDialog> {
  MultiSession get m => widget.multi;
  late final invitation = TextEditingController(text: widget.invitation);
  late final text = TextEditingController(text: m.draft);
  final search = TextEditingController();
  Future<List<Track>>? results;
  int tab = 0;
  bool copied = false;
  @override
  void initState() {
    super.initState();
    m.visible = m.reading = true;
    m.unread = 0;
    if (m.connected) unawaited(m.refresh());
  }

  @override
  void dispose() {
    m.visible = m.reading = false;
    invitation.dispose();
    text.dispose();
    search.dispose();
    super.dispose();
  }

  void selectTab(int index) {
    setState(() => tab = index);
    m.reading = index == 0 && m.active;
    if (m.reading) {
      m.unread = 0;
      m.history();
    }
    if (index == 1 || index == 2 || index == 3) m.refresh();
  }

  Widget lobby(bool busy) => ListView(
    children: [
      Wrap(
        spacing: 8,
        runSpacing: 8,
        children: [
          FilledButton.icon(
            onPressed: busy
                ? null
                : () async {
                    await m.pair.connect(null);
                    if (mounted && m.pair.link != null) {
                      m.error = null;
                      m.refresh();
                    }
                  },
            icon: const Icon(Icons.headphones_rounded),
            label: const Text('创建或恢复双人房间'),
          ),
          OutlinedButton(
            onPressed: busy ? null : () => m.enter('status'),
            child: const Text('恢复多人房间'),
          ),
        ],
      ),
      const SizedBox(height: 18),
      TextField(
        controller: invitation,
        decoration: const InputDecoration(labelText: '粘贴双人或多人邀请链接'),
        onSubmitted: busy
            ? null
            : (q) {
                if (q.trim().isNotEmpty) m.enter('join', invitation: q.trim());
              },
      ),
      Align(
        alignment: Alignment.centerRight,
        child: ValueListenableBuilder(
          valueListenable: invitation,
          builder: (_, v, _) => FilledButton.tonal(
            onPressed: busy || v.text.trim().isEmpty
                ? null
                : () => m.enter('join', invitation: v.text.trim()),
            child: const Text('加入房间'),
          ),
        ),
      ),
      const SizedBox(height: 16),
      Text('多人一起听', style: Theme.of(context).textTheme.titleMedium),
      const SizedBox(height: 10),
      Wrap(
        spacing: 8,
        runSpacing: 8,
        children: [
          for (final public in [false, true])
            FilledButton.tonal(
              onPressed: busy ? null : () => m.enter('create', public: public),
              child: Text(public ? '创建公开房间' : '创建私密房间'),
            ),
          OutlinedButton(
            onPressed: busy ? null : () => m.enter('match'),
            child: const Text('匹配听友'),
          ),
        ],
      ),
    ],
  );

  Widget roster() => ListView(
    children: [
      for (final user in m.members)
        ListTile(
          title: Text(user['name']),
          leading: const Icon(Icons.person_rounded),
          trailing: user['id'] == m.pair.session.id
              ? const Text('我')
              : TextButton(
                  onPressed: () => Navigator.pop(
                    context,
                    Destination('inbox', user['name'], {
                      'kind': 'history',
                      'peer': user['id'],
                      'cursor': 0,
                    }),
                  ),
                  child: const Text('私信'),
                ),
        ),
      if (m.members.isEmpty) const ListTile(title: Text('等待听友加入')),
      if (!m.active) const Text('双人房间同步在线队列和播放进度，可通过私信聊天。'),
    ],
  );

  Widget entry(Json t, {bool current = false, bool played = false}) {
    final pending = m.pending.contains('${t["entry"]}:${t["id"]}');
    final voted = t[current ? 'liked' : 'voted'] == true;
    return ListTile(
      title: Text(t['title'], maxLines: 1, overflow: TextOverflow.ellipsis),
      subtitle: Text(
        [t['artist'], if (t['by'] != null) t['by']].join('  '),
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
      ),
      trailing: played
          ? IconButton(
              tooltip: '再次点歌',
              onPressed: pending
                  ? null
                  : () => m.operate(1, {'id': t['id'], 'entry': '0'}),
              icon: const Icon(Icons.add_rounded),
            )
          : Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextButton.icon(
                  onPressed: voted || pending
                      ? null
                      : () => m.operate(current ? 3 : 2, t),
                  icon: Icon(
                    current
                        ? Icons.favorite_rounded
                        : Icons.arrow_upward_rounded,
                  ),
                  label: Text('${t[current ? "likes" : "up"]}'),
                ),
                if (!current &&
                    (t['mine'] == true || t['author'] == m.pair.session.id))
                  IconButton(
                    tooltip: '撤回点歌',
                    onPressed: pending ? null : () => m.operate(7, t),
                    icon: const Icon(Icons.close_rounded),
                  ),
              ],
            ),
    );
  }

  Widget picker() => Column(
    children: [
      TextField(
        controller: search,
        decoration: const InputDecoration(labelText: '搜索点歌，留空查看喜欢的音乐'),
        onSubmitted: (q) => setState(
          () => results = q.trim().isEmpty
              ? null
              : Catalog().songs(query: q.trim()),
        ),
      ),
      Expanded(
        child: FutureBuilder(
          future: results,
          builder: (_, snap) {
            if (snap.connectionState == ConnectionState.waiting) {
              return const Center(child: CircularProgressIndicator());
            }
            if (snap.hasError) return const Center(child: Text('搜索失败，请重试'));
            final rows = results == null
                ? m.pair.session.favorites
                : snap.data ?? [];
            return ListView.builder(
              itemCount: rows.length,
              itemBuilder: (_, i) {
                final t = rows[i];
                final added = m.waiting.any((w) => w['id'] == t.id);
                return ListTile(
                  title: Text(t.title),
                  subtitle: Text(t.artist),
                  trailing: IconButton(
                    tooltip: added ? '已点' : '点歌',
                    onPressed: added || m.pending.contains('0:${t.id}')
                        ? null
                        : () => m.operate(1, {'entry': '0', 'id': t.id}),
                    icon: Icon(added ? Icons.check : Icons.add),
                  ),
                );
              },
            );
          },
        ),
      ),
    ],
  );
  Widget chat() => Column(
    children: [
      if (m.chatError != null) Text(m.chatError!),
      Expanded(
        child: ListView.builder(
          reverse: true,
          itemCount: m.messages.length + 1,
          itemBuilder: (context, i) {
            if (i == m.messages.length) {
              return m.cursor == null
                  ? const SizedBox()
                  : TextButton(
                      onPressed: () => m.history(older: true),
                      child: const Text('加载更早的消息'),
                    );
            }
            final row = m.messages[m.messages.length - 1 - i];
            return ListTile(
              title: Text(row['sender']?['name'] ?? '房间消息'),
              subtitle: SelectableText(row['text']),
              trailing: row['song'] == null
                  ? null
                  : IconButton(
                      tooltip: '点这首歌',
                      onPressed: () =>
                          m.operate(1, {'id': row['song'], 'entry': '0'}),
                      icon: const Icon(Icons.add_rounded),
                    ),
            );
          },
        ),
      ),
      Row(
        children: [
          Expanded(
            child: TextField(
              controller: text,
              decoration: const InputDecoration(hintText: '发送房间消息'),
              maxLength: 100,
              onChanged: (v) => m.draft = v,
              onSubmitted: (_) => sendMessage(),
            ),
          ),
          IconButton.filled(
            tooltip: '发送',
            onPressed: m.busy || m.chat == null ? null : sendMessage,
            icon: const Icon(Icons.send_rounded),
          ),
        ],
      ),
    ],
  );
  Future<void> sendMessage() async {
    if (m.busy || m.chat == null || text.text.trim().isEmpty) return;
    await m.post(text.text.trim());
    if (mounted && m.draft.isEmpty) text.clear();
  }

  Widget room() => Column(
    children: [
      if (m.current case final t?) entry(t, current: true),
      SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: Row(
          children: [
            for (final (i, name) in ['聊天', '待播', '已播', '听友', '点歌'].indexed)
              ChoiceChip(
                selected: tab == i,
                showCheckmark: false,
                onSelected: (_) => selectTab(i),
                label: Text(name),
              ),
          ],
        ),
      ),
      Expanded(
        child: switch (tab) {
          0 => chat(),
          3 => roster(),
          4 => picker(),
          _ => ListView(
            children: [
              for (final e in tab == 1 ? m.waiting : m.played)
                entry(e, played: tab == 2),
              if ((tab == 1 ? m.waiting : m.played).isEmpty)
                const ListTile(title: Text('暂无歌曲')),
            ],
          ),
        },
      ),
    ],
  );
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: Listenable.merge([m, m.pair]),
    builder: (context, _) {
      final link = m.link ?? m.pair.link;
      final busy = m.busy || m.pair.busy;
      final error = m.error ?? m.pair.error;
      return Dialog(
        insetPadding: const EdgeInsets.all(18),
        child: SizedBox(
          width: 560,
          height: m.active ? 610 : 460,
          child: Padding(
            padding: const EdgeInsets.all(20),
            child: Column(
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        m.active ? '多人一起听' : '一起听',
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                    ),
                    if (link != null)
                      TextButton.icon(
                        icon: const Icon(Icons.copy_rounded),
                        label: Text(copied ? '已复制' : '复制邀请链接'),
                        onPressed: () async {
                          await Clipboard.setData(ClipboardData(text: link));
                          if (mounted) setState(() => copied = true);
                        },
                      ),
                    IconButton(
                      tooltip: '关闭',
                      onPressed: () => Navigator.pop(context),
                      icon: const Icon(Icons.close_rounded),
                    ),
                  ],
                ),
                if (busy) const LinearProgressIndicator(),
                if (error != null)
                  Text(
                    error,
                    style: TextStyle(
                      color: Theme.of(context).colorScheme.error,
                    ),
                    maxLines: 2,
                  ),
                const SizedBox(height: 8),
                Expanded(
                  child: m.matching
                      ? const Center(child: Text('正在匹配听友…'))
                      : m.active
                      ? room()
                      : link == null
                      ? lobby(busy)
                      : roster(),
                ),
                if (m.connected)
                  Row(
                    mainAxisAlignment: MainAxisAlignment.end,
                    children: [
                      if (m.active)
                        TextButton(
                          onPressed: m.pair.player.toggle,
                          child: Text(m.paused ? '恢复同步' : '本地暂停'),
                        ),
                      TextButton(
                        onPressed: busy
                            ? null
                            : () async {
                                if (!m.matching &&
                                    !await confirm(
                                      context,
                                      '退出一起听？',
                                      '将停止与房间同步播放。',
                                    )) {
                                  return;
                                }
                                if (!mounted) return;
                                if (m.pair.link != null) {
                                  await m.pair.leave();
                                  if (m.pair.link == null) m.reset();
                                } else {
                                  await m.leave();
                                }
                                if (mounted) {
                                  setState(() {
                                    tab = 0;
                                    copied = false;
                                    text.clear();
                                  });
                                }
                              },
                        child: Text(m.matching ? '取消匹配' : '退出房间'),
                      ),
                    ],
                  ),
              ],
            ),
          ),
        ),
      );
    },
  );
}
