import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/daily.dart';
import '../../core/personal.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../account/login_cover.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/moving_label.dart';
import '../design/scrolling_bars.dart';
import '../design/shelf.dart';
import '../design/text_scale.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';
import 'track_row.dart';
import 'track_scroll.dart';

DateTime _after(DateTime day, int n) =>
    DateTime(day.year, day.month, day.day + n);
DateTime _monday(DateTime day) => _after(day, 1 - day.weekday);

class _StatsVisit {
  _StatsVisit(this.week);
  bool week;
}

class ListeningStatsPage extends StatefulWidget {
  const ListeningStatsPage({super.key});
  @override
  State<ListeningStatsPage> createState() => _StatsState();
}

class _StatsState extends State<ListeningStatsPage> with RestoreSongLocation {
  final weekly = TrackScroll(), lifetime = TrackScroll();
  late final weekHeader = HeaderProgress(weekly);
  late final allHeader = HeaderProgress(lifetime);
  late final _StatsVisit visit;
  @override
  void initState() {
    super.initState();
    final w = context.getInheritedWidgetOfExactType<Workspace>()!;
    visit = w.entry!.remember(
      () => _StatsVisit((w.page.args as ListenPeriod?)?.week ?? true),
    );
  }

  @override
  void restoreLocation(Destination page, SongLocation target) {
    visit.week = (page.args as ListenPeriod?)?.week ?? true;
  }

