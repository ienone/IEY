import 'dart:math' as math;

import 'package:flutter/gestures.dart' show PointerDeviceKind;
import 'package:material_ui/material_ui.dart';

import 'color_mix.dart';
import 'glyph.dart';
import 'iey_menu.dart';

import '../core/account.dart';
import '../core/artist.dart';
import '../core/browse.dart';
import '../core/player.dart';
import '../core/preferences.dart';
import 'artist_picture.dart';
import 'bookmark.dart';
import 'catalog_tiles.dart';
import 'design.dart';
import 'moving_label.dart';
import 'motion.dart';
import 'record_page.dart';
import 'search.dart';
import 'track_row.dart';
import 'track_scroll.dart';
import 'track_tools.dart';
import 'workspace.dart';
import 'iey_ink.dart';

class ArtistPage extends StatefulWidget {
  const ArtistPage({super.key});
  @override
  State<ArtistPage> createState() => _ArtistState();
}

class _ArtistState extends State<ArtistPage> {
  late final ArtistBrowse browser;
  late final PageController pager;
  final nested = GlobalKey<NestedScrollViewState>();
  final outer = ScrollController();
  bool get reduced => MediaQuery.disableAnimationsOf(context);
  double drag = 0;

  @override
  void initState() {
    super.initState();
    final w = context.getInheritedWidgetOfExactType<Workspace>()!;
    final page = w.page;
    browser = w.entry!.remember(
      () => ArtistBrowse(w.session, page.args['id'], switch (page.kind) {
        'artist_albums' => ArtistSection.albums,
        'artist_songs' => ArtistSection.all,
        _ => ArtistSection.popular,
      }),
    );
    pager = PageController(initialPage: browser.active.index, keepPage: false);
  }

  @override
  void dispose() {
    outer.dispose();
    pager.dispose();
    super.dispose();
  }

  void top() {
    final controller = nested.currentState?.innerController;
    if (controller != null && controller.hasClients) {
      if (reduced) {
        controller.jumpTo(0);
      } else {
        controller.animateTo(
          0,
          duration: const Duration(milliseconds: 320),
          curve: Curves.easeOutCubic,
        );
      }
    }
    if (outer.hasClients) {
      if (reduced) {
        outer.jumpTo(0);
      } else {
        outer.animateTo(
          0,
          duration: const Duration(milliseconds: 300),
          curve: Curves.easeOutCubic,
        );
      }
    }
  }

