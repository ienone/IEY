import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/player.dart';
import '../account/login.dart';
import '../design/glyph.dart';
import '../design/iey_menu.dart';
import '../design/scrolling_bars.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../library/collection_accents.dart';
import '../library/track_row.dart';
import '../library/track_scroll.dart';
import '../library/track_tools.dart';
import '../shell/workspace.dart';

String _date(DateTime day) => '${day.month}月${day.day}日';
String _weekday(DateTime day) => '周${'一二三四五六日'[day.weekday - 1]}';

class _EditionVisit {
  _EditionVisit(this.today, this.selected);
  DateTime today;
  DateTime? selected;
  bool opened = false;
}

class DailyPage extends StatefulWidget {
  const DailyPage(this.feed, {super.key});
  final DailySelections feed;
  @override
  State<DailyPage> createState() => _DailyState();
}

class _DailyState extends State<DailyPage> with RestoreSongLocation {
  late final _EditionVisit visit;
  final archive = IeyMenuController();
  DailySelections get feed => widget.feed;

  @override
  void initState() {
    super.initState();
    final w = context.getInheritedWidgetOfExactType<Workspace>()!;
    final date = (w.page.args as DailyDate?)?.date;
    visit = w.entry!.remember(
      () => _EditionVisit(
        feed.today,
        date == null ? null : DateTime.tryParse(date),
      ),
    );
    if (visit.today != feed.today || feed.guest) {
      visit.today = feed.today;
      visit.selected = null;
    }
    if (w.page.kind == 'dates' && !feed.guest && !visit.opened) {
      visit.opened = true;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) archive.open();
      });
    }
  }

  @override
  void restoreLocation(Destination page, SongLocation target) {
    final date = (page.args as DailyDate?)?.date;
    visit.selected = feed.guest || date == null
        ? null
        : DateTime.tryParse(date);
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), selected = visit.selected;
    final title = feed.guest
        ? '推荐新歌'
        : selected == null
        ? '每日推荐'
        : '往期推荐';
    final date = feed.guest ? null : selected ?? feed.today;
    final source = selected == null
        ? PlaySource('daily', title)
        : PlaySource('past', title, DailyDate(dateKey(selected)));
    return LayoutBuilder(
      builder: (context, box) {
        final gutter = PageInsets.gutter(context, box.maxWidth);
        final width = (box.maxWidth - gutter * 2) / layoutTextScale(context);
        return _Edition(
          gutter: gutter,
          key: ValueKey(date),
          date: date,
          source: source,
          width: width,
          data: feed.read(selected),
          retry: () => setState(() => feed.retry(selected)),
          action: feed.guest
              ? TextButton(
                  onPressed: () => login(context, w.session),
                  child: const Text('登录看每日推荐'),
                )
              : IeyMenuAnchor(
                  controller: archive,
                  style: MenuStyle(
                    maximumSize: const WidgetStatePropertyAll(Size(310, 360)),
                    shape: WidgetStatePropertyAll(
                      RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(20),
                      ),
                    ),
                  ),
                  menuChildren: [
                    ConstrainedBox(
                      constraints: const BoxConstraints(minWidth: 190),
                      child: _Dates(feed, selected, (value) {
                        archive.close();
                        if (selected != value) {
                          setState(() => visit.selected = value);
                        }
                      }),
                    ),
                  ],
                  builder: (_, menu, _) => TextButton.icon(
                    style: TextButton.styleFrom(
                      minimumSize: const Size(48, 48),
                    ),
                    onPressed: menu.isOpen ? menu.close : menu.open,
                    icon: const Icon(Glyph.history, size: 18),
                    label: Text(selected == null ? '往期推荐' : '选择日期'),
                  ),
                ),
        );
      },
    );
  }
}

class _Dates extends StatefulWidget {
  const _Dates(this.feed, this.selected, this.choose);
  final DailySelections feed;
  final DateTime? selected;
  final ValueChanged<DateTime?> choose;
  @override
  State<_Dates> createState() => _DatesState();
}

class _DatesState extends State<_Dates> {
  late Future<List<DateTime>> dates = widget.feed.dates();