  @override
  void dispose() {
    weekHeader.dispose();
    allHeader.dispose();
    weekly.dispose();
    lifetime.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), session = w.session;
    final day = w.daily?.today ?? calendarDay(DateTime.now()),
        guest = session.id == null;
    final week = guest || visit.week;
    final scroll = week ? weekly : lifetime;
    final t = Theme.of(context), c = t.colorScheme;
    final scale = layoutTextScale(context);
    final source = PlaySource('record', '听歌统计', ListenPeriod(week));
    final title = Text('歌曲播放排行', style: t.textTheme.titleLarge);
    final period = ConnectedChoices<bool>(
      choices: const {true: '最近 7 天', false: '全部时间'},
      selected: week,
      onSelect: (v) => setState(() => visit.week = v),
    );
    return LayoutBuilder(
      builder: (context, box) {
        final side = PageInsets.gutter(context, box.maxWidth);
        final collapse = week ? weekHeader : allHeader;
        final bar = scrollTint(c);
        final wide = box.maxWidth - 2 * side >= 780 * scale;
        final padding = EdgeInsets.symmetric(horizontal: side);
        return FutureBuilder(
          key: ValueKey((day, week)),
          future: guest ? null : session.music.ranking(day, week),
          builder: (context, snap) {
            final ranking = snap.data;
            final songs = ranking?.songs;
            final artists = ranking?.artists ?? const <RankingArtist>[];
            if (songs != null) scroll.locate(w.entry, songs);
            final artistList = Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 8,
              children: [
                Padding(
                  padding: const EdgeInsets.only(bottom: 4),
                  child: Text(
                    week ? '最近 7 天　上榜歌手' : '全部时间　上榜歌手',
                    style: t.textTheme.titleMedium,
                  ),
                ),
                for (final artist in artists)
                  IeyInk(
                    onTap: () =>
                        w.go('artist', artist.name, MediaRef(artist.id)),
                    borderRadius: BorderRadius.circular(12),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 8,
                        vertical: 4,
                      ),
                      child: Row(
                        spacing: 8,
                        children: [
                          FutureBuilder(
                            future: session.music.portrait(artist.id),
                            builder: (_, snap) =>
                                AccountAvatar(snap.data, size: 40),
                          ),
                          Expanded(
                            child: MovingLabel(
                              artist.name,
                              style: t.textTheme.titleSmall,
                              hoverOnly: true,
                            ),
                          ),
                          Text(
                            '${artist.songs} 首上榜',
                            style: t.textTheme.bodySmall?.copyWith(
                              color: c.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
              ],
            );
            const chart = ListeningWeek();
            const login = LoginCover(title: '歌曲播放排行');
            final summary = wide && (guest || artists.isNotEmpty)
                ? Material(
                    color: guest ? Colors.transparent : c.surfaceContainer,
                    borderRadius: BorderRadius.circular(24),
                    child: Row(
                      spacing: guest ? 24 : 0,
                      children: [
                        const Expanded(flex: 112, child: chart),
                        Expanded(
                          flex: 100,
                          child: guest
                              ? const SizedBox(height: 225, child: login)
                              : Padding(
                                  padding: const EdgeInsets.all(20),
                                  child: artistList,
                                ),
                        ),
                      ],
                    ),
                  )
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    spacing: 18,
                    children: [
                      chart,
                      if (guest)
                        login
                      else ...[
                        if (artists.isNotEmpty) artistList,
                        if (!wide) title,
                      ],
                    ],
                  );
            return Column(
              children: [
                ListenableBuilder(
                  listenable: collapse,
                  builder: (context, _) {
                    final p = collapse.value;
                    return Container(
                      width: double.infinity,
                      alignment: Alignment.centerLeft,
                      constraints: const BoxConstraints(minHeight: 56),
                      color: bar.withValues(alpha: p),
                      padding: EdgeInsets.symmetric(
                        horizontal: side,
                        vertical: 8,
                      ),
                      child: Text(
                        '听歌统计',
                        style: TextStyle.lerp(
                          t.textTheme.headlineLarge,
                          t.textTheme.titleMedium,
                          p,
                        ),
                      ),
                    );
                  },
                ),
                Expanded(
                  child: collapse.track(
                    CustomScrollView(
                      key: PageStorageKey(('ranking', week)),
                      controller: scroll,
                      slivers: [
                        SliverToBoxAdapter(
                          child: Padding(
                            key: collapse.first,
                            padding: EdgeInsets.fromLTRB(side, 0, side, 8),
                            child: summary,
                          ),
                        ),
                        if (!guest) ...[
                          PinnedHeaderSliver(
                            child: ListenableBuilder(
                              listenable: collapse,
                              builder: (_, child) => ColoredBox(
                                color: Color.lerp(
                                  c.surface,
                                  bar,
                                  collapse.value,
                                )!,
                                child: child!,
                              ),
                              child: Padding(
                                padding: EdgeInsets.symmetric(
                                  horizontal: side,
                                  vertical: 6,
                                ),
                                child: wide
                                    ? Row(
                                        mainAxisAlignment:
                                            MainAxisAlignment.spaceBetween,
                                        children: [
                                          title,
                                          SizedBox(width: 280, child: period),
                                        ],
                                      )
                                    : period,
                              ),
                            ),
                          ),
                          if (songs == null || songs.isEmpty)
                            SliverToBoxAdapter(
                              child: snap.hasError
                                  ? Notice(
                                      '听歌排行加载失败',
                                      action: '重试',
                                      onTap: () => setState(
                                        () => session.music.ranking(
                                          day,
                                          week,
                                          refresh: true,
                                        ),
                                      ),
                                    )
                                  : songs == null
                                  ? Padding(
                                      padding: padding,
                                      child: const LoadingTracks('正在读取听歌排行'),
                                    )
                                  : const Notice('这个时段还没有上榜歌曲'),
                            )
                          else
                            SliverPadding(
                              padding: padding,
                              sliver: SliverList.builder(
                                key: scroll.rowsKey,
                                itemCount: songs.length,
                                itemBuilder: (_, i) => TrackRow(
                                  songs,
                                  i,
                                  source,
                                  plays: ranking!.counts[i],
                                ),
                              ),
                            ),
                        ],
                        const PageEndSpace(),
                      ],
                    ),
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

class _WeekVisit {
  int ago = 0;
  int? selected;
  DateTime? date;
}

class ListeningWeek extends StatefulWidget {
  const ListeningWeek({super.key, this.compact = false});
  final bool compact;
  @override
  State<ListeningWeek> createState() => _WeekState();
}

class _WeekState extends State<ListeningWeek> {
  static const days = '一二三四五六日';
  late final state = context
      .getInheritedWidgetOfExactType<Workspace>()!
      .entry!
      .remember(_WeekVisit.new);
  void move(int count) => setState(() {
    state.ago += count;
    state.selected = null;
  });

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: Prefs.of(context).statistics,
    builder: (context, _) => _content(context),
  );

  Widget _content(BuildContext context) {
    final w = Workspace.of(context), prefs = Prefs.of(context);
    final t = Theme.of(context), c = t.colorScheme;
    final date = w.daily?.today ?? calendarDay(DateTime.now());
    final monday = _monday(date);
    if (state.date != date) {
      if (state.date == null || _monday(state.date!) != monday) state.ago = 0;
      state.date = date;
      state.selected = null;
    }
    final earliest = prefs.listeningDays.fold(
      monday,
      (a, b) => b.isBefore(a) ? _monday(b) : a,
    );
    final older = earliest.isBefore(monday);
    final start = _after(monday, -state.ago * 7), end = _after(start, 6);
    final current = state.ago == 0;
    final today = current ? date.weekday - 1 : 6;
    final seconds = List.generate(7, (i) => prefs.seconds(_after(start, i)));
    final peak = math.max(1, seconds.reduce(math.max));
    final selected = state.selected;
    final sum = selected == null
        ? seconds.reduce((a, b) => a + b)
        : seconds[selected];
    final duration = listeningDuration(sum);
    final focus = _after(start, selected ?? 0);
    final range = older
        ? '${start.month}/${start.day} – ${end.month}/${end.day}'
        : '${start.month}月${start.day}日 – ${end.month}月${end.day}日';
    final labels = t.textTheme.titleSmall?.copyWith(color: c.onSurfaceVariant);
    final height = widget.compact ? 76.0 : 72.0;
    final reduced = MediaQuery.disableAnimationsOf(context);
    Widget step(int delta, bool enabled) => QuietIconButton(
      size: 36,
      iconSize: 18,
      tooltip: delta > 0 ? '上一周' : '下一周',
      onPressed: enabled ? () => move(delta) : null,
      icon: Icon(delta > 0 ? Glyph.back : Glyph.forward, size: 18),
    );
    Widget bar(int i) {
      final chosen = selected == i, now = current && i == today;
      final n = seconds[i];
      final amount = n == 0
          ? '0分'
          : n >= 3600
          ? '${n ~/ 3600}时'
          : n >= 60
          ? '${n ~/ 60}分'
          : '$n秒';
      final color = n == 0
          ? c.onSurface.withValues(alpha: .32)
          : chosen || selected == null && n == peak
          ? c.primary
          : c.primary.withValues(alpha: .52);
      return Expanded(
        child: Semantics(
          inMutuallyExclusiveGroup: true,
          selected: chosen,
          enabled: i <= today,
          label: '星期${days[i]}，${listeningDuration(n)}',
          child: Material(
            color: chosen ? c.surfaceContainerHighest : Colors.transparent,
            borderRadius: BorderRadius.circular(14),
            clipBehavior: Clip.antiAlias,
            child: IeyInk(
              onTap: i > today
                  ? null
                  : () => setState(() => state.selected = chosen ? null : i),
              child: ExcludeSemantics(
                child: Padding(
                  padding: const EdgeInsets.symmetric(vertical: 6),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    spacing: 4,
                    children: [
                      SizedBox(
                        height:
                            height + MediaQuery.textScalerOf(context).scale(24),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.end,
                          children: [
                            if (selected == null && (now || n > 0 && n == peak))
                              Text(
                                amount,
                                style: t.textTheme.labelSmall,
                                maxLines: 1,
                              ),
                            if (i <= today)
                              TweenAnimationBuilder<double>(
                                tween: Tween(end: height * n / peak),
                                curve: MotionCurve.spatial,
                                duration: reduced
                                    ? Duration.zero
                                    : MotionCurve.spatial.duration,
                                builder: (_, h, _) => SizedBox(
                                  height: n == 0 ? 4 : h.clamp(8.0, height),
                                  child: AnimatedContainer(
                                    duration: reduced
                                        ? Duration.zero
                                        : MotionCurve.fast.duration,
                                    curve: MotionCurve.fast,
                                    width: n == 0
                                        ? 5.0
                                        : chosen
                                        ? 28.0
                                        : 19.0,
                                    decoration: BoxDecoration(
                                      color: color,
                                      borderRadius: BorderRadius.circular(18),
                                    ),
                                  ),
                                ),
                              ),
                          ],
                        ),
                      ),
                      Text(
                        now ? '今天' : days[i],
                        style: t.textTheme.labelMedium,
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ),
      );
    }

    return Material(
      color: c.surfaceContainer,
      borderRadius: BorderRadius.circular(28),
      child: Padding(
        padding: widget.compact
            ? const EdgeInsets.symmetric(horizontal: 8, vertical: 4)
            : const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            ConstrainedBox(
              constraints: const BoxConstraints(minHeight: 48),
              child: Wrap(
                alignment: WrapAlignment.spaceBetween,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      if (selected == null) ...[
                        Flexible(child: Text(range, style: labels)),
                        if (older) ...[
                          step(1, start.isAfter(earliest)),
                          step(-1, !current),
                        ],
                      ] else ...[
                        Flexible(
                          child: Text(
                            '${focus.month}月${focus.day}日　周${days[selected]}',
                            style: labels,
                          ),
                        ),
                        TextButton(
                          onPressed: () =>
                              setState(() => state.selected = null),
                          child: const Text('查看全周'),
                        ),
                      ],
                    ],
                  ),
                  Text(
                    duration,
                    semanticsLabel: '本机播放时长，$duration',
                    style: t.textTheme.headlineSmall,
                  ),
                ],
              ),
            ),
            LayoutBuilder(
              builder: (context, box) => SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: SizedBox(
                  width: math.max(
                    box.maxWidth,
                    44 *
                        7 *
                        math.max(
                          1.0,
                          MediaQuery.textScalerOf(context).scale(12) / 12,
                        ),
                  ),
                  child: Row(children: [for (int i = 0; i < 7; i++) bar(i)]),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
