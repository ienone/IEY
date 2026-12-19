import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/native.dart';
import '../core/browse.dart';
import '../core/preferences.dart';
import 'design.dart';
import 'page_deck.dart';
import 'moving_label.dart';
import 'workspace.dart';

class CatalogTile extends StatelessWidget {
  const CatalogTile(
    this.item,
    this.kind, {
    super.key,
    this.short = false,
    this.focusNode,
    this.onOpen,
    this.library = false,
    this.showArtists = true,
  });
  final Json item;
  final VoidCallback? onOpen;
  final String kind;
  final bool short, library, showArtists;
  final FocusNode? focusNode;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final theme = Theme.of(context);
    final created = library && item['owner'] == w.session.id;
    final artist = kind == 'artist';
    final by = item['by'] as String?;
    final count = item['size'] as int?;
    final album = kind == 'album';
    final published = item['published'] as int?;
    final detail = [
      if (album && published != null && published > 0)
        '${DateTime.fromMillisecondsSinceEpoch(published, isUtc: true).year}',
      if (library) created ? '自建' : '收藏',
      if (!artist && count != null && (album ? count > 0 : count >= 0))
        '$count 首',
      if (!album && by != null && by.trim().isNotEmpty && !created) by,
    ].join('　');
    final caption = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      spacing: 3,
      children: [
        SharedArt(
          kind,
          item['id'],
          title: item['title'],
          style: theme.textTheme.titleSmall,
          child: MovingLabel(
            item['title'],
            style: theme.textTheme.titleSmall,
            maxLines: 2,
            hoverOnly: true,
          ),
        ),
        if (album && showArtists && by != null && by.trim().isNotEmpty)
          MovingLabel(
            by,
            hoverOnly: true,
            style: theme.textTheme.bodySmall?.copyWith(
              color: theme.colorScheme.onSurfaceVariant,
            ),
          ),
        if (detail.isNotEmpty)
          MovingLabel(
            detail,
            hoverOnly: true,
            style: theme.textTheme.bodySmall?.copyWith(
              color: theme.colorScheme.onSurfaceVariant,
            ),
          ),
      ],
    );
    return LayoutBuilder(
      builder: (context, box) {
        final width = short ? 64.0 : box.maxWidth;
        final cover = SharedArt(
          kind,
          item['id'],
          child: Artwork(
            item['cover'],
            playlistId: kind == 'playlist' ? item['id'] : null,
            size: width,
            radius: artist && Prefs.of(context).get('squareArtist') == false
                ? width / 2
                : 14,
          ),
        );
        return InkWell(
          focusNode: focusNode,
          onTap:
              onOpen ??
              () => w.go(kind, item['title'], {'id': item['id'], 'item': item}),
          borderRadius: BorderRadius.circular(14),
          child: short
              ? Row(
                  spacing: 10,
                  children: [
                    cover,
                    Expanded(child: caption),
                  ],
                )
              : Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    cover,
                    Padding(
                      padding: const EdgeInsets.fromLTRB(4, 7, 4, 5),
                      child: caption,
                    ),
                  ],
                ),
        );
      },
    );
  }
}

/// Each row measures its two-line captions instead of fixing a tile aspect ratio.
/// The full collections use [CatalogRows] in a lazy viewport.
class CatalogRow extends StatelessWidget {
  const CatalogRow({
    super.key,
    required this.items,
    required this.kind,
    required this.columns,
    this.library = false,
    this.short = false,
  });
  final List<Json> items;
  final String kind;
  final bool library, short;
  final int columns;
  static int count(BuildContext context, double width) {
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    return math.max(1, ((width + 12) / (182 * scale + 12)).floor());
  }

  @override
  Widget build(BuildContext context) => Row(
    crossAxisAlignment: CrossAxisAlignment.start,
    spacing: 12,
    children: [
      for (int i = 0; i < columns; i++)
        Expanded(
          child: i < items.length
              ? CatalogTile(items[i], kind, library: library, short: short)
              : const SizedBox.shrink(),
        ),
    ],
  );
}

class CatalogRows extends StatelessWidget {
  const CatalogRows({
    super.key,
    required this.items,
    required this.kind,
    this.short = false,
    this.library = false,
    this.controller,
    this.footer,
  });
  final List<Json> items;
  final String kind;
  final bool short, library;
  final ScrollController? controller;
  final Widget? footer;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final columns = short ? 1 : CatalogRow.count(context, box.maxWidth);
      final rows = (items.length + columns - 1) ~/ columns;
      return ListView.builder(
        controller: controller,
        padding: const EdgeInsets.only(top: 4, bottom: 24),
        itemCount: rows + (footer == null ? 0 : 1),
        itemBuilder: (context, i) {
          if (i == rows) return footer!;
          return Padding(
            padding: EdgeInsets.only(bottom: short ? 4 : 16),
            child: CatalogRow(
              items: items.sublist(
                i * columns,
                math.min(items.length, (i + 1) * columns),
              ),
              kind: kind,
              columns: columns,
              short: short,
              library: library,
            ),
          );
        },
      );
    },
  );
}

class CatalogGrid extends StatelessWidget {
  const CatalogGrid({
    super.key,
    required this.items,
    required this.kind,
    this.loading = false,
  });
  final List<Json> items;
  final String kind;
  final bool loading;
  @override
  Widget build(BuildContext context) {
    if (items.isEmpty) return loading ? const Busy() : const Notice('暂无内容');
    return LayoutBuilder(
      builder: (context, box) {
        final count = CatalogRow.count(context, box.maxWidth);
        return Column(
          spacing: 16,
          children: [
            for (int i = 0; i < items.length; i += count)
              CatalogRow(
                items: items.sublist(i, math.min(i + count, items.length)),
                kind: kind,
                columns: count,
              ),
          ],
        );
      },
    );
  }
}

class PagedCatalog extends StatelessWidget {
  const PagedCatalog({
    super.key,
    required this.page,
    required this.kind,
    this.empty = '暂无内容',
    this.failure = '加载失败',
    this.short = false,
  });
  final String kind, empty, failure;
  final CatalogPage<Json> page;
  final bool short;
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: page,
    builder: (context, _) {
      if (page.complete && page.items.isEmpty) return Notice(empty);
      return CatalogRows(
        items: page.items,
        kind: kind,
        short: short,
        footer: page.complete
            ? null
            : page.error != null
            ? Notice(failure, action: '重试', onTap: page.loadMore)
            : PageEnd(key: ValueKey(page.offset), load: page.loadMore),
      );
    },
  );
}

/// Mounting the last row asks for one more page, including on a tall window.
class PageEnd extends StatefulWidget {
  const PageEnd({super.key, required this.load});
  final VoidCallback load;
  @override
  State<PageEnd> createState() => _PageEndState();
}

class _PageEndState extends State<PageEnd> {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) widget.load();
    });
  }

  @override
  Widget build(BuildContext context) =>
      const SizedBox(height: 64, child: Busy());
}
