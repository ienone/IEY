import 'package:material_ui/material_ui.dart';

import '../design/glyph.dart';
import '../shell/workspace.dart';

class BookmarkAction extends StatefulWidget {
  const BookmarkAction({
    super.key,
    required this.kind,
    required this.id,
    required this.saved,
  });
  final String kind;
  final int id;
  final bool? saved;
  @override
  State<BookmarkAction> createState() => _BookmarkState();
}

class _BookmarkState extends State<BookmarkAction> {
  late bool? saved = widget.saved;
  bool busy = false;
  @override
  void initState() {
    super.initState();
    if (saved == null) check();
  }

  Future<void> check() async {
    if (failed) setState(() => failed = false);
    try {
      final workspace = context.getInheritedWidgetOfExactType<Workspace>()!;
      final result = await workspace.session.music.isSaved(
        widget.kind,
        widget.id,
      );
      if (mounted) setState(() => saved = result);
    } catch (_) {
      if (mounted) setState(() => failed = true);
    }
  }

  bool failed = false;
  @override
  void didUpdateWidget(BookmarkAction old) {
    super.didUpdateWidget(old);
    if (widget.saved != old.saved) saved = widget.saved;
  }

  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    final retry = saved == null && failed;
    final waiting = busy || (saved == null && !failed);
    final name = switch (widget.kind) {
      'artist' => '歌手',
      'album' => '专辑',
      _ => '歌单',
    };
    return IconButton.outlined(
      isSelected: saved == true,
      style: IconButton.styleFrom(fixedSize: const Size.square(48)),
      tooltip: retry
          ? '重新读取收藏状态'
          : saved == true
          ? '取消收藏$name'
          : '收藏$name',
      onPressed: waiting
          ? null
          : retry
          ? check
          : () async {
              if (saved! &&
                  !await confirm(context, '取消收藏？', '将从个人音乐库中移除这项收藏。')) {
                return;
              }
              if (!context.mounted) return;
              setState(() => busy = true);
              await perform(context, () async {
                await session.change('save', {
                  'kind': widget.kind,
                  'id': widget.id,
                  'saved': !saved!,
                });
                if (mounted) setState(() => saved = !saved!);
                if (widget.kind == 'playlist') await session.refresh();
              });
              if (mounted) setState(() => busy = false);
            },
      icon: waiting
          ? const SizedBox.square(
              dimension: 18,
              child: CircularProgressIndicator(strokeWidth: 2),
            )
          : Icon(
              saved == true ? Glyph.bookmark : Glyph.bookmarkOutline,
              size: 22,
            ),
    );
  }
}
