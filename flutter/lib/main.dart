import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'core/account.dart';
import 'core/native.dart';
import 'core/preferences.dart';
import 'ui/settings.dart';
import 'ui/search.dart';
import 'core/catalog.dart';
import 'core/player.dart';
import 'core/resume.dart';
import 'core/pair.dart';
import 'core/multi.dart';
import 'ui/pair.dart';
import 'core/desktop.dart';
import 'ui/design.dart';
import 'ui/dashboard.dart';
import 'ui/library.dart';
import 'ui/login.dart';
import 'ui/transport.dart';
import 'ui/workspace.dart';
import 'ui/collection.dart';
import 'ui/feed.dart';
import 'ui/stage.dart';

void main() => runApp(IeyApp(catalog: Catalog(), restore: true, resume: true));

class IeyApp extends StatefulWidget {
  const IeyApp({
    super.key,
    required this.catalog,
    this.restore = false,
    this.resume = false,
  });
  final Catalog catalog;
  final bool restore, resume;
  @override
  State<IeyApp> createState() => _AppState();
}

class _AppState extends State<IeyApp> {
  late final prefs = Preferences(widget.resume);
  bool ready = false;
  @override
  void initState() {
    super.initState();
    ready = !widget.resume;
    if (!ready) {
      prefs.load().whenComplete(() {
        if (mounted) setState(() => ready = true);
      });
    }
  }

  @override
  void dispose() {
    prefs.dispose();
    super.dispose();
  }

  ThemeData theme(Brightness brightness) => ieyTheme(
    brightness,
    seed: prefs.get('seed') ?? 0xff397dc3,
    variant: variants[prefs.get('style')] ?? DynamicSchemeVariant.fidelity,
    contrast: prefs.get('contrast') == true,
  );
  @override
  Widget build(BuildContext context) => Prefs(
    settings: prefs,
    child: ListenableBuilder(
      listenable: prefs,
      builder: (context, _) => MaterialApp(
        themeMode: ThemeMode.values[prefs.get('mode') ?? 0],
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(
            disableAnimations:
                MediaQuery.disableAnimationsOf(context) ||
                prefs.get('reduced') == true,
          ),
          child: child!,
        ),
        title: 'IEY Flutter',
        debugShowCheckedModeBanner: false,
        localizationsDelegates: GlobalMaterialLocalizations.delegates,
        supportedLocales: const [Locale('zh', 'CN')],
        theme: theme(Brightness.light),
        darkTheme: theme(Brightness.dark),
        home: ready
            ? Home(
                catalog: widget.catalog,
                restore: widget.restore,
                resume: widget.resume,
                prefs: prefs,
              )
            : const SizedBox.shrink(),
      ),
    ),
  );
}

const roots = [
  Destination('home', '首页'),
  Destination('discovery', '发现'),
  Destination('mine', '我的'),
  Destination('queue', '播放队列'),
];

class Home extends StatefulWidget {
  const Home({
    super.key,
    required this.catalog,
    required this.prefs,
    required this.restore,
    required this.resume,
  });
  final Preferences prefs;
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
  late final multi = MultiSession(pair);
  late final desktop = Desktop(player);
  final search = TextEditingController();
  final focus = FocusNode();
  late final history = <Destination>[roots[widget.prefs.get('startup') ?? 0]];
  final future = <Destination>[];
  void settings() => visit(const Destination('settings', '设置'));
  void forward() {
    if (future.isEmpty) return;
    focus.unfocus();
    setState(() {
      history.add(future.removeLast());
      search.text = page.kind == 'search' ? page.args['query'] : '';
    });
  }

  Destination get page => history.last;
  List<Track> local = const [];
  int? displayedUser;
  late Future<List<Chart>> charts = widget.catalog.charts();
  late Future<List<Track>> songs = homeSongs();

