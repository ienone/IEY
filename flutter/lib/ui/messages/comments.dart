import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/discussion.dart';
import '../design/action_button.dart';
import '../design/avatar.dart';
import '../design/color_mix.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../shell/pane_stack.dart';
import '../shell/workspace.dart';
import 'emoticons.dart';

String _group(int number) =>
    number.toString().replaceAll(RegExp(r'(?<=\d)(?=(\d{3})+$)'), ',');

class CommentsPanel extends StatefulWidget {
  const CommentsPanel(this.song, this.data, {super.key});
  final Track song;
  final Discussion data;
  @override
  State<CommentsPanel> createState() => _CommentsState();
}

class _CommentsState extends State<CommentsPanel> {
  final reveal = RowReveal();
  final hottest = ScrollController(), latest = ScrollController();
  @override
  void dispose() {
    hottest.dispose();
    latest.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), song = widget.song, d = widget.data;
    final t = Theme.of(context), c = t.colorScheme;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    return ListenableBuilder(
      listenable: d,
      builder: (_, _) => ListenableBuilder(
        listenable: d.main,
        builder: (_, _) {
          final main = d.main, scroll = main.latest ? latest : hottest;
          final replies = d.replies, root = d.root;
          final list = Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 8),
                child: Wrap(
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  spacing: 4,
                  runSpacing: 4,
                  children: [
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      spacing: 8,
                      children: [
                        Text('评论', style: t.textTheme.titleLarge),
                        if (main.total != null)
                          Text(
                            _group(main.total!),
                            style: t.textTheme.labelLarge?.copyWith(
                              color: c.onSurfaceVariant,
                            ),
                          ),
                        if (w.session.id != null)
                          QuietIconButton(
                            tooltip: '写评论',
                            onPressed: d.busy
                                ? null
                                : () {
                                    d.compose(null);
                                    if (d.editor != null && scroll.hasClients) {
                                      scroll.jumpTo(0);
                                    }
                                  },
                            icon: const Icon(Glyph.edit, size: 20),
                          ),
                      ],
                    ),
                    SizedBox(
                      width: 132 * scale,
                      child: ConnectedChoices(
                        linkedPress: true,
                        choices: const {false: '最热', true: '最新'},
                        selected: main.latest,
                        onSelect: d.sort,
                      ),
                    ),
                  ],
                ),
              ),
              Expanded(
                child: _CommentList(d, main, scroll: scroll, reveal: reveal),
              ),
            ],
          );
          return Semantics(
            label: '歌曲评论',
            container: true,
            child: Material(
              color: c.surfaceContainerLow,
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: listeningInset),
                child: Column(
                  children: [
                    Padding(
                      padding: const EdgeInsets.only(top: 16, bottom: 12),
                      child: Row(
                        spacing: 10,
                        children: [
                          Stack(
                            alignment: Alignment.center,
                            children: [
                              Artwork(song.cover, size: 52, radius: 10),
                              SpringProgress(
                                active: root != null,
                                spring: Springs.expressiveDefaultEffects,
                                builder: (_, t, child) => t == 0
                                    ? const SizedBox.shrink()
                                    : IgnorePointer(
                                        ignoring: root == null,
                                        child: Opacity(
                                          opacity: t,
                                          child: child,
                                        ),
                                      ),
                                child: ActionButton(
                                  tooltip: '返回评论列表',
                                  onPressed: () => d.open(null),
                                  icon: const Icon(Glyph.back),
                                ),
                              ),
                            ],
                          ),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                MovingLabel(
                                  song.title,
                                  style: t.textTheme.titleMedium,
                                ),
                                MovingLabel(
                                  song.artist,
                                  style: t.textTheme.bodyMedium?.copyWith(
                                    color: c.onSurfaceVariant,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                    Expanded(
                      child: PaneStack(
                        main: list,
                        color: c.surfaceContainerLow,
                        reveal: reveal,
                        detail: replies == null || root == null
                            ? null
                            : _CommentList(
                                d,
                                replies,
                                parent: root,
                                key: ValueKey(root.id),
                              ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          );
        },
      ),
    );
  }
}

class _CommentList extends StatelessWidget {
  const _CommentList(
    this.data,
    this.feed, {
    super.key,
    this.scroll,
    this.parent,
    this.reveal,
  });
  final CommentFeed feed;
  final ScrollController? scroll;
  final RowReveal? reveal;
  final SongComment? parent;
  final Discussion data;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: feed,
    builder: (context, _) {
      final t = Theme.of(context), noun = parent == null ? '评论' : '回复';
      final editor = data.editor;
      return CustomScrollView(
        key: PageStorageKey(('discussion', feed.id, feed.latest, parent?.id)),
        controller: scroll,
        slivers: [
          if (parent case final root?)
            SliverToBoxAdapter(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  const SizedBox(height: 12),
                  _CommentCard(data, root, parent: true),
                  Padding(
                    padding: const EdgeInsets.only(top: 20, bottom: 4),
                    child: Text(
                      '全部回复　${_group(feed.total ?? root.replies)}',
                      style: t.textTheme.titleMedium,
                    ),
                  ),
                ],
              ),
            )
          else if (editor != null && editor.target == null)
            SliverToBoxAdapter(
              child: _InlineEditor(data, editor, key: ObjectKey(editor)),
            ),
          SliverList.builder(
            itemCount: feed.rows.length,
            itemBuilder: (context, i) {
              final item = feed.rows[i];
              return _CommentCard(
                data,
                item,
                reveal: reveal,
                key: ValueKey(item.id),
              );
            },
          ),
          SliverToBoxAdapter(
            key: ValueKey(feed.rows.length),
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Center(
                child: feed.busy
                    ? const SizedBox.square(
                        dimension: 24,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : feed.failed || feed.more
                    ? TextButton(
                        onPressed: feed.load,
                        child: Text(feed.failed ? '$noun加载失败，重试' : '加载更多$noun'),
                      )
                    : feed.rows.isEmpty
                    ? Text('还没有$noun')
                    : const SizedBox.shrink(),
              ),
            ),
          ),
        ],
      );
    },
  );
}

class _CommentCard extends StatelessWidget {
  const _CommentCard(
    this.data,
    this.item, {
    super.key,
    this.parent = false,
    this.reveal,
  });
  final Discussion data;
  final SongComment item;
  final RowReveal? reveal;
  final bool parent;

  Future<void> like(BuildContext context) async {
    final w = Workspace.of(context);
    while (context.mounted) {
      if (await data.submit(w.session, item.liked ? 'unlike' : 'like', item)) {
        return;
      }
      if (!context.mounted || !await _confirm(context, '更新点赞失败', '重试')) return;
    }
  }

  Future<bool> _confirm(BuildContext context, String title, String action) =>
      showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: Text(title),
          content: Text(
            displayMessage(item.text),
            maxLines: 3,
            overflow: TextOverflow.ellipsis,
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, true),
              child: Text(action),
            ),
          ],
        ),
      ).then((v) => v == true);
  Future<void> remove(BuildContext context) async {
    if (!await _confirm(context, '删除这条评论？', '删除') || !context.mounted) return;
    final success = await data.submit(
      Workspace.of(context).session,
      'delete',
      item,
    );
    if (!success && context.mounted) message(context, '未能确认操作结果，请检查评论');
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context), c = t.colorScheme;
    final signed = w.session.id != null;
    final canOpen = reveal != null && item.replies > 0;
    final editor = data.editor;
    final draft = editor != null && editor.target?.id == item.id;
    final avatar = IeyInk(
      onTap: item.author == null
          ? null
          : () => w.go('listener', item.name, {
              'id': item.author,
              'avatar': item.avatar,
            }),
      customBorder: const CircleBorder(),
      child: Semantics(
        button: item.author != null,
        label: '查看个人主页',
        child: AccountAvatar(item.avatar, size: 32),
      ),
    );
    final author = Row(
      spacing: 8,
      children: [
        if (parent) avatar,
        Flexible(
          child: MovingLabel(
            item.name,
            hoverOnly: true,
            style: t.textTheme.labelLarge,
          ),
        ),
        Text(
          dateKey(item.time),
          style: t.textTheme.labelSmall?.copyWith(color: c.onSurfaceVariant),
        ),
      ],
    );
    final hue = item.liked ? c.primary : c.onSurfaceVariant;
    final icon = Row(
      mainAxisSize: MainAxisSize.min,
      spacing: 5,
      children: [
        Icon(
          item.liked ? Glyph.thumb : Glyph.thumbOutline,
          size: 19,
          color: hue,
        ),
        if (item.likes > 0)
          Text(
            _group(item.likes),
            style: t.textTheme.labelMedium?.copyWith(color: hue),
          ),
      ],
    );
    final likeLabel = item.liked ? '取消点赞' : '点赞';
    final options = Wrap(
      alignment: WrapAlignment.end,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        if (signed) ...[
          if (!parent && item.author == w.session.id)
            QuietIconButton(
              tooltip: '删除',
              onPressed: data.busy ? null : () => remove(context),
              icon: const Icon(Glyph.delete, size: 20),
            ),
          if (!draft)
            QuietIconButton(
              tooltip: '回复',
              onPressed: data.busy ? null : () => data.compose(item),
              icon: const Icon(Glyph.reply, size: 22),
            ),
          Tooltip(
            message: likeLabel,
            child: Semantics(
              label: likeLabel,
              selected: item.liked,
              button: true,
              child: TextButton(
                onPressed: data.busy ? null : () => like(context),
                style: TextButton.styleFrom(
                  minimumSize: const Size(48, 40),
                  padding: const EdgeInsets.symmetric(horizontal: 10),
                ),
                child: icon,
              ),
            ),
          ),
        ] else if (item.likes > 0)
          icon,
      ],
    );
    final content = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        author,
        SizedBox(height: parent ? 10 : 5),
        SelectionArea(
          child: Text(
            displayMessage(item.text),
            style: t.textTheme.bodyMedium?.copyWith(
              fontSize: 15,
              height: 23 / 15,
              fontWeight: FontWeight.normal,
            ),
          ),
        ),
        if (item.quote case final quote?) _Quote(quote, key: ValueKey(quote)),
        if (signed || item.likes > 0 || canOpen)
          Wrap(
            alignment: canOpen ? WrapAlignment.spaceBetween : WrapAlignment.end,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              if (canOpen)
                TextButton(
                  onPressed: data.busy
                      ? null
                      : () {
                          reveal!.capture(context);
                          data.open(item);
                        },
                  style: TextButton.styleFrom(
                    padding: const EdgeInsets.symmetric(horizontal: 8),
                    foregroundColor: c.secondary,
                    overlayColor: Colors.transparent,
                  ),
                  child: Text(
                    '${_group(item.replies)} 条回复',
                    style: t.textTheme.labelMedium,
                  ),
                ),
              options,
            ],
          ),
        if (draft) _InlineEditor(data, editor, key: ObjectKey(editor)),
        if (!parent) ...[
          SizedBox(height: canOpen ? 2 : 12),
          Divider(height: 1, color: c.outlineVariant.withValues(alpha: .4)),
        ],
      ],
    );
    if (parent) {
      return Material(
        color: mixColor(c.surfaceContainerHigh, c.secondaryContainer, .28),
        borderRadius: BorderRadius.circular(18),
        child: Padding(padding: const EdgeInsets.all(16), child: content),
      );
    }
    return Padding(
      padding: const EdgeInsets.only(top: 14),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 10,
        children: [
          avatar,
          Expanded(child: content),
        ],
      ),
    );
  }
}

