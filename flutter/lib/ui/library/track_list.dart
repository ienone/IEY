import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../../core/track_view.dart';
import '../account/login_cover.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/scrolling_bars.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';
import 'collection_accents.dart';
import 'collection_frame.dart';
import 'track_row.dart';
import 'track_scroll.dart';
import 'track_tools.dart';

class TrackList extends StatefulWidget {
  const TrackList({
    super.key,
    required this.title,
    required this.rows,
    required this.player,
    required this.empty,
    this.days = const {},
    this.header,
    this.footer,
    this.labels,
    this.refresh,
    this.sourceArgs,
    this.actions = const [],
  });

  final String title;
  final List<Track> rows;
  final Map<int, DateTime> days;
  final Player player;
  final Widget empty;
  final Widget? header, footer;
  final List<Widget> actions;
  final List<String>? labels;
  final VoidCallback? refresh;
  final Json? sourceArgs;

  @override
  State<TrackList> createState() => _TrackListState();
}

String _historyDay(DateTime? day, DateTime today) {
  if (day == null) return '其他播放记录';
  if (day == today) return '今天';
  if (day == DateTime(today.year, today.month, today.day - 1)) return '昨天';
  return '${day.year == today.year ? '' : '${day.year}年'}${day.month}月${day.day}日';
}

class _TrackListState extends State<TrackList> {
  final scroll = TrackScroll();
  late final collapse = HeaderProgress(scroll);
  late final TrackView view;
  late final bool ownsView;
  List<Track>? last;
  int duration = 0;

  @override
  void initState() {
    super.initState();
    final entry = context.getInheritedWidgetOfExactType<Workspace>()!.entry;
    ownsView = entry == null;
    view = entry?.remember(TrackView.new) ?? TrackView();
    final locate = entry?.locate;
    if (locate != null) {
      if (locate.filter.isEmpty) {
        view.close();
      } else {
        view.restore(locate.filter);
      }
    }
    view.show(widget.rows);
  }

  @override
  void didUpdateWidget(TrackList oldWidget) {
    super.didUpdateWidget(oldWidget);
    view.show(widget.rows);
  }

  @override
  void dispose() {
    if (ownsView) view.dispose();
    collapse.dispose();
    scroll.dispose();
    super.dispose();
  }

  void top() {
    if (scroll.hasClients) scroll.jumpTo(0);
  }

