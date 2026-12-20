import 'dart:async';
import 'dart:math' as math;
import 'dart:ui' show ImageFilter;

import 'package:file_selector/file_selector.dart';
import 'package:flutter/rendering.dart' show ScrollDirection;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/lyrics.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/iey_ink.dart';
import '../design/motion.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';
import 'timed_lyric.dart';

class Lyrics extends StatefulWidget {
  const Lyrics({
    super.key,
    required this.track,
    required this.player,
    this.pinned = false,
    this.compact = false,
  });
  final Track track;
  final Player player;
  final bool pinned, compact;
  @override
  State<Lyrics> createState() => _LyricsState();
}

class _LyricsState extends State<Lyrics> {
  late Future<List<Json>> request = widget.player.lyrics.load(widget.track);
  List<Json>? raw;
  List<LyricCue> cues = [];
  (int, bool, bool)? options;

  Future<void> pick() async {
    final file = await openFile(
      acceptedTypeGroups: [
        const XTypeGroup(label: '歌词', extensions: ['lrc']),
      ],
    );
    if (mounted && file != null) {
      setState(
        () =>
            request = widget.player.lyrics.load(widget.track, path: file.path),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.player;
    return FutureBuilder(
      future: request,
      builder: (context, snap) {
        final local = widget.track.path != null;
        if (snap.connectionState != ConnectionState.done) return const Busy();
        if (snap.hasError) {
          return Notice(
            '歌词加载失败',
            action: local ? '打开 LRC' : '重新加载歌词',
            onTap: local
                ? pick
                : () => setState(
                    () => request = p.lyrics.load(widget.track, retry: true),
                  ),
          );
        }
        final rows = snap.requireData;
        final duration = widget.track.duration > 0
            ? widget.track.duration
            : p.clock.value.duration;
        final next = (duration, p.translations, p.romanization);
        if (raw != rows || options != next) {
          raw = rows;
          options = next;
          cues = lyricCues(
            rows,
            duration,
            translations: p.translations,
            romanization: p.romanization,
          );
        }
        if (cues.isEmpty) {
          return local
              ? Notice('未找到可显示的歌词', action: '打开 LRC', onTap: pick)
              : const Notice('暂无歌词');
        }
        return _SyncedLyrics(widget, cues);
      },
    );
  }
}

class _SyncedLyrics extends StatefulWidget {
  _SyncedLyrics(this.panel, this.cues) : super(key: ObjectKey(cues));
  final Lyrics panel;
  final List<LyricCue> cues;
  @override
  State<_SyncedLyrics> createState() => _SyncedLyricsState();
}

class _SyncedLyricsState extends State<_SyncedLyrics> {
  final scroll = ScrollController(keepScrollOffset: false);
  final viewport = GlobalKey();
  final lag = ValueNotifier(0.0);
  bool get centered => widget.panel.pinned || !widget.panel.compact;
  double get anchor => centered ? .5 : .38;
  int transition = 0;

  Future<void> glide(double destination) async {
    final ticket = ++transition;
    final start = scroll.offset, distance = destination - start;
    void updateLag() {
      if (ticket != transition || !scroll.hasClients || !following) return;
      final t = ((scroll.offset - start) / distance).clamp(0.0, 1.0);
      lag.value = distance * t * (1 - t);
    }

    scroll.addListener(updateLag);
    try {
      final curve = MotionCurve.slow;
      await scroll.animateTo(
        destination,
        duration: curve.duration,
        curve: curve,
      );
    } finally {
      scroll.removeListener(updateLag);
      if (mounted && ticket == transition) lag.value = 0;
    }
  }

  static const center = ValueKey('current-lyrics');
  Timer? resume;
  bool following = true;
  bool scheduled = false;
  bool jump = true;
  int pivot = 0, active = -1, offset = 0;
  late final List<Json> rows;
  Size? layout;
  late double scale;
  bool reduced = false;
  Player get player => widget.panel.player;
  int get target => math.max(0, active);

  @override
  void initState() {
    super.initState();
    player.clock.addListener(tick);
    rows = [for (final cue in widget.cues) cue.line];
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final prefs = Prefs.of(context);
    offset = prefs.offset(widget.panel.track);
    scale = prefs.lyricScale;
    reduced = MediaQuery.disableAnimationsOf(context);
    active = lyricIndex(rows, player.clock.value.position + offset);
    if (!scroll.hasClients) pivot = target;
    schedule(immediate: true);
  }

  void tick() {
    final next = lyricIndex(rows, player.clock.value.position + offset);
    if (active == next) return;
    setState(() => active = next);
    if (following) schedule();
  }

  // Anchor the list around a known cue. Nearby lines are already laid out,
  // so use their measured bounds, including all wrapped detail lines.
  GlobalObjectKey rowKey(int i) => GlobalObjectKey(widget.cues[i]);
  void schedule({bool immediate = false}) {
    jump |= immediate;
    if (scheduled) return;
    scheduled = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      scheduled = false;
      if (!mounted || !following || !scroll.hasClients) return;
      final row =
          rowKey(target).currentContext?.findRenderObject() as RenderBox?;
      if (row == null || !row.attached || !row.hasSize) {
        if (pivot == target && scroll.offset == 0) return;
        scroll.jumpTo(0);
        setState(() => pivot = target);
        schedule(immediate: true);
        return;
      }
      final box = viewport.currentContext!.findRenderObject() as RenderBox;
      final middle = row
          .localToGlobal(
            Offset(0, centered ? row.size.height / 2 : 0),
            ancestor: box,
          )
          .dy;
      final pos = scroll.position;
      final y = (scroll.offset + middle - box.size.height * anchor).clamp(
        pos.minScrollExtent,
        pos.maxScrollExtent,
      );
      if ((y - scroll.offset).abs() > .5) {
        if (jump || reduced || (y - scroll.offset).abs() > box.size.height) {
          scroll.jumpTo(y);
        } else {
          unawaited(glide(y));
        }
      }
      jump = false;
    });
  }

