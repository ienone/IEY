import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'core/account.dart';
import 'core/catalog.dart';
import 'core/player.dart';
import 'core/resume.dart';
import 'core/pair.dart';
import 'ui/pair.dart';
import 'core/desktop.dart';
import 'ui/design.dart';
import 'ui/library.dart';
import 'ui/login.dart';
import 'ui/transport.dart';
import 'ui/workspace.dart';
import 'ui/collection.dart';
import 'ui/feed.dart';
import 'ui/stage.dart';

void main() => runApp(IeyApp(catalog: Catalog(), restore: true, resume: true));

class IeyApp extends StatelessWidget {
  const IeyApp({
    super.key,
    required this.catalog,
    this.restore = false,
    this.resume = false,
  });
  final Catalog catalog;
  final bool restore, resume;
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'IEY Flutter',
    debugShowCheckedModeBanner: false,
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    supportedLocales: const [Locale('zh', 'CN')],
    theme: ieyTheme(Brightness.light),
    darkTheme: ieyTheme(Brightness.dark),
    home: Home(catalog: catalog, restore: restore, resume: resume),
  );
}

const roots = [
  Destination('home', '首页'),
  Destination('discover', '发现', {'category': '全部'}),
  Destination('mine', '我的'),
  Destination('queue', '播放队列'),
];