class _Quote extends StatefulWidget {
  const _Quote(this.text, {super.key});
  final String text;
  @override
  State<_Quote> createState() => _QuoteState();
}

class _QuoteState extends State<_Quote> {
  bool expanded = false;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final style = t.textTheme.bodySmall!.copyWith(color: c.onSurfaceVariant);
    final text = displayMessage(widget.text);
    return Padding(
      padding: const EdgeInsets.only(top: 8),
      child: LayoutBuilder(
        builder: (context, box) {
          final layout = TextPainter(
            text: TextSpan(text: text, style: style),
            maxLines: 2,
            textScaler: MediaQuery.textScalerOf(context),
            textDirection: Directionality.of(context),
          )..layout(maxWidth: math.max(0, box.maxWidth - 20));
          final clipped = layout.didExceedMaxLines;
          layout.dispose();
          return Material(
            color: c.surfaceContainerHigh,
            borderRadius: BorderRadius.circular(8),
            clipBehavior: Clip.antiAlias,
            child: Semantics(
              label: clipped
                  ? expanded
                        ? '收起引用'
                        : '展开引用'
                  : null,
              child: IeyInk(
                onTap: clipped
                    ? () => setState(() => expanded = !expanded)
                    : null,
                child: Padding(
                  padding: const EdgeInsets.all(10),
                  child: Text(
                    text,
                    style: style,
                    maxLines: expanded ? null : 2,
                    overflow: expanded
                        ? TextOverflow.visible
                        : TextOverflow.ellipsis,
                  ),
                ),
              ),
            ),
          );
        },
      ),
    );
  }
}

