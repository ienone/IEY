import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../library/track_list.dart';
import '../shell/workspace.dart';
import 'search.dart';

/// Collections that reuse the same toolbar and track rows as the local library.
class Feed extends StatefulWidget {
  const Feed({super.key, required this.page});
  final Destination page;

  @override
  State<Feed> createState() => _FeedState();
}

class _FeedState extends State<Feed> {
  late final SongCollection visit;
  @override
  void initState() {
    super.initState();
    final workspace = context.getInheritedWidgetOfExactType<Workspace>()!;
    SongCollection create() => SongCollection(
      workspace.session.request,
      widget.page.kind,
      widget.page.source,
    );
    visit = workspace.entry?.remember(create) ?? create();
  }

  void refresh() => setState(visit.load);

  Widget choices<T extends Object>(
    T selected,
    MusicSource Function(T) filter,
    Map<T, String> values,
  ) => Padding(
    padding: const EdgeInsets.only(bottom: 16),
    child: Align(
      alignment: Alignment.centerLeft,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: 104.0 * values.length),
        child: ConnectedChoices<T>(
          choices: values,
          selected: selected,
          onSelect: (value) {
            if (selected == value) return;
            visit.args = filter(value);
            refresh();
          },
        ),
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final kind = widget.page.kind;
    return FutureBuilder(
      future: visit.songs,
      builder: (context, snap) {
        final ready = snap.connectionState == ConnectionState.done;
        return TrackList(
          title: kind == 'single' ? '分享的歌曲' : widget.page.title,
          rows: ready ? snap.data ?? const [] : const [],
          player: w.player,
          actions: [
            if (kind == 'single')
              QuietIconButton(
                tooltip: '复制歌曲链接',
                onPressed: () =>
                    copyLink(context, 'song', widget.page.media.id),
                icon: const Icon(Glyph.link),
              ),
            if (kind == 'fm' || kind == 'smart')
              QuietIconButton(
                tooltip: '换一批',
                onPressed: ready ? refresh : null,
                icon: const Icon(Icons.refresh_rounded),
              ),
          ],
          header: switch (kind) {
            'releases' => choices<int>(
              (visit.args as ReleaseRegion).region,
              ReleaseRegion.new,
              const {0: '全部', 7: '华语', 96: '欧美', 8: '日本', 16: '韩国'},
            ),
            'fm' => choices<String>(
              (visit.args as RadioMode).mode,
              RadioMode.new,
              const {
                'default': '默认',
                'FAMILIAR': '熟悉',
                'EXPLORE': '探索',
                'FOCUS': '专注',
                'EXERCISE': '运动',
                'NIGHT_EMO': '深夜',
              },
            ),
            _ => null,
          },
          empty: !ready
              ? const LoadingTracks('正在加载歌曲')
              : snap.hasError
              ? Notice('歌曲加载失败', action: '重试', onTap: refresh)
              : Notice(kind == 'similar' ? '暂时没有相似歌曲' : '没有找到歌曲'),
          refresh: refresh,
          sourceArgs: visit.args,
        );
      },
    );
  }
}
