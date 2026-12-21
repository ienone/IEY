import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/multi.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import '../account/login.dart';
import '../design/action_button.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../library/song_metric.dart';
import 'navigation.dart';

export '../library/song_metric.dart';
export 'navigation.dart';

class PlaybackScope extends InheritedNotifier<Player> {
  const PlaybackScope({super.key, required Player player, required super.child})
    : super(notifier: player);
}

class Workspace extends InheritedNotifier<Session> {
  const Workspace({
    super.key,
    required this.session,
    required this.catalog,
    required this.player,
    required this.visit,
    required this.back,
    required this.files,
    required this.queue,
    required this.together,
    required this.forget,
    required this.dismissSong,
    required this.local,
    required this.page,
    this.entry,
    this.daily,
    this.room,
    required super.child,
  }) : super(notifier: session);
  final Session session;
  final Catalog catalog;
  final Player player;
  final ValueChanged<Destination> visit;
  final VoidCallback back, files, queue, together;
  final ValueChanged<Track> dismissSong, forget;
  final List<Track> local;
  final Destination page;
  final PageVisit? entry;
  final DailySelections? daily;
  final MultiSession? room;
  // Keep the outgoing route bound to its own visit until its exit finishes.
  Workspace at(PageVisit visit, Widget child) => Workspace(
    catalog: catalog,
    session: session,
    player: player,
    visit: this.visit,
    back: back,
    files: files,
    queue: queue,
    together: together,
    forget: forget,
    dismissSong: dismissSong,
    local: local,
    page: visit.page,
    entry: visit,
    daily: daily,
    room: room,
    child: child,
  );

  void go(String kind, String title, [Json args = const {}]) =>
      visit(Destination(kind, title, args));
  static Workspace of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<Workspace>()!;
  static Workspace listening(BuildContext context) {
    context.dependOnInheritedWidgetOfExactType<PlaybackScope>();
    return of(context);
  }

  @override
  bool updateShouldNotify(Workspace oldWidget) =>
      session != oldWidget.session ||
      catalog != oldWidget.catalog ||
      player != oldWidget.player ||
      entry != oldWidget.entry ||
      page != oldWidget.page ||
      daily != oldWidget.daily ||
      room != oldWidget.room ||
      local != oldWidget.local;
}

void message(BuildContext context, String text) {
  final bar = ScaffoldMessenger.of(context);
  bar.hideCurrentSnackBar();
  bar.showSnackBar(
    SnackBar(
      content: Text(text),
      behavior: SnackBarBehavior.floating,
      duration: const Duration(seconds: 3),
    ),
  );
}

Future<bool> perform(
  BuildContext context,
  Future<void> Function() action, {
  String? success,
}) async {
  try {
    await action();
    if (context.mounted && success != null) message(context, success);
    return true;
  } catch (e) {
    if (context.mounted) {
      message(context, e is MusicError ? e.message : '操作未完成，请重试');
    }
    return false;
  }
}

Future<bool> confirm(BuildContext context, String title, String detail) async =>
    await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(title),
        content: Text(detail),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('确认'),
          ),
        ],
      ),
    ) ??
    false;

class Heart extends StatelessWidget {
  const Heart(
    this.song, {
    super.key,
    this.withCount = false,
    this.player = false,
    this.radio = false,
  });
  final bool withCount, player, radio;
  final Track song;
  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    final liked = session.liked.contains(song.id);
    final label = liked ? '取消喜欢' : '喜欢';
    final icon = Icon(liked ? Glyph.heart : Glyph.heartOutline);
    final VoidCallback? activate = session.syncing && !session.likesReady
        ? null
        : () => session.id == null
              ? login(context, session)
              : perform(context, () => session.toggle(song));
    if (radio) {
      return ActionButton(
        radio: true,
        selected: liked,
        tooltip: label,
        icon: icon,
        onPressed: activate,
      );
    }
    if (player && !withCount) {
      final c = Theme.of(context).colorScheme;
      return QuietIconButton(
        tooltip: liked ? '取消喜欢' : '喜欢这首歌',
        icon: icon,
        isSelected: liked,
        foreground: liked ? c.tertiary : c.onSurface,
        onPressed: activate,
      );
    }
    Widget button(int? count) => SongMetric(
      key: ValueKey(song.id),
      label: label,
      liked: liked,
      count: count,
      player: player,
      onTap: activate,
    );
    if (!withCount || song.id == null) return button(null);
    return FutureBuilder(
      key: ValueKey(song.id),
      future: session.hearts(song.id!),
      builder: (_, snap) => button(snap.data),
    );
  }
}
