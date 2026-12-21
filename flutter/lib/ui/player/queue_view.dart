import 'package:material_ui/material_ui.dart';

import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../library/track_row.dart';
import '../shell/workspace.dart';
import 'queue.dart';

class QueueView extends StatefulWidget {
  const QueueView({super.key});
  @override
  State<QueueView> createState() => _QueueViewState();
}

class _QueueViewState extends State<QueueView> {
  static const _tab = 'listening-queue-history';
  late bool history;
  @override
  void initState() {
    super.initState();
    history =
        PageStorage.of(context).readState(context, identifier: _tab) == true;
  }

  void select(bool next) {
    PageStorage.of(context).writeState(context, next, identifier: _tab);
    setState(() => history = next);
  }

  @override
  Widget build(BuildContext context) {
    if (Workspace.listening(context).room?.active == true) {
      return const QueuePanel();
    }
    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.symmetric(
            horizontal: listeningInset,
            vertical: 8,
          ),
          child: ConnectedChoices<bool>(
            choices: const {false: '待播', true: '历史'},
            selected: history,
            onSelect: select,
          ),
        ),
        Expanded(child: history ? const _History() : const QueuePanel()),
      ],
    );
  }
}

class _History extends StatelessWidget {
  const _History();
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: Workspace.of(context).session.recent(),
    builder: (context, snap) {
      final songs = Prefs.of(context).plays
          .merge(snap.data ?? const [], Workspace.of(context).local)
          .songs;
      if (songs.isEmpty) {
        return snap.connectionState == ConnectionState.done
            ? const Notice('暂无播放记录')
            : const Busy();
      }
      return ListView.builder(
        itemCount: songs.length,
        key: const PageStorageKey('listening-history'),
        padding: const EdgeInsets.symmetric(horizontal: listeningInset),
        itemBuilder: (_, i) =>
            TrackRow(songs, i, const PlaySource('recent', '最近播放')),
      );
    },
  );
}
