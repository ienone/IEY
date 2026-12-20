import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/inbox.dart';
import '../../core/native.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/theme.dart';
import '../discovery/search.dart';
import '../shell/workspace.dart';
import 'emoticons.dart';

void openContact(BuildContext context, Contact person) => Workspace.of(context)
    .go('listener', person.name, {'id': person.id, 'avatar': person.avatar});

class PersonIcon extends StatelessWidget {
  const PersonIcon(this.person, {super.key, this.size = 40});
  final Contact person;
  final double size;
  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    label: '查看个人主页',
    child: IeyInk(
      onTap: () => openContact(context, person),
      customBorder: const CircleBorder(),
      child: AccountAvatar(person.avatar, size: size),
    ),
  );
}

class ChatList extends StatefulWidget {
  const ChatList(
    this.items, {
    super.key,
    required this.storage,
    this.older,
    this.activity,
  });
  final List<Letter> items;
  final Object storage;
  final VoidCallback? older;
  final Widget Function(BuildContext, Letter)? activity;
  @override
  State<ChatList> createState() => _ChatListState();
}

class _ChatListState extends State<ChatList> {
  final scroll = ScrollController();
  int? owner;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    owner = Workspace.of(context).session.id;
  }

  @override
  void didUpdateWidget(ChatList old) {
    super.didUpdateWidget(old);
    final latest = widget.items.lastOrNull;
    if (latest?.key == old.items.lastOrNull?.key || !scroll.hasClients) return;
    if (latest?.sender?.id == owner || scroll.offset <= 1) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && scroll.hasClients) scroll.jumpTo(0);
      });
    }
  }

  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final messages = widget.items;
    final room = widget.activity != null;
    return Align(
      alignment: room ? Alignment.topCenter : Alignment.bottomCenter,
      child: CustomScrollView(
        key: PageStorageKey(('chat', widget.storage)),
        controller: scroll,
        reverse: true,
        // A short room log starts at the top. Direct conversations stay by the composer.
        shrinkWrap: room,
        slivers: [
          SliverPadding(
            padding: const EdgeInsets.symmetric(vertical: 12),
            sliver: SliverList.separated(
              itemCount: messages.length + (widget.older == null ? 0 : 1),
              separatorBuilder: (_, _) => const SizedBox(height: 12),
              itemBuilder: (context, index) {
                if (index == messages.length) {
                  return Center(
                    child: TextButton(
                      onPressed: widget.older,
                      child: const Text('加载更早消息'),
                    ),
                  );
                }
                final m = messages[messages.length - 1 - index];
                if (room && (m.song != null || m.sender == null)) {
                  return widget.activity!(context, m);
                }
                final sender = m.sender;
                final mine = sender != null && sender.id == owner;
                return Row(
                  key: ValueKey(m.key),
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisAlignment: mine
                      ? MainAxisAlignment.end
                      : MainAxisAlignment.start,
                  children: [
                    if (!mine && sender != null) ...[
                      PersonIcon(sender),
                      const SizedBox(width: 8),
                    ],
                    Flexible(
                      child: FractionallySizedBox(
                        widthFactor: .86,
                        alignment: mine
                            ? Alignment.centerRight
                            : Alignment.centerLeft,
                        child: Column(
                          crossAxisAlignment: mine
                              ? CrossAxisAlignment.end
                              : CrossAxisAlignment.start,
                          spacing: 4,
                          children: [
                            if (!mine && sender != null)
                              Text(
                                sender.name,
                                style: Theme.of(context).textTheme.labelMedium,
                              ),
                            MessageBody(m, mine: mine),
                          ],
                        ),
                      ),
                    ),
                  ],
                );
              },
            ),
          ),
        ],
      ),
    );
  }
}

class MessageBody extends StatelessWidget {
  const MessageBody(this.item, {super.key, this.mine = false});
  final Letter item;
  final bool mine;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context), c = t.colorScheme;
    final link = item.link ?? item.text;
    final invite = parseInvitation(link);
    final music = invite == null ? musicLink(link) : null;
    final ink = mine ? c.onPrimaryContainer : c.onSurface;
    final shade = mine ? c.primaryContainer : c.surfaceContainerHigh;
    if (invite == null && music == null) {
      return Material(
        color: shade,
        borderRadius: BorderRadius.circular(18),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          child: SelectionArea(
            child: Text(
              displayMessage(item.text),
              style: t.textTheme.bodyMedium?.copyWith(color: ink),
            ),
          ),
        ),
      );
    }
    final card = item.attachment;
    final kind = music?.title ?? '一起听';
    final title = (card?['title'] as String?)?.trim();
    final label = title != null && title.isNotEmpty
        ? title
        : invite != null
        ? '邀请你一起听'
        : '查看$kind';
    final text = item.text;
    final comment =
        text.trim().isNotEmpty &&
        text != label &&
        text != link &&
        !(text.startsWith('分享$kind') && text.contains(label));
    final icon = switch (music?.kind) {
      'album' => Glyph.cover,
      'playlist' => Glyph.playlist,
      'artist' => Glyph.profile,
      'single' => Glyph.play,
      _ => Glyph.together,
    };
    final image = card?['image'] as String?;
    return Material(
      color: shade,
      borderRadius: BorderRadius.circular(20),
      clipBehavior: Clip.antiAlias,
      child: IeyInk(
        onTap: () => invite == null
            ? w.visit(music!)
            : w.go('room', '一起听', {'invitation': invite['link']}),
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
            spacing: 8,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (comment)
                Text(displayMessage(text), style: t.textTheme.bodyMedium),
              Row(
                spacing: 10,
                children: [
                  if (music != null && image != null)
                    Artwork(
                      image,
                      memoryOnly: true,
                      size: 56,
                      radius: music.kind == 'artist' ? 28 : 13,
                    )
                  else
                    Material(
                      borderRadius: BorderRadius.circular(14),
                      color: c.secondaryContainer,
                      child: SizedBox.square(
                        dimension: 52,
                        child: Icon(icon, color: c.onSecondaryContainer),
                      ),
                    ),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          kind,
                          style: t.textTheme.labelSmall?.copyWith(
                            color: c.onSurfaceVariant,
                          ),
                        ),
                        Text(
                          label,
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: t.textTheme.titleSmall?.copyWith(color: ink),
                        ),
                        if (card?['caption'] case final String caption
                            when caption.isNotEmpty)
                          Text(
                            caption,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: t.textTheme.bodySmall?.copyWith(
                              color: c.onSurfaceVariant,
                            ),
                          ),
                      ],
                    ),
                  ),
                  Icon(Glyph.forward, size: 16, color: ink),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class Composer extends StatefulWidget {
  const Composer({
    super.key,
    required this.value,
    required this.change,
    required this.busy,
    required this.limit,
    required this.send,
  });
  final String value;
  final ValueChanged<String> change;
  final bool busy;
  final int limit;
  final VoidCallback send;
  @override
  State<Composer> createState() => _ComposerState();
}