class _InlineEditor extends StatefulWidget {
  const _InlineEditor(this.data, this.draft, {super.key});
  final Discussion data;
  final CommentDraft draft;
  @override
  State<_InlineEditor> createState() => _InlineEditorState();
}

class _InlineEditorState extends State<_InlineEditor> {
  late final input = TextEditingController(text: widget.draft.text)
    ..selection = TextSelection.collapsed(offset: widget.draft.text.length);
  final field = FocusNode();

  @override
  void initState() {
    super.initState();
    if (!widget.draft.focusOnOpen) return;
    widget.draft.focusOnOpen = false;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      field.requestFocus();
      Scrollable.ensureVisible(
        context,
        alignment: .45,
        curve: Curves.easeOutCubic,
        duration: MediaQuery.disableAnimationsOf(context)
            ? Duration.zero
            : const Duration(milliseconds: 180),
      );
    });
  }

  @override
  void dispose() {
    field.dispose();
    input.dispose();
    super.dispose();
  }

  void changed(String value) {
    setState(() {
      widget.draft.text = value;
      widget.draft.failed = false;
    });
  }

  @override
  Widget build(BuildContext context) {
    final d = widget.data, draft = widget.draft, target = draft.target;
    final session = Workspace.of(context).session;
    final t = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 6,
        children: [
          TextField(
            controller: input,
            focusNode: field,
            minLines: 2,
            maxLines: 5,
            readOnly: d.busy,
            onChanged: changed,
            decoration: InputDecoration(
              hintText: target == null ? '分享你的感受' : '回复 ${target.name}',
              border: OutlineInputBorder(
                borderRadius: BorderRadius.circular(16),
              ),
            ),
          ),
          if (draft.failed)
            Text(
              '未能确认发送结果，请检查评论',
              style: t.textTheme.bodySmall?.copyWith(
                color: t.colorScheme.error,
              ),
            ),
          Row(
            children: [
              EmoticonButton(
                input: input,
                focus: field,
                change: changed,
                enabled: !d.busy,
              ),
              const Spacer(),
              TextButton(
                onPressed: d.busy ? null : d.collapse,
                child: const Text('收起'),
              ),
              const SizedBox(width: 6),
              FilledButton(
                onPressed: d.busy || draft.text.trim().isEmpty
                    ? null
                    : () => d.submit(session, 'post', target),
                child: Text(target == null ? '发布' : '发送'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
