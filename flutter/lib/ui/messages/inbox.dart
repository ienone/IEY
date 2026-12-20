import 'package:material_ui/material_ui.dart';

import '../../core/daily.dart';
import '../../core/inbox.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';
import '../design/moving_label.dart';
import '../design/row_swipe.dart';
import '../design/shelf.dart';
import '../design/theme.dart' show listeningInset;
import '../shell/pane_stack.dart';
import 'chat.dart';
import 'emoticons.dart';

class InboxHeader extends StatelessWidget {
  const InboxHeader(this.mail, {super.key});
  final Mailbox mail;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: mail,
    builder: (context, _) {
      final peer = mail.peer;
      final style = Theme.of(context).textTheme.titleMedium;
      if (peer == null) {
        return Padding(
          padding: const EdgeInsets.only(left: listeningInset - 4),
          child: Text('消息', style: style),
        );
      }
      return Row(
        children: [
          QuietIconButton(
            tooltip: '返回消息列表',
            onPressed: mail.back,
            icon: const Icon(Glyph.back),
          ),
          Expanded(
            child: Semantics(
              label: '查看个人主页',
              button: true,
              child: IeyInk(
                borderRadius: BorderRadius.circular(24),
                onTap: () => openContact(context, peer),
                child: SizedBox(
                  height: 48,
                  child: Row(
                    spacing: 12,
                    children: [
                      AccountAvatar(peer.avatar, size: 40),
                      Expanded(child: MovingLabel(peer.name, style: style)),
                      const Icon(Glyph.forward, size: 16),
                      const SizedBox.shrink(),
                    ],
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

class InboxPanel extends StatefulWidget {
  const InboxPanel(this.mail, {super.key});
  final Mailbox mail;
  @override
  State<InboxPanel> createState() => _InboxState();
}

class _InboxState extends State<InboxPanel> {
  final reveal = RowReveal();
  final wheelAxis = RowWheelAxis();
  @override
  Widget build(BuildContext context) {
    final mail = widget.mail;
    return ListenableBuilder(
      listenable: mail,
      builder: (context, _) {
        final peer = mail.peer;
        return PaneStack(
          reveal: reveal,
          main: _MailIndex(mail, reveal, wheelAxis),
          detail: peer == null
              ? null
              : _Conversation(mail, peer, key: ValueKey(peer.id)),
        );
      },
    );
  }
}

class _MailIndex extends StatelessWidget {
  const _MailIndex(this.mail, this.reveal, this.wheelAxis);
  final RowWheelAxis wheelAxis;
  final Mailbox mail;
  final RowReveal reveal;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final tab = mail.tab;
    final page = mail.page(tab);
    final contacts = tab == InboxTab.private;
    final rows = contacts
        ? page.letters.where((e) => !mail.hidden(e)).toList()
        : page.letters;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: listeningInset),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ConstrainedBox(
            constraints: const BoxConstraints(minHeight: 56),
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    mail.total > 0 ? '${mail.total} 条未读' : '已全部读完',
                    style: t.textTheme.titleSmall,
                  ),
                ),
                if (mail.hasHidden)
                  TextButton(onPressed: mail.unhide, child: const Text('取消隐藏')),
                FilledButton.tonal(
                  onPressed: mail.total > 0 ? mail.readAll : null,
                  child: const Text('全部已读'),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 10),
            child: ConnectedChoices<InboxTab>(
              choices: {for (final item in InboxTab.values) item: item.label},
              selected: tab,
              onSelect: mail.select,
              unread: mail.count,
            ),
          ),
          if (page.loading && rows.isEmpty) const LinearProgressIndicator(),
          if (page.failed)
            TextButton(onPressed: mail.retry, child: const Text('加载失败，点此重试')),
          if (rows.isEmpty && !page.loading && !page.failed)
            Material(
              color: c.surfaceContainer,
              borderRadius: BorderRadius.circular(20),
              child: Padding(
                padding: const EdgeInsets.all(28),
                child: Column(
                  spacing: 12,
                  children: [
                    const Icon(Glyph.comment, size: 36),
                    Text('暂无${tab.label}', style: t.textTheme.titleMedium),
                  ],
                ),
              ),
            ),
          Expanded(
            child: ListView.separated(
              key: PageStorageKey(('inbox', tab)),
              itemCount: rows.length + (page.more && !page.failed ? 1 : 0),
              separatorBuilder: (_, _) => SizedBox(height: contacts ? 2 : 8),
              itemBuilder: (context, i) {
                if (i == rows.length) {
                  return Center(
                    child: TextButton(
                      onPressed: page.loading ? null : mail.loadMore,
                      child: Text(page.loading ? '加载中…' : '加载更多'),
                    ),
                  );
                }
                final letter = rows[i];
                return _MailRow(
                  mail,
                  letter,
                  reveal,
                  wheelAxis: wheelAxis,
                  key: ValueKey(
                    contacts ? letter.sender?.id ?? letter.key : letter.key,
                  ),
                  shape: BorderRadius.vertical(
                    top: Radius.circular(!contacts || i == 0 ? 20 : 4),
                    bottom: Radius.circular(
                      !contacts || i == rows.length - 1 ? 20 : 4,
                    ),
                  ),
                );
              },
            ),
          ),
        ],
      ),
    );
  }
}

class _MailRow extends StatelessWidget {
  const _MailRow(
    this.mail,
    this.letter,
    this.reveal, {
    super.key,
    required this.shape,
    required this.wheelAxis,
  });
  final Mailbox mail;
  final Letter letter;
  final RowReveal reveal;
  final BorderRadius shape;
  final RowWheelAxis wheelAxis;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final person = letter.sender;
    final contacts = mail.tab == InboxTab.private;
    final unread = contacts ? mail.unread(letter) : 0;
    final shared = letter.attachment?['title'] as String?;
    final preview = shared != null && shared.isNotEmpty
        ? '分享了《$shared》'
        : displayMessage(letter.text);
    final ink = unread > 0 ? c.onSecondaryContainer : c.onSurface;
    final secondary = unread > 0
        ? ink.withValues(alpha: .8)
        : c.onSurfaceVariant;
    final row = Material(
      color: unread > 0 ? c.secondaryContainer : c.surfaceContainer,
      borderRadius: shape,
      clipBehavior: Clip.antiAlias,
      child: IeyInk(
        onTap: !contacts || person == null
            ? null
            : () {
                reveal.capture(context);
                mail.chat(person);
              },
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Row(
            spacing: 12,
            crossAxisAlignment: contacts
                ? CrossAxisAlignment.center
                : CrossAxisAlignment.start,
            children: [
              if (person != null) PersonIcon(person),
              Expanded(
                child: Column(
                  spacing: 4,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      spacing: 6,
                      children: [
                        Expanded(
                          child: MovingLabel(
                            person?.name ?? mail.tab.label,
                            hoverOnly: true,
                            style: t.textTheme.titleSmall?.copyWith(color: ink),
                          ),
                        ),
                        if (letter.time > 0)
                          Text(
                            dateKey(
                              DateTime.fromMillisecondsSinceEpoch(letter.time),
                            ),
                            style: t.textTheme.labelSmall?.copyWith(
                              color: secondary,
                            ),
                          ),
                        if (unread > 0) Badge.count(count: unread),
                      ],
                    ),
                    if (contacts)
                      Text(
                        preview,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: t.textTheme.bodyMedium?.copyWith(
                          color: secondary,
                        ),
                      )
                    else
                      MessageBody(letter),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
    if (!contacts || person == null) return row;
    void hide() => mail.mark(letter, hide: true);
    void read() => mail.mark(letter);
    return IeyMenuAnchor(
      menuChildren: [
        if (unread > 0)
          MenuItemButton(
            leadingIcon: const Icon(Icons.mark_chat_read_outlined),
            onPressed: read,
            child: const Text('标为已读'),
          ),
        MenuItemButton(
          leadingIcon: const Icon(Icons.visibility_off_outlined),
          onPressed: hide,
          child: const Text('隐藏'),
        ),
      ],
      builder: (_, menu, _) => GestureDetector(
        onSecondaryTapUp: (event) => menu.open(position: event.localPosition),
        child: RowSwipe(
          onStart: hide,
          onEnd: unread > 0 ? read : null,
          corners: shape,
          axis: wheelAxis,
          message: true,
          child: row,
        ),
      ),
    );
  }
}

class _Conversation extends StatelessWidget {
  const _Conversation(this.mail, this.peer, {super.key});
  final Mailbox mail;
  final Contact peer;
  @override
  Widget build(BuildContext context) {
    final page = mail.page(peer.id);
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: listeningInset),
      child: Column(
        children: [
          if (page.loading && page.letters.isEmpty)
            const LinearProgressIndicator(),
          if (page.failed)
            TextButton(onPressed: mail.retry, child: const Text('加载失败，点此重试')),
          Expanded(
            child: ChatList(
              page.letters,
              storage: peer.id,
              older: page.more && !page.loading && !page.failed
                  ? mail.loadMore
                  : null,
            ),
          ),
          if (page.sendFailed)
            Text(
              '发送失败，草稿已保留',
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
          Composer(
            value: page.draft,
            change: (text) => page.draft = text,
            busy: page.sending,
            limit: 500,
            send: () => mail.sendMessage(peer),
          ),
        ],
      ),
    );
  }
}