  @override
  void initState() {
    super.initState();
    focus.addListener(() {
      if (mounted) setState(() {});
    });
    if (widget.resume) restoreLocal();
    player.onPlayed = widget.prefs.record;
    player.listened = widget.prefs.listened;
    player.onFinish = (song, seconds) {
      if (widget.prefs.get('sync') == true &&
          session.id != null &&
          seconds > 0 &&
          song.id != null) {
        session
            .change('report', {
              'id': song.id,
              'seconds': seconds,
              'source': player.source?.kind == 'playlist'
                  ? player.source!.args['id']
                  : null,
            })
            .catchError((Object _) => null);
      }
    };
    session.addListener(sessionChanged);
    if (widget.restore) {
      if (widget.resume) resume = Resume(player);
      desktop.enabled = widget.prefs.get('media') != false;
      widget.prefs.addListener(mediaSettings);
      desktop.attach();
      session.restore();
    }
  }

  void mediaSettings() {
    desktop.enabled = widget.prefs.get('media') != false;
  }

  Future<List<Track>> homeSongs() async => session.id == null
      ? widget.catalog.songs()
      : tracks(await library('daily'));
  void sessionChanged() {
    if (!mounted) return;
    setState(() {
      if (displayedUser != session.id) {
        final starting =
            displayedUser == null &&
            player.track == null &&
            history.length == 1;
        dock = null;
        displayedUser = session.id;
        widget.prefs.owner = session.id;
        future.clear();
        history
          ..clear()
          ..add(
            starting ? roots[widget.prefs.get("startup") ?? 0] : roots.first,
          );
        search.clear();
        player.clear();
        resume?.switchAccount(session.id, prefs: widget.prefs).then((_) {
          if (mounted &&
              widget.prefs.get('auto') == true &&
              player.track != null &&
              player.selection == 0 &&
              !player.playing) {
            player.toggle();
          }
        });
        songs = homeSongs();
        charts = widget.catalog.charts();
      }
    });
  }

  void visit(Destination target) {
    focus.unfocus();
    if (identical(target, page)) return;
    setState(() {
      future.clear();
      search.text = target.kind == 'search' ? target.args['query'] : '';
      if (history.length >= 64) history.removeAt(0);
      history.add(target);
    });
  }

  void back() {
    if (history.length <= 1) return;
    focus.unfocus();
    setState(() {
      future.add(history.removeLast());
      search.text = page.kind == 'search' ? page.args['query'] : '';
    });
  }

  final localRoots = <String>{};
  Future<void> restoreLocal() async {
    final roots =
        await Preferences.channel.invokeListMethod<String>('musicAccess') ?? [];
    if (!mounted) return;
    localRoots.addAll(roots);
    final paths = (widget.prefs.get('files') as List? ?? []).cast<String>();
    setState(() {
      local = {
        for (final t in [...local, ...paths.map(Track.fromPath)]) t.path: t,
      }.values.toList();
    });
  }

  Future<void> persistLocal() async {
    if (!widget.resume) return;
    final paths = [for (final t in local) t.path!];
    widget.prefs.set('files', paths);
    localRoots.removeWhere(
      (r) => !paths.any((path) => path == r || path.startsWith('$r/')),
    );
    final saved =
        await Preferences.channel.invokeListMethod<String>(
          'musicAccess',
          localRoots.toList(),
        ) ??
        [];
    if (mounted && !saved.toSet().containsAll(localRoots)) {
      message(context, '部分路径重启后需要重新授权');
    }
  }

  void forget(Track t) {
    setState(() => local = local.where((e) => t.path != e.path).toList());
    persistLocal();
  }