  void select(ArtistSection section) {
    if (section == browser.active) {
      top();
      return;
    }
    if (reduced) {
      pager.jumpToPage(section.index);
    } else {
      pager.animateToPage(
        section.index,
        duration: const Duration(milliseconds: 260),
        curve: Curves.easeInOutCubic,
      );
    }
  }

  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: browser.detail,
    builder: (context, snap) {
      if (snap.hasError) {
        return Notice(
          '歌手加载失败',
          action: '重试',
          onTap: () => setState(() {
            browser.detail = browser.session.artist(browser.id, refresh: true);
          }),
        );
      }
      final artist = snap.data;
      if (artist == null) return const Busy();
      final square = Prefs.of(context).get('squareArtist') != false;
      return LayoutBuilder(
        builder: (context, box) {
          final scale = math.max(
            1.0,
            MediaQuery.textScalerOf(context).scale(14) / 14,
          );
          final compact = box.maxWidth < 660 * scale;
          final url =
              (compact || square ? artist.portrait : artist.cover) ??
              artist.cover ??
              artist.portrait;
          final gutter = PageInsets.gutter(context, box.maxWidth);
          final source = PlaySource('artist', artist.title, {'id': browser.id});
          return CoverTheme.photo(
            surface: true,
            url: url,
            photoBuilder: (context, photo) {
              final t = Theme.of(context), c = t.colorScheme;
              final panel = photo?.panel ?? c.surfaceContainer;
              final bar = photo?.toolbar ?? c.surfaceContainer;
              return NestedScrollView(
                key: nested,
                controller: outer,
                headerSliverBuilder: (context, scrolled) => [
                  SliverToBoxAdapter(
                    child: GestureDetector(
                      onHorizontalDragStart: (_) => drag = 0,
                      onHorizontalDragUpdate: (e) => drag += e.delta.dx,
                      onHorizontalDragEnd: (e) {
                        final velocity = e.primaryVelocity ?? 0;
                        if (velocity.abs() < 460 &&
                            drag.abs() < box.maxWidth * .16) {
                          return;
                        }
                        final direction = velocity.abs() >= 460
                            ? velocity
                            : drag;
                        final next =
                            browser.active.index + (direction < 0 ? 1 : -1);
                        if (next >= 0 && next < ArtistSection.values.length) {
                          select(ArtistSection.values[next]);
                        }
                      },
                      child: ArtistPicture(
                        feather: !compact,
                        url: url,
                        preview: url == artist.portrait
                            ? artist.cover
                            : artist.portrait,
                        builder: (aspect, picture) => _Header(
                          artist: artist,
                          source: source,
                          panel: panel,
                          seed: photo?.seed ?? panel,
                          picture: picture,
                          aspect: aspect,
                          gutter: gutter,
                          compact: compact,
                          height: box.maxHeight,
                        ),
                      ),
                    ),
                  ),
                  SliverOverlapAbsorber(
                    handle: NestedScrollView.sliverOverlapAbsorberHandleFor(
                      context,
                    ),
                    sliver: SliverPersistentHeader(
                      pinned: true,
                      delegate: _ArtistTabs(
                        artist,
                        browser.active,
                        select,
                        top,
                        panel,
                        bar,
                        gutter,
                        scale,
                        reduced,
                      ),
                    ),
                  ),
                ],
                body: PageView.builder(
                  controller: pager,
                  itemCount: ArtistSection.values.length,
                  scrollBehavior: ScrollConfiguration.of(context)
                      .copyWith(dragDevices: PointerDeviceKind.values.toSet()),
                  onPageChanged: (index) => setState(
                    () => browser.active = ArtistSection.values[index],
                  ),
                  itemBuilder: (_, i) => _Section(
                    key: ValueKey(i),
                    browser: browser,
                    artist: artist,
                    gutter: gutter,
                    section: ArtistSection.values[i],
                    source: source,
                    outer: outer,
                  ),
                ),
              );
            },
          );
        },
      );
    },
  );
}