  Widget item(DateTime? date) => ChoiceMenuItem(
    closeOnActivate: false,
    selected: widget.selected == date,
    onPressed: () => widget.choose(date),
    label: date == null ? '今天' : '${_date(date)}  ${_weekday(date)}',
  );
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: dates,
    builder: (context, snapshot) => Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        item(null),
        const Divider(),
        for (final day in snapshot.data ?? const <DateTime>[]) item(day),
        if (snapshot.data?.isNotEmpty != true)
          MenuItemButton(
            closeOnActivate: false,
            onPressed: snapshot.hasError
                ? () => setState(() => dates = widget.feed.dates(refresh: true))
                : null,
            child: Text(
              snapshot.hasError
                  ? '日期加载失败，重试'
                  : snapshot.hasData
                  ? '暂无往期推荐'
                  : '正在加载日期',
            ),
          ),
      ],
    ),
  );
}

class _Edition extends StatefulWidget {
  const _Edition({
    super.key,
    required this.date,
    required this.data,
    required this.source,
    required this.action,
    required this.width,
    required this.gutter,
    required this.retry,
  });
  final DateTime? date;
  final Future<DailyEdition> data;
  final PlaySource source;
  final Widget action;
  final double width, gutter;
  final VoidCallback retry;
  @override
  State<_Edition> createState() => _EditionState();
}

class _EditionState extends State<_Edition> {
  final scroll = TrackScroll();
  late final collapse = HeaderProgress(scroll);
  @override
  void dispose() {
    collapse.dispose();
    scroll.dispose();
    super.dispose();
  }