  void edit(bool open) {
    if (view.query.trim().isNotEmpty) top();
    view.set(text: '', open: open);
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context),
        theme = Theme.of(context),
        c = theme.colorScheme;
    final kind = w.page.kind, player = widget.player;
    final liked = kind == 'likes', recent = kind == 'recent';
    if ((liked || kind == 'cloud' || kind == 'smart') && w.session.id == null) {
      return GuestCollection(widget.title);
    }
    final original = liked
        ? '收藏顺序'
        : recent
        ? '最近优先'
        : '默认顺序';
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    final fromDevice = recent && w.session.id == null;
    final local = fromDevice && Prefs.of(context).persistent;
    final today = w.daily?.today ?? calendarDay(DateTime.now());
    return ListenableBuilder(
      listenable: view,
      builder: (context, _) {
        final rows = view.rows, editing = view.opened, ready = rows.isNotEmpty;
        if (!identical(last, rows)) {
          duration = rows.fold<int>(0, (sum, s) => sum + s.duration) ~/ 1000;
          last = rows;
        }
        if (!view.sorting && widget.rows.isNotEmpty) {
          scroll.locate(w.entry, rows);
        }
        final origin = PlaySource(
          kind,
          widget.title,
          Json.of(widget.sourceArgs ?? w.page.args),
          view.identity,
        );
        final filtered = view.query.trim().isNotEmpty;
        final count = filtered
            ? '找到 ${rows.length} 首'
            : '${widget.rows.length} 首';
        final detail = [
          if (fromDevice) local ? '本机记录' : '本次使用',
          if (!view.sorting) count,
          if (duration > 0) listeningDuration(duration),
        ].join('　');
        final dates = widget.days;
        final dated = dates.isNotEmpty && view.order == TrackOrder.original;
        final resume = player.owns(origin);
        final heart = liked && !editing
            ? w.session.heartSource(player.track)
            : null;
        final canShuffle =
            rows.length > 1 && kind != 'fm' && player.roomSelect == null;
        Widget play({bool small = false, double width = double.infinity}) =>
            CollectionPlayback(
              play: () => player.fromSource(origin, rows),
              shuffle: small || !canShuffle
                  ? null
                  : () => player.fromSource(origin, rows, shuffle: true),
              filtered: filtered,
              resume: resume,
              playing: resume && player.playing,
              available: small ? 0 : width,
            );
        Widget controls() => LayoutBuilder(
          builder: (context, box) {
            final limited = box.maxWidth < 260 * scale;
            return Wrap(
              spacing: 6,
              runSpacing: 6,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                play(
                  width:
                      box.maxWidth -
                      (heart == null
                          ? 0
                          : limited
                          ? 52
                          : 136 * scale),
                ),
                if (heart != null)
                  Builder(
                    builder: (context) {
                      void start() => w.go('smart', '心动模式', heart);
                      const icon = Icon(Glyph.heart, size: 18);
                      if (limited) {
                        return IconButton.filledTonal(
                          tooltip: '心动模式',
                          onPressed: start,
                          icon: icon,
                        );
                      }
                      return FilledButton.tonalIcon(
                        onPressed: start,
                        icon: icon,
                        label: const Text('心动模式'),
                        style: FilledButton.styleFrom(
                          minimumSize: const Size(40, 48),
                          padding: const EdgeInsets.symmetric(horizontal: 14),
                        ),
                      );
                    },
                  ),
              ],
            );
          },
        );
        return LayoutBuilder(
          builder: (context, box) {
            final banner =
                (liked || recent || kind == 'smart') &&
                !editing &&
                box.maxHeight >= 490;
            final compact = box.maxWidth < 600 * scale;
            final wide =
                box.maxWidth - 2 * PageInsets.gutter(context, box.maxWidth) >=
                780 * scale;
            final titleStyle = compact
                ? theme.textTheme.headlineSmall
                : theme.textTheme.headlineLarge;
            final artSize = compact ? 64.0 : 116.0;
            final hasSongs = widget.rows.isNotEmpty;
            return CollectionFrame(
              controller: scroll,
              title: widget.title,
              cover: null,
              dock: banner,
              banner: banner && ready ? collapse : null,
              emblem: banner ? _Emblem(recent) : null,
              collapsedAction: banner && ready ? play(small: true) : null,
              filter: editing
                  ? TrackTools(
                      view,
                      original: original,
                      changed: top,
                      close: () => edit(false),
                      hint: '查找歌名、歌手或专辑',
                    )
                  : null,
              actions: [
                ...widget.actions,
                if (hasSongs) ...[
                  QuietIconButton(
                    tooltip: '在列表中查找',
                    onPressed: () => edit(true),
                    icon: const Icon(Glyph.search),
                  ),
                  TrackSortMenu(view, original: original, changed: top),
                ],
              ],
              content: (slot, gutter) {
                Widget heading({bool colored = false}) => Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: colored ? 8 : 0,
                  children: [
                    if (!editing)
                      Text(
                        widget.title,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: titleStyle?.copyWith(
                          color: colored ? c.onPrimaryContainer : c.onSurface,
                        ),
                      ),
                    if (hasSongs && detail.isNotEmpty)
                      Text(
                        detail,
                        style: theme.textTheme.bodyMedium?.copyWith(
                          color: colored
                              ? c.onPrimaryContainer
                              : c.onSurfaceVariant,
                        ),
                      ),
                    if (ready && !(compact && colored) && !editing) ...[
                      if (!colored) const SizedBox(height: 12),
                      controls(),
                    ],
                  ],
                );
                Widget hero() => Column(
                  key: collapse.first,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Material(
                      color: c.primaryContainer,
                      borderRadius: BorderRadius.circular(28),
                      child: Padding(
                        padding: EdgeInsets.all(compact ? 14 : 20),
                        child: Row(
                          spacing: compact ? 12 : 20,
                          children: [
                            SizedBox.square(key: slot, dimension: artSize),
                            Expanded(child: heading(colored: true)),
                            if (wide && hasSongs)
                              CollectionAccents(
                                widget.rows,
                                count: 2,
                                size: artSize,
                                spacing: 20,
                              ),
                          ],
                        ),
                      ),
                    ),
                    if (compact && ready) ...[
                      const SizedBox(height: 16),
                      controls(),
                    ],
                    const SizedBox(height: 14),
                  ],
                );
                return Padding(
                  padding: EdgeInsets.symmetric(horizontal: gutter),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      if (editing)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 8),
                          child: Row(
                            spacing: 6,
                            children: [
                              Expanded(child: heading()),
                              ...widget.actions,
                              if (ready)
                                play(width: compact ? 0 : box.maxWidth * .4),
                            ],
                          ),
                        )
                      else if (!banner)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 16),
                          child: heading(),
                        ),
                      if (widget.header != null) widget.header!,
                      Expanded(
                        child: CustomScrollView(
                          controller: scroll,
                          key: PageStorageKey(('tracks', kind)),
                          slivers: [
                            if (banner) SliverToBoxAdapter(child: hero()),
                            if (!ready)
                              SliverToBoxAdapter(
                                child: Padding(
                                  padding: const EdgeInsets.symmetric(
                                    vertical: 8,
                                  ),
                                  child: view.sorting
                                      ? const LoadingTracks('正在整理曲目')
                                      : hasSongs && filtered
                                      ? const Notice('没有匹配的曲目')
                                      : widget.empty,
                                ),
                              )
                            else
                              SliverList.builder(
                                key: scroll.rowsKey,
                                itemCount: rows.length,
                                itemBuilder: (_, i) {
                                  final day = dates[rows[i].historyId];
                                  final first =
                                      i == 0 ||
                                      dated &&
                                          day != dates[rows[i - 1].historyId];
                                  final end =
                                      i == rows.length - 1 ||
                                      dated &&
                                          day != dates[rows[i + 1].historyId];
                                  final row = TrackRow(
                                    rows,
                                    i,
                                    origin,
                                    first: first,
                                    last: end,
                                    label: widget.labels?[view.slots?[i] ?? i],
                                    refresh: widget.refresh,
                                    wideAt: 780,
                                    titleFlex: 56,
                                  );
                                  if (!dated || !first) return row;
                                  return Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Padding(
                                        padding: const EdgeInsets.fromLTRB(
                                          10,
                                          10,
                                          0,
                                          6,
                                        ),
                                        child: Text(
                                          _historyDay(day, today),
                                          style: theme.textTheme.titleSmall
                                              ?.copyWith(color: c.tertiary),
                                        ),
                                      ),
                                      row,
                                    ],
                                  );
                                },
                              ),
                            if (!filtered && widget.footer != null)
                              SliverToBoxAdapter(child: widget.footer),
                            SliverToBoxAdapter(
                              child: SizedBox(
                                height: gutter + PageInsets.bottom(context),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                );
              },
            );
          },
        );
      },
    );
  }
}

class _Emblem extends StatelessWidget {
  const _Emblem(this.recent);
  final bool recent;
  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: c.primary,
        borderRadius: BorderRadius.circular(164 * .32)
            .copyWith(bottomLeft: const Radius.circular(164 * .1)),
      ),
      child: Center(
        child: Icon(
          recent ? Glyph.history : Glyph.heart,
          size: 164 * .52,
          color: c.onPrimary,
        ),
      ),
    );
  }
}