  Future<void> openFiles() => importMusic(false);
  Future<void> importMusic(bool directory) async {
    try {
      final root = directory ? await widget.catalog.folder() : null;
      if (directory && root == null) return;
      final files = root == null
          ? await widget.catalog.open()
          : await widget.catalog.scan(root);
      if (!mounted) return;
      if (root != null && files.isEmpty) {
        message(context, '文件夹中没有支持的音乐');
        return;
      }
      if (root != null) {
        localRoots.add(root);
      } else {
        localRoots.addAll(files.map((s) => s.path!));
      }
      if (!mounted || files.isEmpty) return;
      local = [
        ...{
          for (final s in [...files, ...local]) s.path: s,
        }.values,
      ];
      setState(() {});
      await persistLocal();
      if (!mounted) return;
      if (directory) {
        if (page.kind != 'local') visit(const Destination('local', '本地音乐'));
        return;
      }
      visit(roots.last);
      player.source = (kind: 'local', title: '本地音乐', args: <String, dynamic>{});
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
    final shared = musicLink(q);
    if (shared != null) {
      visit(shared);
      return;
    }
    if (q.contains('st.music.163.com/listen-together/')) {
      focus.unfocus();
      if (session.id == null) {
        login(context, session);
        return;
      }
      showPair(context, multi, visit, invitation: q);
      return;
    }
    widget.prefs.remember(q);
    visit(Destination('search', '“$q”的搜索结果', {'query': q, 'kind': 'song'}));
  }

  @override
  void dispose() {
    resume?.dispose();
    multi.dispose();
    pair.dispose();
    widget.prefs.removeListener(mediaSettings);
    if (widget.restore) desktop.dispose();
    player.dispose();
    session.dispose();
    search.dispose();
    focus.dispose();
    super.dispose();
  }

  String? dock;
  void toggleDock() {
    if (MediaQuery.sizeOf(context).width < 1100 || page.kind == 'queue') {
      if (page.kind == 'queue') {
        back();
      } else {
        visit(roots.last);
      }
      return;
    }
    setState(() => dock = dock == null ? 'queue' : null);
  }

  Widget panels(BuildContext context) {
    final size = MediaQuery.sizeOf(context);
    final song = player.track;
    final split =
        dock != null &&
        size.width >= 1100 &&
        song != null &&
        page.kind != 'queue';
    const width = 394.0;
    final kind = dock == 'comments' && song?.id == null ? 'lyrics' : dock;
    final target = kind == 'queue'
        ? roots.last
        : Destination(kind ?? 'lyrics', song?.title ?? '', {'id': song?.id});
    return Row(
      children: [
        Expanded(
          child: MediaQuery(
            data: MediaQuery.of(context).copyWith(
              size: Size(size.width - (split ? width : 0), size.height),
            ),
            child: Semantics(
              key: ObjectKey(page),
              container: true,
              explicitChildNodes: true,
              child: ArtworkSurface(
                url: switch (widget.prefs.get('ambient') ?? 1) {
                  0 => null,
                  1 when page.kind != 'stage' => null,
                  _ when page.kind == 'artist' =>
                    (page.args['item'] as Json?)?['cover'],
                  _ => song?.cover,
                },
                child: body(),
              ),
            ),
          ),
        ),
        if (split)
          SizedBox(
            width: width,
            child: MediaQuery(
              data: MediaQuery.of(context)
                  .copyWith(size: Size(width, size.height)),
              child: Workspace(
                session: session,
                player: player,
                visit: visit,
                page: target,
                files: openFiles,
                queue: toggleDock,
                together: () => showPair(context, multi, visit),
                forget: forget,
                dismissSong: Workspace.of(context).dismissSong,
                back: back,
                local: local,
                child: Material(
                  color: Theme.of(context).colorScheme.surfaceContainerLow,
                  borderRadius: BorderRadius.circular(24),
                  clipBehavior: Clip.antiAlias,
                  child: Column(
                    children: [
                      Row(
                        children: [
                          const SizedBox(width: 12),
                          for (final tab in {
                            'queue': '队列',
                            'lyrics': '歌词',
                            if (song.id != null) 'comments': '评论',
                          }.entries)
                            ChoiceChip(
                              label: Text(tab.value),
                              showCheckmark: false,
                              selected: kind == tab.key,
                              onSelected: (_) => setState(() => dock = tab.key),
                            ),
                          const Spacer(),
                          IconButton(
                            tooltip: '关闭侧栏',
                            onPressed: toggleDock,
                            icon: const Icon(Icons.close_rounded),
                          ),
                        ],
                      ),
                      Expanded(
                        child: switch (kind) {
                          'queue' => TrackList(
                            title: '播放队列',
                            rows: player.queue,
                            player: player,
                            empty: const Notice('队列还是空的'),
                          ),
                          'comments' => Feed(
                            key: ValueKey(song.id),
                            page: target,
                            catalog: widget.catalog,
                          ),
                          _ => Lyrics(
                            key: ObjectKey(song),
                            track: song,
                            player: player,
                          ),
                        },
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
      ],
    );
  }

  Widget body() {
    if (session.restoring) return const Busy();
    switch (page.kind) {
      case 'discovery':
        return Discovery(
          charts,
          () => setState(() => charts = widget.catalog.charts()),
        );
      case 'daily':
        return Library(
          title: '今日推荐',
          songs: songs,
          player: player,
          retry: () => setState(() => songs = homeSongs()),
          header: Align(
            alignment: Alignment.centerLeft,
            child: TextButton(
              onPressed: () => visit(const Destination('dates', '历史推荐')),
              child: const Text('历史推荐'),
            ),
          ),
        );
      case 'home':
        if (session.id != null) {
          return Dashboard(
            key: ValueKey(session.id),
            daily: songs,
            retry: () => setState(() => songs = homeSongs()),
          );
        }
        return Library(
          key: ValueKey(session.id),
          title: '新歌推荐',
          songs: songs,
          player: player,
          retry: () => setState(() => songs = homeSongs()),
          header: Column(
            children: [
              if (session.error != null)
                Notice(session.error!, action: '重试', onTap: session.restore),

              Charts(
                future: charts,
                retry: () => setState(() => charts = widget.catalog.charts()),
                open: (c) =>
                    visit(Destination('playlist', c.title, {'id': c.id})),
              ),
            ],
          ),
        );
      case 'settings':
        return SettingsPage(player);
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
      case 'recent':
        return const RecentMusic();
      case 'local_history':
        final data = widget.prefs.recent;
        return TrackList(
          title: page.title,
          rows: data.map(Track.online).toList(),
          labels: [for (final t in data) '${t["count"]} 次'],
          player: player,
          empty: const Notice('暂无本机播放记录'),
        );
      case 'local':
        return TrackList(
          title: page.title,
          rows: local,
          header: Wrap(
            spacing: 8,
            children: [
              TextButton.icon(
                onPressed: openFiles,
                icon: const Icon(Icons.audio_file_outlined),
                label: const Text('打开文件'),
              ),
              TextButton.icon(
                onPressed: () => importMusic(true),
                icon: const Icon(Icons.create_new_folder_outlined),
                label: const Text('导入文件夹'),
              ),
            ],
          ),
          player: player,
          empty: const Notice('选择要播放的音乐'),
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

    final logged = session.id != null;
    final toolbar = Row(
      children: [
        IconButton.filledTonal(
          tooltip: '返回',
          onPressed: history.length > 1 ? back : null,
          icon: const Icon(Icons.chevron_left_rounded),
        ),
        if (wide || future.isNotEmpty)
          IconButton(
            tooltip: '前进',
            onPressed: future.isEmpty ? null : forward,
            icon: const Icon(Icons.chevron_right_rounded),
          ),
        const SizedBox(width: 10),
        Expanded(
          flex: wide ? 2 : 1,
          child: SearchBar(
            controller: search,
            focusNode: focus,
            constraints: const BoxConstraints(minHeight: 50),
            elevation: const WidgetStatePropertyAll(0),
            leading: const Padding(
              padding: EdgeInsets.only(left: 8),
              child: Icon(Icons.search_rounded),
            ),
            hintText: '搜索音乐',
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
        if (wide) const Spacer(),
        IconButton(
          tooltip: '打开本地音乐',
          onPressed: openFiles,
          icon: const Icon(Icons.folder_open_outlined),
        ),
        if (logged && player.track == null)
          IconButton(
            tooltip: '播放队列',
            onPressed: () => visit(roots.last),
            icon: const Icon(Icons.queue_music_rounded),
          ),
        if (logged)
          ListenableBuilder(
            listenable: Listenable.merge([pair, multi]),
            builder: (context, _) => IconButton(
              tooltip: multi.error ?? pair.error ?? '一起听',
              isSelected: multi.connected,
              onPressed: () => showPair(context, multi, visit),
              icon: const Icon(Icons.headphones_outlined),
              selectedIcon: Badge.count(
                count: multi.unread,
                isLabelVisible: multi.unread > 0,
                child: Icon(
                  Icons.headphones_rounded,
                  color: theme.colorScheme.primary,
                ),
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
            icon: Badge.count(
              count: session.totalUnread,
              isLabelVisible: session.totalUnread > 0,
              child: const Icon(Icons.chat_rounded),
            ),
          ),
        if (!session.restoring && !logged)
          Padding(
            padding: const EdgeInsets.only(left: 8),
            child: FilledButton(
              onPressed: () => login(context, session),
              child: const Text('登录'),
            ),
          ),
      ],
    );
    return CallbackShortcuts(
      bindings: {
        const SingleActivator(LogicalKeyboardKey.keyK, control: true):
            focus.requestFocus,
        const SingleActivator(LogicalKeyboardKey.keyK, meta: true): () {
          focus.requestFocus();
          search.selection = TextSelection(
            baseOffset: 0,
            extentOffset: search.text.length,
          );
        },
        const SingleActivator(LogicalKeyboardKey.keyO, meta: true): openFiles,
        const SingleActivator(LogicalKeyboardKey.comma, meta: true): settings,
        const SingleActivator(LogicalKeyboardKey.bracketLeft, meta: true): back,
        const SingleActivator(LogicalKeyboardKey.bracketRight, meta: true):
            forward,
        const SingleActivator(LogicalKeyboardKey.escape): () {
          if (focus.hasFocus) {
            focus.unfocus();
          } else if (dock != null && page.kind != 'queue') {
            setState(() => dock = null);
          } else if ([
            'stage',
            'queue',
            'comments',
            'settings',
          ].contains(page.kind)) {
            back();
          }
        },
        if (!focus.hasFocus) ...{
          const SingleActivator(
            LogicalKeyboardKey.arrowLeft,
            meta: true,
            includeRepeats: false,
          ): () =>
              player.step(-1),
          const SingleActivator(
            LogicalKeyboardKey.arrowRight,
            meta: true,
            includeRepeats: false,
          ): () =>
              player.step(1),
          const SingleActivator(LogicalKeyboardKey.arrowUp, meta: true): () =>
              player.setVolume((player.volume + .05).clamp(0, 1)),
          const SingleActivator(LogicalKeyboardKey.arrowDown, meta: true): () =>
              player.setVolume((player.volume - .05).clamp(0, 1)),
          const SingleActivator(
            LogicalKeyboardKey.space,
            includeRepeats: false,
          ): player.toggle,
        },
      },
      child: Focus(
        autofocus: true,
        child: Scaffold(
          body: Row(
            children: [
              Sidebar(
                wide: wide,
                roots: roots,
                selected: page,
                visit: visit,
                session: session,
                settings: settings,
              ),
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(4, 6, 14, 14),
                  child: Column(
                    children: [
                      toolbar,
                      const SizedBox(height: 6),
                      Expanded(
                        child: Material(
                          color: theme.colorScheme.surface,
                          borderRadius: BorderRadius.circular(34),
                          clipBehavior: Clip.antiAlias,
                          child: ListenableBuilder(
                            listenable: player,
                            builder: (context, _) => Workspace(
                              session: session,
                              player: player,
                              visit: visit,
                              page: page,
                              files: openFiles,
                              queue: toggleDock,
                              together: () => showPair(context, multi, visit),
                              forget: forget,
                              dismissSong: (song) => setState(
                                () => songs = songs.then(
                                  (rows) => rows
                                      .where((t) => t.id != song.id)
                                      .toList(),
                                ),
                              ),
                              back: back,
                              local: local,
                              child: Column(
                                children: [
                                  Expanded(
                                    child: Stack(
                                      fit: StackFit.expand,
                                      children: [
                                        Builder(builder: panels),
                                        if (focus.hasFocus)
                                          Suggestions(search, submit),
                                      ],
                                    ),
                                  ),
                                  if (player.track != null)
                                    Padding(
                                      padding: const EdgeInsets.all(10),
                                      child: CoverTheme(
                                        url: player.track?.cover,
                                        child: PlayerBar(
                                          player: player,
                                          showQueue: toggleDock,
                                        ),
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
