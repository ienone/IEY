import 'package:material_ui/material_ui.dart';

import '../../core/native.dart' show Json;
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../library/track_row.dart';
import '../room/room_songs.dart';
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
    final w = Workspace.of(context);
    final room = w.room;
    final personal = Column(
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
        Expanded(
          child: history
              ? _History(key: ObjectKey(w.session.music))
              : const QueuePanel(),
        ),
      ],
    );
    if (room == null) return personal;
    return ListenableBuilder(
      listenable: room,
      child: personal,
      builder: (_, child) => room.active
          ? RoomSongs(room, standalone: true, key: ValueKey(room.roomId))
          : child!,
    );
  }
}

class _History extends StatefulWidget {
  const _History({required super.key});
  @override
  State<_History> createState() => _HistoryState();
}

class _HistoryState extends State<_History> {
  Future<List<Json>>? recent;
  @override
  Widget build(BuildContext context) => FutureBuilder(
    future: recent ??= Workspace.of(context).session.recent(),
    builder: (context, snap) {
      final songs = Prefs.of(context).plays
          .merge(snap.data ?? const [], Workspace.of(context).local)
          .songs;
      if (songs.isEmpty) {
        if (snap.hasError) {
          return Notice(
            '无法加载播放记录',
            action: '重试',
            onTap: () => setState(() => recent = null),
          );
        }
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
