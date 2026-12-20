import 'dart:async';
import 'dart:io' show HttpClient, HttpOverrides, SecurityContext;
import 'dart:ui' show AppExitResponse;

import 'package:flutter/foundation.dart'
    show LicenseEntryWithLineBreaks, LicenseRegistry;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'ui/glyph.dart';
import 'ui/iey_menu.dart';

import 'core/account.dart';
import 'core/preferences.dart';
import 'ui/settings.dart';
import 'ui/search.dart';
import 'ui/search_page.dart';
import 'core/catalog_search.dart';
import 'core/catalog.dart';
import 'core/player.dart';
import 'core/resume.dart';
import 'core/pair.dart';
import 'core/multi.dart';
import 'ui/pair.dart';
import 'core/desktop.dart';
import 'ui/design.dart';
import 'ui/palette.dart';
import 'core/browse.dart';
import 'ui/dashboard.dart';
import 'ui/discovery.dart';
import 'ui/playlist_browser.dart';
import 'ui/home.dart';
import 'core/daily.dart';
import 'core/discussion.dart';
import 'core/inbox.dart';
import 'ui/daily.dart';
import 'ui/library.dart';
import 'ui/record_page.dart';
import 'ui/artist_page.dart';
import 'ui/queue.dart';
import 'ui/login.dart';
import 'ui/now_playing.dart';
import 'ui/listening_pane.dart';
import 'ui/workspace.dart';
import 'ui/page_deck.dart';
import 'ui/collection.dart';
import 'ui/profile.dart';
import 'ui/cloud.dart';
import 'ui/listening_stats.dart';
import 'core/personal.dart';
import 'ui/saved_media.dart';
import 'ui/saved_playlists.dart';
import 'ui/feed.dart';
import 'ui/iey_ink.dart';

void main() => runIey(IeyApp(catalog: Catalog(), restore: true, resume: true));

// NetworkImage adds per-request headers to the default user-agent. Give its
// shared client an application identity before the first artwork request.
class _IeyHttp extends HttpOverrides {
  @override
  HttpClient createHttpClient(SecurityContext? context) =>
      super.createHttpClient(context)..userAgent = 'IEY Flutter';
}