  void follow() {
    resume?.cancel();
    if (!following) setState(() => following = true);
    schedule();
  }

  bool onScroll(ScrollNotification event) {
    if (event.depth != 0) return false;
    if (event is UserScrollNotification &&
            event.direction != ScrollDirection.idle ||
        event is ScrollStartNotification && event.dragDetails != null) {
      resume?.cancel();
      if (following) setState(() => following = false);
    }
    if (!following &&
        (event is ScrollEndNotification ||
            event is UserScrollNotification &&
                event.direction == ScrollDirection.idle)) {
      resume?.cancel();
      resume = Timer(const Duration(seconds: 4), follow);
    }
    return false;
  }

  @override
  void dispose() {
    player.clock.removeListener(tick);
    transition++;
    lag.dispose();
    resume?.cancel();
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final prefs = Prefs.of(context);
    final align = [
      TextAlign.left,
      TextAlign.center,
      TextAlign.right,
    ][prefs.alignment];
    final blur =
        following && !reduced && active >= 0 && prefs.get('blur') != false;
    final panel = widget.panel;
    final trial = player.format;
    Widget row(int i) {
      final cue = widget.cues[i];
      final seek = math.max(0, cue.start - offset);
      final playable =
          player.canScrub &&
          (!player.trial ||
              seek >= (trial['start'] ?? 0) && seek <= trial['end']);
      void excerpt() =>
          copyLines(context, panel.track, widget.cues, i, player.translations);
      final canCopy = cue.gap == null;
      final distance = active < 0 ? 100 : (active - i).abs();
      return ValueListenableBuilder(
        key: rowKey(i),
        valueListenable: lag,
        builder: (context, value, child) => Transform.translate(
          offset: Offset(0, value * (i - target).clamp(-2, 3) * .18),
          child: child,
        ),
        child: Semantics(
          selected: i == active,
          button: true,
          child: IeyInk(
            borderRadius: BorderRadius.circular(12),
            onTap: !playable
                ? null
                : () async {
                    await player.seek(seek);
                    if (mounted) follow();
                  },
            onSecondaryTap: canCopy ? excerpt : null,
            onLongPress: canCopy ? excerpt : null,
            child: Padding(
              padding: EdgeInsets.symmetric(
                vertical: panel.pinned
                    ? 21
                    : panel.compact
                    ? 6
                    : 10,
                horizontal: panel.pinned ? listeningInset : 2,
              ),
              child: _Line(
                cue: cue,
                distance: distance,
                scale: scale,
                align: align,
                offset: offset,
                panel: panel,
                word: prefs.get('word') != false,
                blur: blur,
                following: following && active >= 0,
                reduced: reduced,
              ),
            ),
          ),
        ),
      );
    }

    return LayoutBuilder(
      builder: (context, box) {
        if (layout != box.biggest) {
          layout = box.biggest;
          schedule(immediate: true);
        }
        final edge = math.min(.18, 144 / box.maxHeight);
        return ShaderMask(
          key: viewport,
          blendMode: BlendMode.dstIn,
          shaderCallback: (bounds) => LinearGradient(
            begin: Alignment.topCenter,
            end: Alignment.bottomCenter,
            colors: const [
              Colors.transparent,
              Color(0x4d000000),
              Colors.black,
              Colors.black,
              Color(0x4d000000),
              Colors.transparent,
            ],
            stops: [0, edge * .4, edge, 1 - edge, 1 - edge * .4, 1],
          ).createShader(bounds),
          child: NotificationListener<ScrollNotification>(
            onNotification: onScroll,
            child: CustomScrollView(
              controller: scroll,
              center: center,
              anchor: anchor,
              slivers: [
                SliverToBoxAdapter(
                  child: SizedBox(height: box.maxHeight * anchor),
                ),
                SliverList.builder(
                  itemCount: pivot,
                  itemBuilder: (_, i) => row(pivot - 1 - i),
                ),
                SliverList.builder(
                  key: center,
                  itemCount: widget.cues.length - pivot,
                  itemBuilder: (_, i) => row(pivot + i),
                ),
                SliverToBoxAdapter(
                  child: SizedBox(
                    height: box.maxHeight * (centered ? .5 : .66),
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

class _Line extends StatelessWidget {
  const _Line({
    required this.cue,
    required this.distance,
    required this.scale,
    required this.align,
    required this.offset,
    required this.panel,
    required this.word,
    required this.blur,
    required this.following,
    required this.reduced,
  });
  final LyricCue cue;
  final int distance, offset;
  final Lyrics panel;
  final TextAlign align;
  final double scale;
  final bool word, blur, following, reduced;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final active = distance == 0;
    final pinned = panel.pinned, compact = panel.compact;
    final size =
        scale *
        (pinned
            ? 21
            : compact
            ? 26
            : 34);
    final style = theme.textTheme.headlineMedium!.copyWith(
      fontSize: size,
      height: pinned ? 1.38 : 1.25,
      fontWeight: FontWeight.w600,
    );
    final strength = pinned && following
        ? (1 - math.max(0, distance - 1) * .09).clamp(.78, 1.0)
        : 1.0;
    final muted = colors.onSurface.withValues(alpha: .69 * strength);
    final opacity = theme.brightness == Brightness.dark ? .66 : .74;
    final sigma = !blur
        ? 0.0
        : switch (distance) {
            0 => 0.0,
            1 => .75,
            2 => 1.25,
            _ => 1.75,
          };
    final horizontal = switch (align) {
      TextAlign.left => Alignment.centerLeft,
      TextAlign.right => Alignment.centerRight,
      _ => Alignment.center,
    };
    final duration = reduced ? Duration.zero : MotionCurve.effects.duration;
    final p = panel.player;
    Widget detail(
      String text,
      double font,
      double alpha, {
      bool reading = false,
    }) => Padding(
      padding: const EdgeInsets.only(top: 3),
      child: AnimatedDefaultTextStyle(
        curve: MotionCurve.effects,
        duration: duration,
        style:
            (reading ? theme.textTheme.bodyMedium : theme.textTheme.bodyLarge)!
                .copyWith(
                  color: active
                      ? colors.primary
                      : colors.onSurface.withValues(alpha: alpha * strength),
                  fontSize: scale * font,
                  height: (reading || compact ? 20 : 24) / font,
                ),
        child: Text(text, textAlign: align),
      ),
    );
    final timed = active && (cue.gap != null || word && cue.timed);
    return AnimatedScale(
      curve: MotionCurve.effects,
      scale: active ? 1 : .975,
      duration: duration,
      alignment: horizontal,
      child: TweenAnimationBuilder<double>(
        tween: Tween(end: sigma),
        curve: MotionCurve.effects,
        duration: duration,
        builder: (context, blur, child) => ImageFiltered(
          enabled: blur > .01,
          imageFilter: ImageFilter.blur(sigmaX: blur, sigmaY: blur),
          child: child,
        ),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 6),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (timed)
                TimedLyric(
                  cue: cue,
                  player: p,
                  offset: offset,
                  style: style.copyWith(
                    color: cue.gap != null ? muted : colors.onSurface,
                  ),
                  align: align,
                  accent: colors.primary,
                  scale: scale,
                )
              else if (cue.gap != null)
                GapDots(
                  cue: cue,
                  scale: scale,
                  align: align,
                  ink: muted,
                  accent: colors.primary,
                )
              else if (hasLyricText(cue.text))
                AnimatedDefaultTextStyle(
                  curve: MotionCurve.effects,
                  duration: duration,
                  style: style.copyWith(
                    color: active
                        ? colors.primary
                        : distance <= 1
                        ? colors.onSurface.withValues(alpha: .8)
                        : muted,
                  ),
                  child: Text(cue.text, textAlign: align),
                ),
              if (p.romanization && hasLyricText(cue.reading))
                detail(
                  cue.reading!,
                  pinned
                      ? 13
                      : compact
                      ? 14
                      : 16,
                  opacity - .03,
                  reading: true,
                ),
              if (p.translations &&
                  hasLyricText(cue.translation) &&
                  cue.translation!.trim() != cue.text.trim())
                detail(
                  cue.translation!,
                  pinned
                      ? 14
                      : compact
                      ? 15
                      : 18,
                  opacity,
                ),
            ],
          ),
        ),
      ),
    );
  }
}

Future<void> copyLines(
  BuildContext context,
  Track track,
  List<LyricCue> lines,
  int index,
  bool translations,
) async {
  final available = [
    for (var i = 0; i < lines.length; i++)
      if (lines[i].gap == null) i,
  ];
  const lineHeight = 48.0;
  final height = math.min(360.0, available.length * lineHeight);
  final start = math.max(0, available.indexOf(index) - 1);
  // At the end of the song, leave room above for earlier lines.
  final anchor = math.max(
    0.0,
    1 - (available.length - start) * lineHeight / height,
  );
  final chosen = {index};
  var translated = translations;
  final canTranslate = lines.any((line) => hasLyricText(line.translation));
  String excerpt() {
    final text = <String>[];
    for (final i in chosen.toList()..sort()) {
      final line = lines[i];
      final original = line.caption.trim();
      final translation = line.translation?.trim();
      text.add(original);
      if (translated && hasLyricText(translation) && original != translation) {
        text.add(translation!);
      }
    }
    text.add('');
    text.add('《${track.title}》 ${track.artist}'.trim());
    if (track.id != null) text.add('https://music.163.com/song?id=${track.id}');
    return text.join('\n');
  }

  final result = await showDialog<String>(
    context: context,
    builder: (dialog) => StatefulBuilder(
      builder: (context, set) {
        Widget row(int position) {
          final i = available[position];
          final selected = chosen.contains(i);
          void toggle() => set(() {
            if (selected) {
              chosen.remove(i);
            } else {
              chosen.add(i);
            }
          });
          return MergeSemantics(
            child: IeyInk(
              borderRadius: BorderRadius.circular(12),
              onTap: toggle,
              child: ConstrainedBox(
                constraints: const BoxConstraints(minHeight: lineHeight),
                child: Row(
                  children: [
                    ExcludeFocus(
                      child: IgnorePointer(
                        child: Checkbox(
                          value: selected,
                          onChanged: (_) => toggle(),
                        ),
                      ),
                    ),
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.all(10),
                        child: Text(lines[i].caption),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          );
        }

        const key = ValueKey('excerpt');
        return AlertDialog(
          title: Text('已选 ${chosen.length} 句'),
          content: SizedBox(
            width: 440,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (canTranslate)
                  FilterChip(
                    label: const Text('附上翻译'),
                    selected: translated,
                    onSelected: (value) => set(() => translated = value),
                  ),
                Flexible(
                  child: SizedBox(
                    height: height,
                    child: CustomScrollView(
                      center: key,
                      anchor: anchor,
                      slivers: [
                        SliverList.builder(
                          itemCount: start,
                          itemBuilder: (_, i) => row(start - 1 - i),
                        ),
                        SliverList.builder(
                          key: key,
                          itemCount: available.length - start,
                          itemBuilder: (_, i) => row(start + i),
                        ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(dialog),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: chosen.isEmpty
                  ? null
                  : () => Navigator.pop(dialog, excerpt()),
              child: const Text('复制歌词'),
            ),
          ],
        );
      },
    ),
  );
  if (result != null) {
    await Clipboard.setData(ClipboardData(text: result));
    if (context.mounted) message(context, '已复制歌词');
  }
}