  Widget bar(BuildContext context, Widget? labels) {
    final progress = collapse.value;
    final reveal = scrollEase((progress - .24) / .66);
    return Container(
      color: scrollTint(Theme.of(context).colorScheme)
          .withValues(alpha: progress),
      constraints: const BoxConstraints(minHeight: 56),
      padding: EdgeInsets.symmetric(horizontal: widget.gutter, vertical: 4),
      child: Row(
        spacing: 6,
        children: [
          Expanded(child: ArrivingTitle(reveal, child: labels!)),
          widget.action,
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final source = widget.source;
    final style = Theme.of(context);
    final wide = widget.width >= 760;
    return Column(
      children: [
        ListenableBuilder(
          listenable: collapse,
          builder: bar,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                source.title,
                style: style.textTheme.titleMedium,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              if (widget.date case final day?)
                Text(
                  _date(day),
                  style: style.textTheme.bodySmall?.copyWith(
                    color: style.colorScheme.onSurfaceVariant,
                  ),
                ),
            ],
          ),
        ),
        Expanded(
          child: Padding(
            padding: EdgeInsets.symmetric(horizontal: widget.gutter),
            child: FutureBuilder(
              future: widget.data,
              builder: (context, snap) {
                final edition = snap.data;
                final songs = edition?.songs ?? const <Track>[];
                if (edition != null) scroll.locate(w.entry, songs);
                return collapse.track(
                  CustomScrollView(
                    controller: scroll,
                    key: PageStorageKey(('daily', widget.date)),
                    slivers: [
                      SliverToBoxAdapter(
                        child: Padding(
                          key: collapse.first,
                          padding: EdgeInsets.only(bottom: wide ? 18 : 10),
                          child: _Cover(
                            edition,
                            source,
                            widget.date,
                            widget.width,
                          ),
                        ),
                      ),
                      if (songs.isNotEmpty)
                        SliverList.builder(
                          key: scroll.rowsKey,
                          itemCount: songs.length,
                          itemBuilder: (_, i) => TrackRow(
                            songs,
                            i,
                            source,
                            reason: edition!.reasons[songs[i].id],
                            titleFlex: 56,
                            wideAt: 760,
                          ),
                        )
                      else
                        SliverToBoxAdapter(
                          child: snap.hasError
                              ? Notice(
                                  source.kind == 'past'
                                      ? '往期推荐加载失败'
                                      : '暂时无法加载推荐',
                                  action: '重试',
                                  onTap: widget.retry,
                                )
                              : edition == null
                              ? const Busy()
                              : const Notice('当天没有推荐曲目'),
                        ),
                      SliverToBoxAdapter(
                        child: SizedBox(
                          height:
                              PageInsets.gutter(context) +
                              PageInsets.bottom(context),
                        ),
                      ),
                    ],
                  ),
                );
              },
            ),
          ),
        ),
      ],
    );
  }
}

class _Cover extends StatelessWidget {
  const _Cover(this.edition, this.source, this.date, this.width);
  final DailyEdition? edition;
  final PlaySource source;
  final DateTime? date;
  final double width;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme, text = t.textTheme;
    final player = Workspace.listening(context).player,
        owns = player.owns(source);
    final songs = edition?.songs ?? const <Track>[];
    final wide = width >= 760, tight = width < 268;
    final gap = wide ? 22.0 : 14.0;
    final actions = LayoutBuilder(
      builder: (context, box) => CollectionPlayback(
        available: box.maxWidth,
        play: songs.isEmpty && !owns
            ? null
            : () => player.fromSource(source, songs),
        shuffle: songs.length > 1 && player.roomSelect == null
            ? () => player.fromSource(source, songs, shuffle: true)
            : null,
        resume: owns,
        playing: owns && player.playing,
      ),
    );
    return Material(
      color: c.primaryContainer,
      borderRadius: const BorderRadius.only(
        topLeft: Radius.circular(30),
        topRight: Radius.circular(30),
        bottomLeft: Radius.circular(10),
        bottomRight: Radius.circular(30),
      ),
      child: Padding(
        padding: EdgeInsets.all(wide ? 20 : 14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          spacing: 12,
          children: [
            Row(
              spacing: gap,
              children: [
                if (!tight && date != null)
                  Container(
                    padding: EdgeInsets.symmetric(
                      horizontal: wide ? 22 : 12,
                      vertical: 10,
                    ),
                    decoration: BoxDecoration(
                      color: c.tertiary,
                      borderRadius: const BorderRadius.only(
                        topLeft: Radius.circular(18),
                        topRight: Radius.circular(18),
                        bottomLeft: Radius.circular(7),
                        bottomRight: Radius.circular(26),
                      ),
                    ),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(
                          '${date!.month} 月',
                          style: text.labelLarge?.copyWith(color: c.onTertiary),
                        ),
                        Text(
                          date!.day.toString().padLeft(2, '0'),
                          style: (wide ? text.displayLarge : text.displaySmall)
                              ?.copyWith(
                                fontWeight: FontWeight.bold,
                                fontFeatures: const [
                                  FontFeature.tabularFigures(),
                                ],
                                color: c.onTertiary,
                              ),
                        ),
                        Text(
                          _weekday(date!),
                          style: text.labelMedium?.copyWith(
                            color: c.onTertiary,
                          ),
                        ),
                      ],
                    ),
                  ),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    spacing: 6,
                    children: [
                      if (tight && date != null)
                        Text(
                          '${_date(date!)}　${_weekday(date!)}',
                          style: text.labelMedium?.copyWith(
                            color: c.onPrimaryContainer,
                          ),
                        ),
                      Text(
                        source.title,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style:
                            (wide
                                    ? text.displaySmall
                                    : tight
                                    ? text.titleLarge
                                    : text.headlineMedium)
                                ?.copyWith(color: c.onPrimaryContainer),
                      ),
                      if (songs.isNotEmpty)
                        Text(
                          '${songs.length} 首　${listeningDuration(edition!.seconds)}',
                          maxLines: 2,
                          style: text.bodyMedium?.copyWith(
                            color: c.onPrimaryContainer,
                          ),
                        ),
                      if (!tight) actions,
                    ],
                  ),
                ),
                if (width >= 455 && songs.isNotEmpty)
                  CollectionAccents(
                    songs,
                    count: wide ? 2 : 1,
                    size: wide ? 124 : 104,
                    spacing: gap,
                    link: true,
                  ),
              ],
            ),
            if (tight) actions,
          ],
        ),
      ),
    );
  }
}