void runIey(Widget app) {
  LicenseRegistry.addLicense(() async* {
    yield LicenseEntryWithLineBreaks(const [
      'Material Symbols Rounded',
    ], await rootBundle.loadString('assets/MaterialSymbols-LICENSE.txt'));
  });
  HttpOverrides.global = _IeyHttp();
  runApp(app);
}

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
  static final _scrollBehavior = const MaterialScrollBehavior().copyWith(
    scrollbars: false,
  );
  late final prefs = Preferences(widget.resume);
  bool ready = false;
  @override
  void initState() {
    super.initState();
    ready = !widget.resume;
    PaintingBinding.instance.imageCache.maximumSizeBytes =
        Preferences.defaultImageCache;
    if (!ready) {
      prefs.load().whenComplete(() {
        if (!mounted) return;
        PaintingBinding.instance.imageCache.maximumSizeBytes =
            prefs.get('imageBytes') ?? Preferences.defaultImageCache;
        setState(() => ready = true);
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
    seed: prefs.themeSeed,
    second: prefs.appPalette?.second,
    variant: prefs.paletteStyle,
    contrast: prefs.get('contrast') == true,
    reduced:
        prefs.get('reduced') == true ||
        MediaQuery.maybeDisableAnimationsOf(context) == true,
  );
  @override
  Widget build(BuildContext context) => Prefs(
    settings: prefs,
    child: ListenableBuilder(
      listenable: prefs,
      builder: (context, _) => MaterialApp(
        scrollBehavior: _scrollBehavior,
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
  final roomKey = GlobalKey<RoomPanelState>();
  String? roomInvitation;
  String? lastFeedback;
  void roomChanged() {
    if (!mounted) return;
    final feedback = multi.feedback;
    if (feedback == lastFeedback) return;
    lastFeedback = feedback;
    if (dock != 'room' && feedback != null) message(context, feedback);
  }

  void together([String? invitation]) {
    if (session.id == null) {
      login(context, session);
      return;
    }
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      roomInvitation = invitation;
      inspected = null;
      dock = 'room';
    });
  }

  late final desktop = Desktop(player, openSearch: openSearch);
  final search = TextEditingController();
  final focus = FocusNode();
  late MusicNavigation navigation = MusicNavigation(
    roots,
    roots[widget.prefs.get('startup') ?? 0],
  );
  SearchVisit get currentSearch =>
      navigation.entry.remember(() => SearchVisit(widget.catalog, page.args));
  void syncSearch() {
    final value = page.kind == 'search' ? currentSearch.query : '';
    if (search.text != value) {
      search.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      );
    }
  }

  void queryChanged(String value) {
    if (page.kind != 'search') {
      setState(() => navigation.open(const Destination('search', '搜索')));
    }
    currentSearch.search(value);
  }

  void settings() => visit(const Destination('settings', '设置'));
  void forward() {
    if (!navigation.canForward || expanded || overlay) return;
    focus.unfocus();
    setState(() {
      navigation.forward();
      syncSearch();
    });
  }

  Destination get page => navigation.entry.page;
  List<Track> local = const [];
  int? displayedUser;
  late DiscoverFeed feed = DiscoverFeed(widget.catalog);
  late DailySelections daily = DailySelections(feed, guest: session.id == null);
  Timer? midnight;
  AppLifecycleListener? lifecycle;

  void followCalendar() {
    midnight?.cancel();
    final now = DateTime.now();
    if (calendarDay(feed.day) != calendarDay(now)) {
      setState(() {
        feed = DiscoverFeed(widget.catalog);
        daily = DailySelections(feed, guest: session.id == null);
      });
    }
    midnight = Timer(
      DateTime(now.year, now.month, now.day + 1).difference(now),
      followCalendar,
    );
  }

  @override
  void initState() {
    super.initState();
    FocusManager.instance.addListener(editingChanged);
    if (widget.resume) restoreLocal();
    player.addListener(trackChanged);
    player.onPlayed = widget.prefs.record;
    player.listened = (delta) =>
        widget.prefs.listened(delta, songId: player.track?.id);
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
    multi.addListener(roomChanged);
    if (widget.restore) {
      lifecycle = AppLifecycleListener(
        onExitRequested: () async {
          // As in PlayerState.savePlaybackOnExit, capture the live position
          // between periodic checkpoints before the engine shuts down.
          await resume?.flush();
          return AppExitResponse.exit;
        },
        onResume: followCalendar,
        onShow: () {
          visible = true;
          mail?.visible = true;
          roomKey.currentState?.windowVisible(true);
        },
        onHide: () {
          visible = false;
          midnight?.cancel();
          mail?.visible = false;
          roomKey.currentState?.windowVisible(false);
        },
      );
      followCalendar();
      if (widget.resume) resume = Resume(player);
      desktop.enabled = widget.prefs.get('media') != false;
      widget.prefs.addListener(mediaSettings);
      if (widget.resume) desktop.attach();
      session.restore();
    }
  }

  void mediaSettings() {
    desktop.enabled = widget.prefs.get('media') != false;
  }

  bool hasTrack = false;

  void trackChanged() {
    if (hasTrack == (player.track != null)) return;
    setState(() {
      hasTrack = !hasTrack;
      if (!hasTrack) expanded = false;
    });
  }

  void sessionChanged() {
    if (!mounted) return;
    setState(() {
      if (displayedUser != session.id) {
        final starting =
            displayedUser == null &&
            player.track == null &&
            navigation.starting;
        mail?.dispose();
        mail = null;
        dock = null;
        paneStorage = PageStorageBucket();
        inspected = null;
        expanded = false;
        discussion = null;
        displayedUser = session.id;
        widget.prefs.owner = session.id;
        if (session.id != null) {
          mail = Mailbox(session, widget.prefs, visible);
        }
        navigation = MusicNavigation(
          roots,
          starting ? roots[widget.prefs.get('startup') ?? 0] : roots.first,
        );
        search.clear();
        player.radio.reset();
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
        feed = DiscoverFeed(widget.catalog);
        daily = DailySelections(feed, guest: session.id == null);
      }
    });
  }

  void visit(Destination target) {
    focus.unfocus();
    if (target.kind == 'stage') {
      expand(true);
      return;
    }
    if (target.kind == 'inbox' && mail != null) {
      final id = target.args['peer'] as int?;
      if (id != null && id != 0) {
        mail!.chat((
          id: id,
          name: target.title,
          avatar: target.args['avatar'] as String?,
        ));
      }
      setState(() {
        inspected = null;
        dock = 'inbox';
      });
      return;
    }
    if (target.kind == 'room') {
      together(target.args['invitation']);
      return;
    }
    if (target.kind == 'details' || target.kind == 'comments') {
      final song = target.args['song'] as Track?;
      setState(() {
        inspected =
            song?.id != null && song?.id == player.track?.id ||
                identical(song, player.track)
            ? null
            : song;
        dock = target.kind;
      });
      return;
    }
    final listening = (expanded || overlay) && target.locate == null
        ? (
            expanded: expanded,
            pane: dock,
            song: inspected ?? player.track,
            storage: paneStorage,
          )
        : null;
    if (expanded) expand(false);
    if (overlay) closeDock();
    setState(() {
      navigation.open(target, listening: listening);
      syncSearch();
    });
  }

  void back() {
    if (overlay) {
      if (!panelBack()) closeDock();
      return;
    }
    if (expanded) {
      expand(false);
      return;
    }
    final close = navigation.entry.onBack;
    if (close != null) return close();
    if (!navigation.canBack) return;
    focus.unfocus();
    setState(() {
      final origin = navigation.entry.listening;
      navigation.back();
      if (origin != null) {
        expanded = origin.expanded && player.track != null;
        dock = origin.pane;
        paneStorage = origin.storage;
        inspected =
            const {'details', 'comments'}.contains(dock) &&
                origin.song?.id != player.track?.id
            ? origin.song
            : null;
      }
      syncSearch();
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
      await player.fromSource(const PlaySource('local', '本地音乐'), files, at: 0);
    } catch (_) {
      if (mounted) message(context, '无法打开所选文件');
    }
  }

  void submit(String raw) {
    final q = raw.trim();
    if (q.isEmpty) {
      focus.unfocus();
      queryChanged('');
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
      together(q);
      return;
    }
    widget.prefs.remember(q);
    focus.unfocus();
    queryChanged(q);
    syncSearch();
  }

  @override
  void dispose() {
    lifecycle?.dispose();
    midnight?.cancel();
    resume?.dispose();
    mail?.dispose();
    multi.removeListener(roomChanged);
    multi.dispose();
    pair.dispose();
    widget.prefs.removeListener(mediaSettings);
    if (widget.restore && widget.resume) desktop.dispose();
    player.removeListener(trackChanged);
    player.dispose();
    session.dispose();
    search.dispose();
    FocusManager.instance.removeListener(editingChanged);
    focus.dispose();
    super.dispose();
  }

  var paneStorage = PageStorageBucket();
  Discussion? discussion;
  bool editing = false;
  void editingChanged() {
    final field = FocusManager.instance.primaryFocus?.context;
    final active = field?.findAncestorWidgetOfExactType<EditableText>() != null;
    if (mounted && editing != active) setState(() => editing = active);
  }

  bool panelBack() => switch (dock) {
    'comments' => discussion?.back() == true,
    'inbox' => mail?.back() == true,
    'room' => roomKey.currentState?.back() == true,
    _ => false,
  };
  bool visible = true;
  Mailbox? mail;
  String? _dock;
  String? get dock => _dock;
  set dock(String? value) {
    _dock = value;
    mail?.open = value == 'inbox';
  }

  Track? inspected;
  bool expanded = false;
  bool get canPin => MediaQuery.sizeOf(context).width >= 1120;
  bool get pinned =>
      dock != null && canPin && widget.prefs.get('pinPanel') == true;
  bool get overlay => dock != null && !pinned;

  void expand(bool value) {
    if (value) focus.unfocus();
    setState(() => expanded = value && player.track != null);
  }

  void closeDock() => setState(() {
    dock = null;
    paneStorage = PageStorageBucket();
    inspected = null;
  });
  void toggleDock() {
    if (dock == 'queue') {
      closeDock();
      return;
    }
    if (page.kind == 'queue' && !expanded && navigation.canBack) {
      back();
      return;
    }
    focus.unfocus();
    setState(() {
      inspected = null;
      dock = 'queue';
    });
  }

  void openSearch() {
    if (!mounted || ModalRoute.of(context)?.isCurrent == false) return;
    if (expanded) expand(false);
    if (overlay) closeDock();
    if (page.kind != 'search') queryChanged('');
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      focus.requestFocus();
      search.selection = TextSelection(
        baseOffset: 0,
        extentOffset: search.text.length,
      );
    });
    WidgetsBinding.instance.scheduleFrame();
  }

  Widget surface(BuildContext context, Widget toolbar, bool wide) {
    final theme = Theme.of(context);
    final song = player.track;
    final paneWidth = pinned
        ? (MediaQuery.sizeOf(this.context).width * .30).clamp(360.0, 456.0)
        : 420.0;
    final reserve = song != null ? NowPlaying.dockHeight(context) + 24 : 0.0;
    final target = inspected ?? song;
    final selected = switch (dock) {
      'details' when target == null => 'queue',
      'lyrics' when song == null => 'queue',
      'comments' when target?.id == null => 'queue',
      _ => dock,
    };
    if (selected == 'comments' && discussion?.song != target!.id) {
      discussion = Discussion(target.id!);
    }
    final flow = widget.prefs.get('ambient') == 2;
    final colors = theme.colorScheme;
    final main = RailViewport(
      wide: wide,
      navigation: navigation,
      roots: roots,
      feed: feed,
      builder: (rail, content) => NowPlaying(
        player: player,
        expanded: expanded,
        onExpansion: expand,
        leftInset: rail,
        sidebarLyrics: pinned && selected == 'lyrics',
        child: WorkspaceFlow(enabled: flow, moving: !expanded, child: content),
      ),
      child: Padding(
        padding: const EdgeInsets.only(right: outerEdge, bottom: outerEdge),
        child: Column(
          children: [
            SizedBox(
              height: railHeader,
              child: Padding(
                padding: const EdgeInsets.only(left: 4),
                child: toolbar,
              ),
            ),
            Expanded(
              child: Material(
                color: flow
                    ? colors.surfaceContainerLow.withValues(alpha: .76)
                    : colors.surface,
                borderRadius: BorderRadius.circular(contentRadius),
                clipBehavior: Clip.antiAlias,
                child: PageDeck(
                  key: ValueKey(session.id),
                  visit: navigation.entry,
                  motion: navigation.motion,
                  inset: reserve,
                  child: Material(
                    type: MaterialType.transparency,
                    clipBehavior: Clip.hardEdge,
                    child: body(),
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
    return ListeningFrame(
      owner: session.id,
      pinned: pinned,
      paneWidth: paneWidth,
      close: closeDock,
      main: main,
      pane: selected == null
          ? null
          : MediaQuery(
              data: MediaQuery.of(context).copyWith(
                size: Size(paneWidth, MediaQuery.sizeOf(context).height),
              ),
              child: PageStorage(
                bucket: paneStorage,
                child: ListeningPane(
                  selected: selected,
                  song: target,
                  discussion: discussion,
                  mail: mail,
                  roomPanel: selected == 'room'
                      ? RoomPanel(
                          multi,
                          key: roomKey,
                          expanded: expanded,
                          invitation: roomInvitation,
                        )
                      : null,
                  pinned: pinned,
                  canPin: canPin,
                  close: closeDock,
                  choose: (value) => setState(() => dock = value),
                ),
              ),
            ),
    );
  }

  Widget body() {
    if (session.restoring) return const Busy();
    switch (page.kind) {
      case 'discovery':
        return Discovery(feed);
      case 'new':
        return NewSongs(feed);
      case 'discover':
      case 'recommended':
        return PlaylistBrowser(
          feed,
          navigation.entry.remember(
            () => PlaylistDiscovery(
              tab: page.kind == 'recommended'
                  ? PlaylistTab.recommended
                  : PlaylistTab.popular,
              category: page.args['category'] ?? '全部',
            ),
          ),
        );
      case 'search':
        return SearchPage(currentSearch, submit);
      case 'artist':
      case 'artist_albums':
      case 'artist_songs':
        return const ArtistPage();
      case 'playlist':
      case 'album':
        return const RecordPage();
      case 'daily':
      case 'past':
      case 'dates':
        return DailyPage(daily, key: ObjectKey(daily));
      case 'home':
        return Dashboard(
          feed: feed,
          key: ValueKey(session.id),
          daily: daily.read(),
          retry: () => setState(() => daily.retry()),
        );
      case 'settings':
        return SettingsPage(player);
      case 'userplaylists':
        return const SavedPlaylists();
      case 'cloud':
        return const CloudPage();
      case 'albums':
        return const SavedMediaPage(SavedMedia.albums);
      case 'artists':
        return const SavedMediaPage(SavedMedia.artists);
      case 'listener':
        return const UserProfilePage();
      case 'info':
      case 'context':
        return const SongGroupPage();
      case 'record':
        return const ListeningStatsPage();
      case 'mine':
        return const Collection();
      case 'queue':
        return const QueuePanel();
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
        final data = widget.prefs.history(const []);
        final counts = {
          for (final item in widget.prefs.recent) item['id']: item['count'],
        };
        return TrackList(
          title: page.title,
          rows: data.songs,
          days: data.days,
          labels: [for (final t in data.songs) '${counts[t.id] ?? 1} 次'],
          player: player,
          empty: const Notice('暂无本机播放记录'),
        );
      case 'local':
        return TrackList(
          title: page.title,
          rows: local,
          actions: [
            IeyMenuAnchor(
              menuChildren: [
                MenuItemButton(
                  onPressed: () => importMusic(false),
                  child: const Text('打开文件'),
                ),
                MenuItemButton(
                  onPressed: () => importMusic(true),
                  child: const Text('导入文件夹'),
                ),
              ],
              builder: (context, menu, _) => FilledButton.tonal(
                onPressed: () => menu.isOpen ? menu.close() : menu.open(),
                child: const Text('添加音乐'),
              ),
            ),
          ],
          player: player,
          empty: const Notice('选择设备上的音乐文件'),
        );
      default:
        return Feed(key: ObjectKey(page), page: page);
    }
  }

  @override
  Widget build(BuildContext context) {
    final window = MediaQuery.sizeOf(context);
    final workspaceWidth =
        window.width -
        (pinned ? (window.width * .30).clamp(360.0, 456.0) : 0.0);
    final wide = canOpenRail(context, workspaceWidth);
    final logged = session.id != null;
    final toolbar = Row(
      children: [
        HistoryControls(
          back: navigation.canBack ? back : null,
          forward: navigation.canForward ? forward : null,
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Align(
            alignment: Alignment.centerLeft,
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 480),
              child: page.kind != 'search'
                  ? SearchPill(onTap: openSearch)
                  : SearchInput(
                      controller: search,
                      focus: focus,
                      submit: submit,
                      changed: queryChanged,
                      visit: currentSearch,
                    ),
            ),
          ),
        ),
        const SizedBox(width: 6),
        if (!logged)
          QuietIconButton(
            tooltip: '打开本地音乐',
            onPressed: openFiles,
            icon: const Icon(Icons.folder_open_outlined),
          ),
        if (logged && !hasTrack)
          QuietIconButton(
            tooltip: '播放队列',
            onPressed: () => visit(roots.last),
            icon: const Icon(Glyph.queue),
          ),
        if (logged)
          ListenableBuilder(
            listenable: multi,
            builder: (_, child) =>
                multi.live ? child! : const SizedBox.shrink(),
            child: RoomButton(
              multi,
              () => dock == 'room' ? closeDock() : together(),
            ),
          ),
        if (mail case final box?)
          ListenableBuilder(
            listenable: box,
            builder: (_, _) => QuietIconButton(
              tooltip: '消息中心',
              isSelected: dock == 'inbox',
              onPressed: () => dock == 'inbox'
                  ? closeDock()
                  : visit(const Destination('inbox', '消息')),
              icon: Badge.count(
                count: box.total,
                isLabelVisible: box.total > 0,
                child: Icon(
                  dock == 'inbox' ? Glyph.comment : Glyph.commentOutline,
                ),
              ),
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
            openSearch,
        const SingleActivator(LogicalKeyboardKey.keyK, meta: true): openSearch,
        const SingleActivator(LogicalKeyboardKey.keyO, meta: true): openFiles,
        const SingleActivator(LogicalKeyboardKey.comma, meta: true): settings,
        const SingleActivator(LogicalKeyboardKey.bracketLeft, meta: true): back,
        const SingleActivator(LogicalKeyboardKey.bracketRight, meta: true):
            forward,
        const SingleActivator(LogicalKeyboardKey.escape): () {
          if (focus.hasFocus) {
            focus.unfocus();
          } else if (dock != null) {
            if (!panelBack()) closeDock();
          } else if (expanded) {
            expand(false);
          } else if (navigation.entry.onBack != null ||
              ['queue', 'settings'].contains(page.kind)) {
            back();
          }
        },
        if (!focus.hasFocus && !editing) ...{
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
          body: ListenableBuilder(
            listenable: player,
            builder: (context, _) => Workspace(
              session: session,
              player: player,
              visit: visit,
              page: page,
              entry: navigation.entry,
              files: openFiles,
              queue: toggleDock,
              together: together,
              room: multi,
              forget: forget,
              daily: daily,
              dismissSong: (song) => setState(() => daily.dismiss(song)),
              back: back,
              local: local,
              child: MediaQuery(
                data: MediaQuery.of(context)
                    .copyWith(size: Size(workspaceWidth, window.height)),
                child: Builder(builder: (ctx) => surface(ctx, toolbar, wide)),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
