import 'package:material_ui/material_ui.dart';

import '../account/login_cover.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';
import 'cloud_tools.dart';
import 'track_list.dart';

class CloudPage extends StatefulWidget {
  const CloudPage({super.key});
  @override
  State<CloudPage> createState() => _CloudState();
}

class _CloudState extends State<CloudPage> {
  @override
  Widget build(BuildContext context) {
    final w = Workspace.listening(context);
    if (w.session.id == null) return const GuestCollection('音乐云盘');
    final music = w.session.music;
    void refresh() {
      if (mounted) setState(music.invalidateCloud);
    }

    return FutureBuilder(
      future: music.cloud(),
      builder: (context, snap) {
        final cloud = snap.data;
        return TrackList(
          title: '音乐云盘',
          rows: cloud?.songs ?? const [],
          player: w.player,
          refresh: refresh,
          header: cloud == null ? null : CloudTools(cloud, refresh),
          empty: snap.hasError
              ? Notice('云盘读取失败', action: '重试', onTap: refresh)
              : cloud == null
              ? const LoadingTracks('正在读取云盘')
              : const Notice('云盘里还没有歌曲'),
        );
      },
    );
  }
}
