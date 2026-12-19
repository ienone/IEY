import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/catalog.dart';
import '../core/native.dart';
import '../core/player.dart';
import 'login.dart';

class Destination {
  const Destination(this.kind, this.title, [this.args = const {}]);
  final String kind, title;
  final Json args;
}

class Workspace extends InheritedWidget {
  const Workspace({
    super.key,
    required this.session,
    required this.player,
    required this.visit,
    required this.back,
    required this.files,
    required this.local,
    required this.page,
    required super.child,
  });
  final Session session;
  final Player player;
  final ValueChanged<Destination> visit;
  final VoidCallback back, files;
  final List<Track> local;
  final Destination page;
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
  const Heart(this.song, {super.key});
  final Track song;
  @override
  Widget build(BuildContext context) {
    final session = Workspace.of(context).session;
    final liked = session.liked.contains(song.id);
    return IconButton(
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
  }
}
