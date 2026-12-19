import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/daily.dart';
import '../core/native.dart';
import '../core/multi.dart';
import '../core/player.dart';
import 'login.dart';
import 'navigation.dart';
export 'navigation.dart';

class Workspace extends InheritedWidget {
  const Workspace({
    super.key,
    required this.session,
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
  });
  final Session session;
  final Player player;
  final ValueChanged<Destination> visit;
  final VoidCallback back, files, queue, together;
  final ValueChanged<Track> dismissSong, forget;
  final List<Track> local;
  final Destination page;
  final PageVisit? entry;
  final DailySelections? daily;
  final MultiSession? room;
  void go(String kind, String title, [Json args = const {}]) =>
      visit(Destination(kind, title, args));
  static Workspace of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<Workspace>()!;
  @override
  bool updateShouldNotify(Workspace oldWidget) => true;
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
  const Heart(this.song, {super.key, this.withCount = false});
  final bool withCount;
  final Track song;
  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    final liked = session.liked.contains(song.id);
    final button = IconButton(
      tooltip: liked ? '取消喜欢' : '喜欢',
      onPressed: session.syncing && !session.likesReady
          ? null
          : () => session.id == null
                ? login(context, session)
                : perform(context, () => session.toggle(song)),
      icon: AnimatedSwitcher(
        duration: MediaQuery.disableAnimationsOf(context)
            ? Duration.zero
            : const Duration(milliseconds: 200),
        transitionBuilder: (child, animation) => ScaleTransition(
          scale: CurvedAnimation(parent: animation, curve: Curves.easeOutBack),
          child: child,
        ),
        child: Icon(
          liked ? Icons.favorite_rounded : Icons.favorite_border_rounded,
          key: ValueKey(liked),
          color: liked ? Theme.of(context).colorScheme.primary : null,
        ),
      ),
    );
    if (!withCount || song.id == null) return button;
    return SizedBox(
      width: 62,
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          button,
          Positioned(
            top: 1,
            right: 1,
            child: IgnorePointer(
              child: FutureBuilder(
                future: session.hearts(song.id!),
                builder: (_, snap) => Text(
                  snap.data == null ? '' : compactCount(snap.data!),
                  style: const TextStyle(
                    fontSize: 10,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

String compactCount(int count) {
  if (count < 10000) return count.toString();
  final unit = count < 100000000 ? 10000 : 100000000;
  final whole = count ~/ unit;
  final tenth = (count % unit) * 10 ~/ unit;
  return '$whole${whole < 100 && tenth != 0 ? '.$tenth' : ''}${unit == 10000 ? '万' : '亿'}';
}