class _ComposerState extends State<Composer> {
  late final field = TextEditingController(text: widget.value)
    ..selection = TextSelection.collapsed(offset: widget.value.length);
  final focus = FocusNode();
  bool expanded = false;
  @override
  void didUpdateWidget(Composer old) {
    super.didUpdateWidget(old);
    if (old.value != widget.value && field.text != widget.value) {
      field.value = TextEditingValue(
        text: widget.value,
        selection: TextSelection.collapsed(offset: widget.value.length),
      );
    }
  }

  @override
  void dispose() {
    field.dispose();
    focus.dispose();
    super.dispose();
  }

  void insert(String name) {
    final value = field.value;
    final range = value.selection.isValid
        ? value.selection
        : TextSelection.collapsed(offset: value.text.length);
    final token = '[$name]';
    final text = value.text.replaceRange(range.start, range.end, token);
    if (text.length > widget.limit) return;
    field.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: range.start + token.length),
    );
    widget.change(text);
    focus.requestFocus();
  }

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    final typing = MediaQuery.viewInsetsOf(context).bottom > 0;
    final border = OutlineInputBorder(
      borderSide: BorderSide.none,
      borderRadius: BorderRadius.circular(24),
    );
    return CallbackShortcuts(
      bindings: {
        if (expanded)
          const SingleActivator(LogicalKeyboardKey.escape): () =>
              setState(() => expanded = false),
      },
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 8),
            child: Row(
              children: [
                QuietIconButton(
                  tooltip: expanded ? '收起表情' : '表情',
                  onPressed: () => setState(() => expanded = !expanded),
                  icon: Icon(expanded ? Glyph.down : Glyph.mood),
                ),
                Expanded(
                  child: TextField(
                    controller: field,
                    focusNode: focus,
                    maxLines: expanded && typing ? 2 : 4,
                    minLines: 1,
                    inputFormatters: [
                      TextInputFormatter.withFunction(
                        (old, next) =>
                            next.text.length <= widget.limit ||
                                next.text.length < old.text.length
                            ? next
                            : old,
                      ),
                    ],
                    onChanged: widget.change,
                    decoration: InputDecoration(
                      hintText: '说点什么…',
                      filled: true,
                      fillColor: c.surfaceContainerHigh,
                      border: border,
                      focusedBorder: border,
                      enabledBorder: border,
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 12,
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: 6),
                ValueListenableBuilder(
                  valueListenable: field,
                  builder: (_, v, _) => FilledButton.tonal(
                    style: FilledButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                    ),
                    onPressed: widget.busy || v.text.trim().isEmpty
                        ? null
                        : widget.send,
                    child: const Text('发送'),
                  ),
                ),
              ],
            ),
          ),
          SpringProgress(
            active: expanded,
            builder: (context, amount, child) => amount == 0
                ? const SizedBox(width: double.infinity)
                : ClipRect(
                    child: Align(
                      heightFactor: amount,
                      alignment: Alignment.topCenter,
                      child: Opacity(opacity: amount, child: child),
                    ),
                  ),
            child: IgnorePointer(
              ignoring: !expanded,
              child: Container(
                height: typing ? 104 : 200,
                decoration: BoxDecoration(
                  color: c.surfaceContainer,
                  borderRadius: BorderRadius.circular(22),
                ),
                clipBehavior: Clip.antiAlias,
                padding: const EdgeInsets.all(4),
                child: LayoutBuilder(
                  builder: (context, box) => GridView(
                    padding: EdgeInsets.zero,
                    gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                      crossAxisCount: math.max(1, box.maxWidth ~/ 44),
                      mainAxisExtent: 48,
                    ),
                    children: [
                      for (final e in emoticons.entries)
                        Center(
                          child: QuietIconButton(
                            tooltip: e.key,
                            onPressed: widget.busy ? null : () => insert(e.key),
                            icon: Text(
                              e.value,
                              style: const TextStyle(
                                fontSize: 24,
                                height: 1.25,
                              ),
                            ),
                          ),
                        ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
