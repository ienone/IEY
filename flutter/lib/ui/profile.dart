import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/native.dart';
import '../core/personal.dart';
import 'avatar.dart';
import 'design.dart';
import 'login.dart';
import 'moving_label.dart';
import 'shelf.dart';
import 'workspace.dart';

class ProfileCover extends StatefulWidget {
  const ProfileCover(this.slot, this.details, this.controller, {super.key});
  final GlobalKey slot;
  final ListenerFacts? details;
  final ScrollController controller;
  @override
  State<ProfileCover> createState() => _CoverState();
}

class _CoverState extends State<ProfileCover> {
  bool expanded = false;
  String? failedBackground;
  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), s = w.session;
    final me = s.profile!, facts = widget.details;
    final t = Theme.of(context), c = t.colorScheme;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    return LayoutBuilder(
      builder: (context, box) {
        final compact = box.maxWidth < 600 * scale;
        final photo =
            facts?.background?.isNotEmpty == true &&
            facts?.background != failedBackground;
        final ink = compact
            ? (photo ? Colors.white : c.onSecondaryContainer)
            : c.onSurface;
        final panel = compact ? c.secondaryContainer : c.surfaceContainerHigh;
        final pad = compact || box.maxWidth >= 930 ? 16.0 : 28.0;
        final size = compact ? 62.0 : 76.0;
        final photoWidth = facts?.background?.isNotEmpty == true && !compact
            ? math.min(
                box.maxWidth * .49,
                math.max(0.0, box.maxWidth - pad - 284 * scale),
              )
            : 0.0;
        return Material(
          color: panel,
          borderRadius: BorderRadius.circular(28),
          clipBehavior: Clip.antiAlias,
          child: Stack(
            children: [
              if (photo)
                Positioned.fill(
                  child: _Backdrop(
                    facts!.background!,
                    side: compact ? null : photoWidth,
                    panel: panel,
                    unavailable: (url) {
                      if (mounted) setState(() => failedBackground = url);
                    },
                  ),
                ),
              Padding(
                padding: EdgeInsets.fromLTRB(
                  pad,
                  compact ? 56 : pad,
                  compact ? pad : math.max(112.0, photoWidth),
                  pad,
                ),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Tooltip(
                      message: '我的主页',
                      child: InkWell(
                        onTap: () => w.go('listener', me['name'], {
                          'id': s.id,
                          'avatar': me['avatar'],
                        }),
                        borderRadius: BorderRadius.circular(18),
                        child: Row(
                          spacing: compact ? 12 : 20,
                          children: [
                            SizedBox.square(key: widget.slot, dimension: size),
                            Expanded(
                              child: ListenableBuilder(
                                listenable: widget.controller,
                                builder: (_, child) {
                                  final p = widget.controller.hasClients
                                      ? widget.controller.offset
                                      : 0.0;
                                  return Opacity(
                                    opacity:
                                        1 -
                                        Curves.easeInOut.transform(
                                          ((p - 18) / (size * .68)).clamp(
                                            0.0,
                                            1.0,
                                          ),
                                        ),
                                    child: child,
                                  );
                                },
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Semantics(
                                      header: true,
                                      child: Text(
                                        me['name'],
                                        style:
                                            (compact
                                                    ? t.textTheme.headlineMedium
                                                    : t.textTheme.displaySmall)
                                                ?.copyWith(
                                                  fontWeight: FontWeight.bold,
                                                  color: ink,
                                                ),
                                        maxLines: 2,
                                        overflow: TextOverflow.ellipsis,
                                      ),
                                    ),
                                    if (facts != null) _Facts(facts, ink),
                                  ],
                                ),
                              ),
                            ),
                            Icon(
                              Icons.arrow_forward_rounded,
                              size: 18,
                              color: ink,
                            ),
                          ],
                        ),
                      ),
                    ),
                    if (facts?.signature case final signature?
                        when signature.trim().isNotEmpty)
                      Padding(
                        padding: const EdgeInsets.only(top: 9),
                        child: ConstrainedBox(
                          constraints: const BoxConstraints(maxWidth: 520),
                          child: InkWell(
                            borderRadius: BorderRadius.circular(6),
                            onTap: () => setState(() => expanded = !expanded),
                            child: Text(
                              signature,
                              maxLines: expanded ? null : 2,
                              overflow: expanded
                                  ? TextOverflow.visible
                                  : TextOverflow.ellipsis,
                              style: t.textTheme.bodyMedium?.copyWith(
                                color: ink,
                              ),
                            ),
                          ),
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
  }
}

class _Backdrop extends StatelessWidget {
  const _Backdrop(
    this.photo, {
    this.side,
    this.panel,
    this.full = false,
    required this.unavailable,
  });
  final ValueChanged<String> unavailable;
  final String photo;
  final double? side;
  final Color? panel;
  final bool full;
  @override
  Widget build(BuildContext context) {
    final uri = Uri.tryParse(photo);
    if (uri == null ||
        !uri.hasAuthority ||
        !['https', 'http'].contains(uri.scheme)) {
      return const SizedBox.shrink();
    }
    final width = side;
    final image = Image.network(
      uri.replace(scheme: 'https').toString(),
      fit: BoxFit.cover,
      cacheWidth: 1024,
      gaplessPlayback: true,
      errorBuilder: (context, _, _) {
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (context.mounted) unavailable(photo);
        });
        return const SizedBox.shrink();
      },
    );
    if (width == null) {
      return Stack(
        fit: StackFit.expand,
        children: [
          image,
          DecoratedBox(
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [
                  Colors.black.withValues(alpha: full ? 0.22 : 0),
                  Colors.black.withValues(alpha: full ? 0.80 : .58),
                ],
              ),
            ),
          ),
        ],
      );
    }
    if (width == 0) return const SizedBox.shrink();
    return CoverTheme(
      url: photo,
      child: Builder(
        builder: (context) {
          final c = Theme.of(context).colorScheme;
          final bridge = Color.lerp(
            panel,
            c.primary,
            c.brightness == Brightness.dark ? 0.35 : .38,
          )!;
          return Stack(
            children: [
              Positioned(
                right: 0,
                top: 0,
                bottom: 0,
                width: width,
                child: image,
              ),
              Positioned(
                right: 0,
                top: 0,
                bottom: 0,
                width: width * 1.38,
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    gradient: LinearGradient(
                      stops: const [0, .22, .31, .5, .75],
                      colors: [
                        panel!,
                        bridge,
                        bridge.withValues(alpha: .95),
                        bridge.withValues(alpha: .55),
                        bridge.withValues(alpha: 0),
                      ],
                    ),
                  ),
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}

class _Facts extends StatelessWidget {
  const _Facts(this.data, this.ink);
  final ListenerFacts data;
  final Color ink;
  @override
  Widget build(BuildContext context) => DefaultTextStyle(
    style: Theme.of(context).textTheme.labelLarge!.copyWith(color: ink),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 14,
          children: [
            if (data.level != null) Text('Lv.${data.level}'),
            if (data.songs != null) Text('听过 ${data.songs} 首'),
          ],
        ),
        Wrap(
          spacing: 14,
          children: [
            if (data.follows != null) Text('${data.follows} 关注'),
            if (data.fans != null) Text('${data.fans} 粉丝'),
          ],
        ),
      ],
    ),
  );
}

class _ProfileVisit {
  bool saved = false;
  ListenerFacts? facts;
  List<Json>? lists;
}

class UserProfilePage extends StatefulWidget {
  const UserProfilePage({super.key});
  @override
  State<UserProfilePage> createState() => _ProfileState();
}

class _ProfileState extends State<UserProfilePage> {
  late final _ProfileVisit visit;
  String? failedBackground;
  late final int user;
  late final bool me;
  late final Session session;
  bool loading = true;
  @override
  void initState() {
    super.initState();
    final w = context.getInheritedWidgetOfExactType<Workspace>()!;
    visit = w.entry!.remember(_ProfileVisit.new);
    session = w.session;
    user = w.page.args['id'];
    me = user == session.id;
    load();
  }

  Future<void> load({bool retry = false}) async {
    if (!loading) setState(() => loading = true);
    Future<void> profile() async {
      try {
        visit.facts = me
            ? await session.music.profile(refresh: retry)
            : ListenerFacts(await library('listener', {'id': user}) as Json);
      } on MusicError {
        visit.facts = null;
      }
      if (mounted) setState(() {});
    }

    Future<void> lists() async {
      try {
        visit.lists = (await library('listener_lists', {'id': user}) as List)
            .cast<Json>();
      } on MusicError {
        visit.lists = null;
      }
      if (mounted) setState(() {});
    }

    await Future.wait([
      if (visit.facts == null) profile(),
      if (!me && visit.lists == null) lists(),
      if (me && retry && session.syncError != null) session.refresh(),
    ]);
    if (mounted) setState(() => loading = false);
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context), t = Theme.of(context), c = t.colorScheme;
    final facts = visit.facts, cover = facts?.background;
    final photo =
        cover != null && cover.isNotEmpty && cover != failedBackground;
    final ink = photo ? Colors.white : c.onSecondaryContainer;
    final name = (me ? session.profile!['name'] : facts?.name) ?? w.page.title;
    final avatar =
        (me ? session.profile!['avatar'] : facts?.avatar) ??
        w.page.args['avatar'];
    final lists = me ? session.lists : visit.lists;
    bool created(Json item) =>
        item['owner'] == user || item['favorites'] == true;
    final own = lists?.where(created).toList() ?? const <Json>[];
    final collected =
        lists?.where((v) => !created(v)).toList() ?? const <Json>[];
    final shown = visit.saved ? collected : own;
    final fetching = loading || me && session.syncing;
    final error =
        facts == null || lists == null || me && session.syncError != null;
    return PageColumn(
      child: Column(
        children: [
          SizedBox(
            height: 56,
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    me ? '我的主页' : '个人主页',
                    style: t.textTheme.titleMedium,
                  ),
                ),
                if (!me)
                  FilledButton.tonalIcon(
                    onPressed: () => session.id == null
                        ? login(context, session)
                        : w.go('inbox', name, {'peer': user, 'avatar': avatar}),
                    icon: const Icon(
                      Icons.chat_bubble_outline_rounded,
                      size: 18,
                    ),
                    label: const Text('私信'),
                  ),
              ],
            ),
          ),
          Expanded(
            child: CustomScrollView(
              key: PageStorageKey(('profile', user)),
              slivers: [
                SliverToBoxAdapter(
                  child: Material(
                    color: c.secondaryContainer,
                    borderRadius: BorderRadius.circular(28),
                    clipBehavior: Clip.antiAlias,
                    child: Stack(
                      children: [
                        if (photo)
                          Positioned.fill(
                            child: _Backdrop(
                              cover,
                              full: true,
                              unavailable: (url) {
                                if (mounted) {
                                  setState(() => failedBackground = url);
                                }
                              },
                            ),
                          ),
                        Padding(
                          padding: const EdgeInsets.all(20),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            spacing: 10,
                            children: [
                              AccountAvatar(avatar, size: 76, border: ink),
                              Text(
                                name,
                                style: t.textTheme.headlineSmall?.copyWith(
                                  color: ink,
                                ),
                                maxLines: 2,
                                overflow: TextOverflow.ellipsis,
                              ),
                              if (facts != null) _Facts(facts, ink),
                              if (facts?.signature case final text?
                                  when text.trim().isNotEmpty)
                                Text(
                                  text,
                                  style: t.textTheme.bodyMedium?.copyWith(
                                    color: ink,
                                  ),
                                ),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                if (fetching)
                  const SliverToBoxAdapter(child: LinearProgressIndicator())
                else if (error)
                  SliverToBoxAdapter(
                    child: TextButton(
                      onPressed: () => load(retry: true),
                      child: const Text('部分资料加载失败，点此重试'),
                    ),
                  ),
                SliverToBoxAdapter(
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 14),
                    child: ConnectedChoices(
                      choices: {
                        false: '创建的歌单 ${own.length}',
                        true: '收藏的歌单 ${collected.length}',
                      },
                      selected: visit.saved,
                      onSelect: (v) => setState(() => visit.saved = v),
                    ),
                  ),
                ),
                if (!fetching && shown.isEmpty)
                  SliverToBoxAdapter(child: Notice(me ? '暂无歌单' : '暂无公开歌单')),
                SliverList.builder(
                  itemCount: shown.length,
                  itemBuilder: (context, i) {
                    final item = shown[i];
                    return Padding(
                      padding: const EdgeInsets.only(bottom: 2),
                      child: Material(
                        color: c.surfaceContainer,
                        clipBehavior: Clip.antiAlias,
                        borderRadius: BorderRadius.vertical(
                          top: Radius.circular(i == 0 ? 16 : 4),
                          bottom: Radius.circular(
                            i == shown.length - 1 ? 16 : 4,
                          ),
                        ),
                        child: InkWell(
                          onTap: () => w.go('playlist', item['title'], {
                            'id': item['id'],
                            'item': item,
                          }),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 12,
                              vertical: 8,
                            ),
                            child: Row(
                              spacing: 12,
                              children: [
                                Artwork(
                                  item['cover'],
                                  size: 40,
                                  radius: 8,
                                  playlistId: item['id'],
                                ),
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      MovingLabel(
                                        item['title'],
                                        hoverOnly: true,
                                        style: t.textTheme.titleSmall,
                                        maxLines: 2,
                                      ),
                                      Text(
                                        '${item['size'] ?? 0} 首',
                                        style: t.textTheme.bodySmall?.copyWith(
                                          color: c.onSurfaceVariant,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    );
                  },
                ),
                const PageEndSpace(),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