class Home extends StatefulWidget {
  const Home({
    super.key,
    required this.catalog,
    required this.restore,
    required this.resume,
  });
  final Catalog catalog;
  final bool restore, resume;
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> {
  final session = Session();
  final player = Player();
  Resume? resume;
  late final pair = PairSession(player, session);
  late final desktop = Desktop(player);
  final search = TextEditingController();
  final focus = FocusNode();
  final history = <Destination>[roots.first];
  Destination get page => history.last;
  List<Track> local = const [];
  int? displayedUser;
  late Future<List<Chart>> charts = widget.catalog.charts();
  late Future<List<Track>> songs = homeSongs();

  @override
  void initState() {
    super.initState();
    session.addListener(sessionChanged);
    if (widget.restore) {
      if (widget.resume) resume = Resume(player);
      desktop.attach();
      session.restore();
    }
  }

  Future<List<Track>> homeSongs() async => session.id == null
      ? widget.catalog.songs()
      : tracks(await library('daily'));
  void sessionChanged() {
    if (!mounted) return;
    setState(() {
      if (displayedUser != session.id) {
        displayedUser = session.id;
        history
          ..clear()
          ..add(roots.first);
        search.clear();
        player.clear();
        resume?.switchAccount(session.id);
        songs = homeSongs();
        charts = widget.catalog.charts();
      }
    });
  }

  void visit(Destination target) {
    focus.unfocus();
    if (identical(target, page)) return;
    setState(() {
      if (target.kind == 'home') {
        search.clear();
        history.clear();
      }
      if (target.kind == 'search' && page.kind == 'search') {
        history.removeLast();
      }
      history.add(target);
    });
  }

  void back() {
    if (history.length <= 1) return;
    setState(() {
      history.removeLast();
      search.text = page.kind == 'search' ? page.args['query'] : '';
    });
  }

  Future<void> openFiles() async {
    try {
      final files = await widget.catalog.open();
      if (!mounted || files.isEmpty) return;
      local = [
        ...{
          for (final s in [...files, ...local]) s.path: s,
        }.values,
      ];
      visit(roots.last);
      await player.select(files, 0);
    } catch (_) {
      if (mounted) message(context, '无法打开所选文件');
    }
  }

  void submit(String raw) {
    final q = raw.trim();
    if (q.isEmpty) {
      visit(roots.first);
      return;
    }
    visit(Destination('search', '“$q”的搜索结果', {'query': q, 'kind': 'song'}));
  }

  @override
  void dispose() {
    resume?.dispose();
    pair.dispose();
    if (widget.restore) desktop.dispose();
    player.dispose();
    session.dispose();
    search.dispose();
    focus.dispose();
    super.dispose();
  }

  Widget body() {
    if (session.restoring) return const Busy();
    switch (page.kind) {
      case 'home':
        return Library(
          key: ValueKey(session.id),
          title: session.id == null ? '新歌推荐' : '今日推荐',
          songs: songs,
          player: player,
          retry: () => setState(() => songs = homeSongs()),
          header: Column(
            children: [
              if (session.error != null)
                Notice(session.error!, action: '重试', onTap: session.restore),
              if (session.id != null) const HomeShortcuts(),
              Charts(
                future: charts,
                retry: () => setState(() => charts = widget.catalog.charts()),
                open: (c) =>
                    visit(Destination('playlist', c.title, {'id': c.id})),
              ),
            ],
          ),
        );
      case 'mine':
        return const Collection();
      case 'stage':
        return const Stage();
      case 'queue':
        return TrackList(
          title: '播放队列',
          rows: player.queue,
          player: player,
          empty: Notice(
            '队列还是空的',
            action: '去首页选歌',
            onTap: () => visit(roots.first),
          ),
        );
      case 'likes':
        return TrackList(
          title: page.title,
          rows: session.favorites,
          player: player,
          empty: session.syncing
              ? const Busy()
              : Notice(
                  session.syncError ?? '还没有喜欢的音乐',
                  action: '刷新',
                  onTap: session.refresh,
                ),
        );
      case 'local':
        return TrackList(
          title: page.title,
          rows: local,
          player: player,
          empty: Notice('选择要播放的音乐', action: '打开文件', onTap: openFiles),
        );
      default:
        return Feed(key: ObjectKey(page), page: page, catalog: widget.catalog);
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final wide =
        MediaQuery.sizeOf(context).width >= 950 &&
        MediaQuery.textScalerOf(context).scale(14) < 18;
    final index = roots.indexWhere((p) => p.kind == page.kind);
    final user = session.profile;
    final logged = user != null;
    final toolbar = Row(
      children: [
        IconButton.filledTonal(
          tooltip: '返回',
          onPressed: history.length > 1 ? back : null,
          icon: const Icon(Icons.arrow_back_rounded),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: SearchBar(
            controller: search,
            focusNode: focus,
            constraints: const BoxConstraints(minHeight: 50),
            elevation: const WidgetStatePropertyAll(0),
            leading: const Padding(
              padding: EdgeInsets.only(left: 8),
              child: Icon(Icons.search_rounded),
            ),
            hintText: '搜索歌曲、歌手、专辑或歌单',
            onSubmitted: submit,
            trailing: [
              ValueListenableBuilder(
                valueListenable: search,
                builder: (context, v, _) => v.text.isEmpty
                    ? const Padding(
                        padding: EdgeInsets.only(right: 12),
                        child: Text('⌘ K'),
                      )
                    : IconButton(
                        tooltip: '清空',
                        onPressed: () {
                          search.clear();
                          visit(roots.first);
                        },
                        icon: const Icon(Icons.close_rounded),
                      ),
              ),
            ],
          ),
        ),
        const SizedBox(width: 10),
        if (wide)
          FilledButton.tonalIcon(
            onPressed: openFiles,
            icon: const Icon(Icons.folder_open_rounded),
            label: const Text('打开本地音乐'),
          )
        else
          IconButton.filledTonal(
            tooltip: '打开本地音乐',
            onPressed: openFiles,
            icon: const Icon(Icons.folder_open_rounded),
          ),
        if (logged)
          ListenableBuilder(
            listenable: pair,
            builder: (context, _) => IconButton(
              tooltip: pair.error ?? '一起听',
              isSelected: pair.link != null,
              onPressed: () => showPair(context, pair),
              icon: const Icon(Icons.headphones_outlined),
              selectedIcon: Icon(
                Icons.headphones_rounded,
                color: theme.colorScheme.primary,
              ),
            ),
          ),
        if (logged)
          IconButton(
            tooltip: '消息',
            onPressed: () => visit(
              const Destination('inbox', '消息', {
                'kind': 'private',
                'peer': 0,
                'cursor': 0,
              }),
            ),
            icon: const Icon(Icons.notifications_none_rounded),
          ),
        if (!session.restoring)
          Padding(
            padding: const EdgeInsets.only(left: 8),
            child: logged
                ? IconButton(
                    tooltip: user['name'],
                    icon: Artwork(user['avatar'], size: 36, radius: 18),
                    onPressed: () => visit(roots[2]),
                  )
                : FilledButton(
                    onPressed: () => login(context, session),
                    child: const Text('登录'),
                  ),
          ),
      ],
    );
    return CallbackShortcuts(
      bindings: {
        const SingleActivator(LogicalKeyboardKey.keyK, meta: true): () {
          focus.requestFocus();
          search.selection = TextSelection(
            baseOffset: 0,
            extentOffset: search.text.length,
          );
        },
        const SingleActivator(LogicalKeyboardKey.keyO, meta: true): openFiles,
        const SingleActivator(LogicalKeyboardKey.arrowLeft, meta: true): back,
        const SingleActivator(LogicalKeyboardKey.escape): () {
          if (focus.hasFocus) {
            focus.unfocus();
          } else {
            back();
          }
        },
        const SingleActivator(
          LogicalKeyboardKey.bracketRight,
          meta: true,
        ): () =>
            player.step(1),
        const SingleActivator(LogicalKeyboardKey.bracketLeft, meta: true): () =>
            player.step(-1),
      },
      child: Focus(
        autofocus: true,
        child: Scaffold(
          body: Row(
            children: [
              Column(
                children: [
                  Expanded(
                    child: NavigationRail(
                      backgroundColor: Colors.transparent,
                      extended: wide,
                      minExtendedWidth: 166,
                      scrollable: true,
                      selectedIndex: index < 0 ? null : index,
                      onDestinationSelected: (i) => visit(roots[i]),
                      leading: Padding(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        child: Text(
                          'IEY',
                          style: theme.textTheme.headlineSmall?.copyWith(
                            color: theme.colorScheme.primary,
                            fontWeight: FontWeight.w900,
                          ),
                        ),
                      ),
                      destinations: const [
                        NavigationRailDestination(
                          icon: Icon(Icons.home_outlined),
                          selectedIcon: Icon(Icons.home_rounded),
                          label: Text('首页'),
                        ),
                        NavigationRailDestination(
                          icon: Icon(Icons.explore_outlined),
                          selectedIcon: Icon(Icons.explore_rounded),
                          label: Text('发现'),
                        ),
                        NavigationRailDestination(
                          icon: Icon(Icons.person_outline_rounded),
                          selectedIcon: Icon(Icons.person_rounded),
                          label: Text('我的'),
                        ),
                        NavigationRailDestination(
                          icon: Icon(Icons.queue_music_rounded),
                          label: Text('播放队列'),
                        ),
                      ],
                    ),
                  ),
                  if (logged)
                    IconButton(
                      tooltip: '我喜欢的音乐',
                      onPressed: () =>
                          visit(const Destination('likes', '我喜欢的音乐')),
                      icon: const Icon(Icons.favorite_rounded),
                    ),
                  IconButton(
                    tooltip: '音效与设置',
                    onPressed: () => audioSettings(context, player),
                    icon: const Icon(Icons.tune_rounded),
                  ),
                  const SizedBox(height: 12),
                ],
              ),
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(0, 10, 14, 12),
                  child: Column(
                    children: [
                      toolbar,
                      const SizedBox(height: 12),
                      Expanded(
                        child: Material(
                          color: theme.colorScheme.surface,
                          borderRadius: BorderRadius.circular(28),
                          clipBehavior: Clip.antiAlias,
                          child: ListenableBuilder(
                            listenable: player,
                            builder: (context, _) => Workspace(
                              session: session,
                              player: player,
                              visit: visit,
                              page: page,
                              files: openFiles,
                              back: back,
                              local: local,
                              child: Column(
                                children: [
                                  Expanded(
                                    child: Semantics(
                                      key: ObjectKey(page),
                                      container: true,
                                      explicitChildNodes: true,
                                      child: body(),
                                    ),
                                  ),
                                  if (player.track != null)
                                    Padding(
                                      padding: const EdgeInsets.all(10),
                                      child: PlayerBar(
                                        player: player,
                                        showQueue: () => visit(roots.last),
                                      ),
                                    ),
                                ],
                              ),
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