class _Header extends StatelessWidget {
  const _Header({
    required this.artist,
    required this.source,
    required this.panel,
    required this.seed,
    required this.picture,
    required this.aspect,
    required this.gutter,
    required this.compact,
    required this.height,
  });
  final ArtistInfo artist;
  final PlaySource source;
  final Color panel, seed;
  final Widget? picture;
  final double aspect, gutter, height;
  final bool compact;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final w = Workspace.of(context), p = w.player;
    final id = source.args['id'] as int;
    final saved = w.session.id != null;
    final resume = p.owns(source);
    final bio = artist.biography?.trim() ?? '';
    final bridge = mixColor(
      panel,
      seed,
      c.brightness == Brightness.dark ? .36 : .24,
    );
    double smooth(double t) => t * t * (3 - 2 * t);
    final wash = LinearGradient(
      begin: Alignment.topCenter,
      end: Alignment.bottomCenter,
      stops: [
        for (var i = 0; i <= 32; i++)
          compact ? .42 + .52 * (i / 32) : .34 + .66 * (i / 32),
      ],
      colors: [
        for (var i = 0; i <= 32; i++)
          panel.withValues(
            alpha: compact ? smooth(i / 32) : smooth(i / 32) * smooth(i / 32),
          ),
      ],
    );
    return ColoredBox(
      color: panel,
      child: LayoutBuilder(
        builder: (context, box) {
          final width = box.maxWidth;
          final photoHeight = compact
              ? (picture == null
                    ? 108.0
                    : math.min(width * .64, height * .39).clamp(118.0, 328.0))
              : picture == null
              ? 0.0
              : math.min(300.0, math.min(width * .34, width * .48 / aspect));
          final photoWidth = compact ? width : photoHeight * aspect;
          final band = compact ? width : photoWidth * 1.38;
          final start = (1 - band / width).clamp(0.0, 1.0);
          return Stack(
            children: [
              if (!compact && picture != null)
                Positioned.fill(
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        stops: [0, start * .38, start, 1],
                        colors: [panel, panel, bridge, bridge],
                      ),
                    ),
                  ),
                ),
              if (picture != null)
                Positioned(
                  top: 0,
                  right: 0,
                  width: band,
                  height: compact ? photoHeight : null,
                  bottom: compact ? null : 0,
                  child: picture!,
                )
              else if (compact)
                const Positioned(
                  top: 15,
                  left: 0,
                  right: 0,
                  child: Center(
                    child: CircleAvatar(
                      radius: 34,
                      child: Icon(Glyph.profile, size: 46),
                    ),
                  ),
                ),
              if (!compact && picture != null)
                Positioned(
                  top: 0,
                  right: 0,
                  width: band,
                  bottom: 0,
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        end: const Alignment(-.04, 0),
                        colors: [
                          for (var i = 0; i <= 32; i++)
                            bridge.withValues(alpha: 1 - smooth(i / 32)),
                        ],
                      ),
                    ),
                  ),
                ),
              if (picture != null)
                Positioned(
                  top: 0,
                  left: 0,
                  right: 0,
                  height: compact ? photoHeight : null,
                  bottom: compact ? null : 0,
                  child: DecoratedBox(
                    decoration: BoxDecoration(gradient: wash),
                  ),
                ),
              Container(
                constraints: BoxConstraints(
                  minHeight: math.max(compact ? 0.0 : 160.0, photoHeight),
                ),
                padding: EdgeInsets.fromLTRB(
                  gutter,
                  compact ? photoHeight - 20 : 24,
                  compact
                      ? gutter
                      : PageInsets.gutter(context) + photoWidth * 1.38,
                  compact ? 6 : 20,
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    MovingLabel(
                      artist.title,
                      hoverOnly: true,
                      maxLines: 2,
                      style:
                          (compact ||
                                      width - photoWidth * 1.38 - 2 * gutter <
                                          360
                                  ? t.textTheme.headlineLarge
                                  : t.textTheme.displayMedium)
                              ?.copyWith(fontWeight: FontWeight.bold),
                    ),
                    if (bio.isNotEmpty) ...[
                      const SizedBox(height: 6),
                      DescriptionPreview(
                        '歌手简介',
                        bio,
                        lines: compact ? 2 : 3,
                        style:
                            (compact
                                    ? t.textTheme.bodyMedium
                                    : t.textTheme.bodyLarge)
                                ?.copyWith(color: c.onSurface),
                      ),
                    ],
                    const SizedBox(height: 12),
                    LayoutBuilder(
                      builder: (context, actions) => Wrap(
                        spacing: 8,
                        runSpacing: 6,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          if (artist.songs.isNotEmpty)
                            CollectionPlayback(
                              play: () => p.fromSource(source, artist.songs),
                              shuffle:
                                  artist.songs.length > 1 &&
                                      p.roomSelect == null
                                  ? () => p.fromSource(
                                      source,
                                      artist.songs,
                                      shuffle: true,
                                    )
                                  : null,
                              resume: resume,
                              playing: resume && p.playing,
                              startLabel: '播放热门歌曲',
                              available: actions.maxWidth - (saved ? 112 : 56),
                            ),
                          if (saved)
                            BookmarkAction(kind: 'artist', id: id, saved: null),
                          QuietIconButton(
                            tooltip: '复制歌手链接',
                            onPressed: () => copyLink(context, 'artist', id),
                            icon: const Icon(Glyph.copy, size: 20),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}

class _ArtistTabs extends SliverPersistentHeaderDelegate {
  _ArtistTabs(
    this.artist,
    this.active,
    this.select,
    this.top,
    this.panel,
    this.bar,
    this.gutter,
    this.scale,
    this.reduced,
  );
  final ArtistInfo artist;
  final ArtistSection active;
  final ValueChanged<ArtistSection> select;
  final VoidCallback top;
  final double gutter, scale;
  final Color panel, bar;
  final bool reduced;
  @override
  double get minExtent => math.max(56, scale * 26 + 16);
  @override
  double get maxExtent => minExtent + 20;

  @override
  Widget build(
    BuildContext context,
    double shrinkOffset,
    bool overlapsContent,
  ) {
    final t = Theme.of(context), c = t.colorScheme;
    final pinned = shrinkOffset >= maxExtent - minExtent - 1;
    final duration = reduced
        ? Duration.zero
        : const Duration(milliseconds: 170);
    return SizedBox.expand(
      child: Material(
        type: MaterialType.transparency,
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: pinned ? bar : null,
            gradient: pinned
                ? null
                : LinearGradient(
                    begin: Alignment.topCenter,
                    end: Alignment.bottomCenter,
                    colors: [panel, c.surface],
                  ),
          ),
          child: Padding(
            padding: EdgeInsets.symmetric(horizontal: gutter),
            child: AnimatedSwitcher(
              duration: duration,
              switchInCurve: const Interval(.5, 1, curve: Curves.easeOut),
              switchOutCurve: const Interval(.5, 1, curve: Curves.easeIn),
              child: pinned
                  ? Row(
                      key: const ValueKey('bar'),
                      spacing: 8,
                      children: [
                        Expanded(
                          child: IeyInk(
                            onTap: top,
                            borderRadius: BorderRadius.circular(22),
                            child: SizedBox(
                              height: 48,
                              child: Row(
                                spacing: 8,
                                children: [
                                  Artwork(
                                    artist.portrait ?? artist.cover,
                                    size: 34,
                                    radius: 17,
                                  ),
                                  Expanded(
                                    child: MovingLabel(
                                      artist.title,
                                      hoverOnly: true,
                                      style: t.textTheme.titleMedium,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ),
                        IeyMenuAnchor(
                          menuChildren: [
                            for (final item in ArtistSection.values)
                              MenuItemButton(
                                onPressed: () => select(item),
                                child: Text(item.label),
                              ),
                          ],
                          builder: (context, menu, _) {
                            final showLabel =
                                MediaQuery.sizeOf(context).width >= 400 * scale;
                            return Tooltip(
                              message: '切换分区',
                              child: TextButton(
                                style: TextButton.styleFrom(
                                  minimumSize: const Size(48, 48),
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 10,
                                  ),
                                ),
                                onPressed: menu.isOpen ? menu.close : menu.open,
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    if (showLabel)
                                      Text(active.label, maxLines: 1),
                                    Icon(Glyph.down, size: showLabel ? 16 : 24),
                                  ],
                                ),
                              ),
                            );
                          },
                        ),
                      ],
                    )
                  : Align(
                      key: const ValueKey('tabs'),
                      alignment: Alignment.centerLeft,
                      child: LayoutBuilder(
                        builder: (_, box) {
                          final tight = box.maxWidth < 290 * scale;
                          return SingleChildScrollView(
                            scrollDirection: Axis.horizontal,
                            child: Row(
                              spacing: tight ? 2 : 8,
                              children: [
                                for (final tab in ArtistSection.values)
                                  Semantics(
                                    selected: tab == active,
                                    button: true,
                                    child: IeyInk(
                                      onTap: () => select(tab),
                                      borderRadius: BorderRadius.circular(10),
                                      child: Padding(
                                        padding: EdgeInsets.symmetric(
                                          horizontal: tight ? 4 : 8,
                                        ),
                                        child: Column(
                                          mainAxisSize: MainAxisSize.min,
                                          children: [
                                            ConstrainedBox(
                                              constraints: const BoxConstraints(
                                                minHeight: 44,
                                              ),
                                              child: Center(
                                                child: Text(
                                                  tab.label,
                                                  style:
                                                      (tight
                                                              ? t
                                                                    .textTheme
                                                                    .titleMedium
                                                              : t
                                                                    .textTheme
                                                                    .titleLarge)
                                                          ?.copyWith(
                                                            color: tab == active
                                                                ? c.onSurface
                                                                : c.onSurfaceVariant,
                                                          ),
                                                ),
                                              ),
                                            ),
                                            SpringProgress(
                                              active: tab == active,
                                              spring:
                                                  Springs.expressiveFastSpatial,
                                              rebound: true,
                                              builder: (_, t, _) => Container(
                                                width: math.max(0, 34 * t),
                                                height: 4,
                                                decoration: BoxDecoration(
                                                  color: c.primary,
                                                  borderRadius:
                                                      BorderRadius.circular(2),
                                                ),
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                    ),
                                  ),
                              ],
                            ),
                          );
                        },
                      ),
                    ),
            ),
          ),
        ),
      ),
    );
  }

  @override
  bool shouldRebuild(_ArtistTabs old) =>
      active != old.active ||
      panel != old.panel ||
      artist != old.artist ||
      scale != old.scale ||
      reduced != old.reduced ||
      gutter != old.gutter;
}

class _Section extends StatefulWidget {
  const _Section({
    super.key,
    required this.browser,
    required this.artist,
    required this.section,
    required this.source,
    required this.gutter,
    required this.outer,
  });
  final ArtistBrowse browser;
  final ArtistInfo artist;
  final ArtistSection section;
  final PlaySource source;
  final double gutter;
  final ScrollController outer;
  @override
  State<_Section> createState() => _SectionState();
}

class _SectionState extends State<_Section> {
  final anchor = TrackScroll();
  @override
  void dispose() {
    anchor.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final section = widget.section, browser = widget.browser;
    final albums = section == ArtistSection.albums,
        all = section == ArtistSection.all;
    final CatalogPage<Object>? page = albums
        ? browser.releases
        : all
        ? browser.songs
        : null;
    final songs = all ? browser.songs.items : widget.artist.songs;
    final w = Workspace.of(context);
    final source = all
        ? PlaySource('artist_songs', widget.artist.title, {'id': browser.id})
        : widget.source;
    final scale = math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
    return ListenableBuilder(
      listenable: page ?? w.player,
      builder: (context, _) {
        return LayoutBuilder(
          builder: (context, box) {
            final width = box.maxWidth - 2 * widget.gutter;
            final columns = albums
                ? ((width + 16) / (165 * scale + 16)).floor().clamp(
                    width >= 296 ? 2 : 1,
                    6,
                  )
                : width >= 680 * scale
                ? 2
                : 1;
            final count = albums ? browser.releases.items.length : songs.length;
            final rows = (count + columns - 1) ~/ columns;
            if (section == browser.active &&
                !albums &&
                w.entry?.locate != null) {
              if (songs.isNotEmpty) {
                WidgetsBinding.instance.addPostFrameCallback((_) {
                  final controller = widget.outer;
                  if (mounted && controller.hasClients) {
                    controller.jumpTo(controller.position.maxScrollExtent);
                  }
                });
                anchor.locate(
                  w.entry,
                  songs,
                  columns: columns,
                  more: all && !browser.songs.complete,
                );
              }
              if (all &&
                  w.entry?.locate != null &&
                  !browser.songs.busy &&
                  browser.songs.error == null) {
                WidgetsBinding.instance.addPostFrameCallback((_) {
                  if (mounted) browser.songs.loadMore();
                });
              }
            }
            return CustomScrollView(
              primary: true,
              key: PageStorageKey(section),
              slivers: [
                SliverOverlapInjector(
                  handle: NestedScrollView.sliverOverlapAbsorberHandleFor(
                    context,
                  ),
                ),
                SliverPadding(
                  padding: EdgeInsets.fromLTRB(
                    widget.gutter,
                    0,
                    widget.gutter,
                    PageInsets.gutter(context) + PageInsets.bottom(context),
                  ),
                  sliver: SliverList.builder(
                    key: anchor.rowsKey,
                    itemCount:
                        rows +
                        (count == 0 || page != null && !page.complete ? 1 : 0),
                    itemBuilder: (context, row) {
                      if (row == rows) {
                        if (page == null) return const Notice('暂无热门歌曲');
                        if (page.complete) {
                          return Notice(albums ? '暂无专辑' : '暂无歌曲');
                        }
                        if (page.error != null) {
                          return Notice(
                            '加载失败',
                            action: '重试',
                            onTap: page.loadMore,
                          );
                        }
                        return PageEnd(
                          key: ValueKey(page.offset),
                          load: page.loadMore,
                        );
                      }
                      if (albums) {
                        final start = row * columns;
                        return Padding(
                          padding: const EdgeInsets.only(bottom: 20),
                          child: AlbumGalleryRow(
                            browser.releases.items.sublist(
                              start,
                              math.min(count, start + columns),
                            ),
                            columns,
                          ),
                        );
                      }
                      return Padding(
                        padding: const EdgeInsets.only(bottom: 2),
                        child: Row(
                          spacing: 16,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            for (
                              int i = row * columns;
                              i < (row + 1) * columns;
                              i++
                            )
                              Expanded(
                                child: i >= count
                                    ? const SizedBox.shrink()
                                    : TrackRow(
                                        songs,
                                        i,
                                        source,
                                        style: RowStyle.artist,
                                        subtitle:
                                            songs[i].title
                                                    .trim()
                                                    .toLowerCase() ==
                                                songs[i].album
                                                    .trim()
                                                    .toLowerCase()
                                            ? ''
                                            : songs[i].album,
                                      ),
                              ),
                          ],
                        ),
                      );
                    },
                  ),
                ),
              ],
            );
          },
        );
      },
    );
  }
}
