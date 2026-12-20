import 'dart:async';
import 'dart:io' show FileSystemException;
import 'dart:ui' show AppExitResponse;

import 'package:flutter/services.dart' show PlatformException;
import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/catalog_search.dart';
import '../../core/daily.dart';
import '../../core/desktop.dart';
import '../../core/discussion.dart';
import '../../core/inbox.dart';
import '../../core/local_library.dart';
import '../../core/multi.dart';
import '../../core/native.dart';
import '../../core/pair.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../../core/resume.dart';
import '../account/login.dart';
import '../account/restore_notice.dart';
import '../design/theme.dart';
import '../discovery/search.dart';
import '../player/now_playing.dart';
import '../room/room_panel.dart';
import 'listening_pane.dart';
import 'page_deck.dart';
import 'shortcuts.dart';
import 'sidebar.dart';
import 'window_header.dart';
import 'workspace.dart';
import 'workspace_page.dart';
import 'workspace_toolbar.dart';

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
    this.authenticate = account,
  });
  final SessionRequest authenticate;
  final Preferences prefs;
  final Catalog catalog;
  final bool restore, resume;
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> {
  late final session = Session(
    request: widget.catalog.request,
    authenticate: widget.authenticate,
  );
  late final player = Player(request: widget.catalog.request);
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

  late final desktop = Desktop(
    player,
    openSearch: openSearch,
    openSettings: settings,
    platform: widget.prefs.platform,
  );
  final search = TextEditingController();
  final focus = FocusNode();
  late MusicNavigation navigation = MusicNavigation(
    roots,
    roots[widget.prefs.startup],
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
  late final local = LocalLibrary(
    widget.catalog,
    widget.prefs.platform,
    persistent: widget.prefs.persistent,
  );
  int? displayedUser;
  bool _sessionReady = false;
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
    final localReady = widget.resume ? restoreLocal() : Future<void>.value();
    player.addListener(trackChanged);
    player.onPlayed = widget.prefs.record;
    player.listened = (delta) =>
        widget.prefs.listened(delta, songId: player.track?.historyId);
    player.syncListening = () => widget.prefs.get('sync') == true;
    player.onReport = (report) {
      if (session.id != report.owner) return;
      session
          .change('report', {
            'id': report.song,
            'seconds': report.seconds,
            'source': report.source,
          })
          .catchError((Object _) => null);
    };
    session.addListener(sessionChanged);
    multi.addListener(roomChanged);
    if (widget.restore) {
      lifecycle = AppLifecycleListener(
        onExitRequested: () async {
          await flush();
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
          unawaited(flush());
        },
      );
      followCalendar();
      desktop.enabled = widget.prefs.get('media') != false;
      widget.prefs.addListener(mediaSettings);
      if (widget.resume) {
        final audio = desktop.attach();
        resume = Resume(
          player,
          platform: widget.prefs.platform,
          settingsReady: localReady.then((_) => audio),
        );
      }
      session.restore();
    }
  }

  Future<void> flush() async {
    await Future.wait([
      if (resume != null) resume!.flush(),
      widget.prefs.flush(),
      desktop.flush(),
    ]);
  }

  void mediaSettings() {
    desktop.enabled = widget.prefs.get('media') != false;
  }

  Track? _activeTrack;
  bool get hasTrack => _activeTrack != null;

  void trackChanged() {
    if (identical(_activeTrack, player.track)) return;
    setState(() {
      _activeTrack = player.track;
      syncDiscussion();
      if (!hasTrack) expanded = false;
    });
  }

  void sessionChanged() {
    if (!mounted || session.restoring) return;
    final initial = !_sessionReady;
    if (!initial && displayedUser == session.id) return;
    _sessionReady = true;
    if (initial && session.id == null) {
      // Offline restoration still owns the guest queue. Keep music and
      // searches started while authentication was pending.
      restorePlayback(null, autoPlay: true);
      return;
    }
    final previous = displayedUser;
    if (!initial && previous == null) unawaited(resume?.flush());
    setState(() {
      final starting =
          displayedUser == null && player.track == null && navigation.starting;
      mail?.dispose();
      mail = null;
      dock = null;
      paneStorage = PageStorageBucket();
      inspected = null;
      expanded = false;
      discussion?.dispose();
      discussion = null;
      displayedUser = session.id;
      player.listenerId = session.id;
      widget.prefs.owner = session.id;
      if (session.id != null) {
        mail = Mailbox(session, widget.prefs, visible);
      }
      navigation.dispose();
      navigation = MusicNavigation(
        roots,
        starting ? roots[widget.prefs.startup] : roots.first,
      );
      search.clear();
      player.radio.reset();
      player.clear();
      restorePlayback(
        session.id,
        autoPlay: initial,
        signedOut: session.id == null ? previous : null,
      );
      feed = DiscoverFeed(widget.catalog);
      daily = DailySelections(feed, guest: session.id == null);
    });
  }

  Future<void> restorePlayback(
    int? owner, {
    required bool autoPlay,
    int? signedOut,
  }) async {
    final store = resume;
    if (store == null) return;
    if (signedOut != null) {
      unawaited(
        store.forget(signedOut).catchError((Object error) {
          if (mounted) message(context, '已退出登录，上次播放记录未能清除');
        }),
      );
    }
    final restored = await store.switchAccount(owner);
    if (restored &&
        autoPlay &&
        mounted &&
        owner == session.id &&
        widget.prefs.get('auto') == true &&
        player.track != null &&
        player.selection == 0 &&
        !player.playing) {
      await player.toggle();
    }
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
        paneStorage = origin.storage;
        inspected =
            const {'details', 'comments'}.contains(origin.pane) &&
                origin.song?.id != player.track?.id
            ? origin.song
            : null;
        dock = origin.pane;
      }
      syncSearch();
    });
  }

  Future<void> restoreLocal() async {
    try {
      await local.restore();
      if (mounted) setState(() {});
    } on MusicError catch (error) {
      if (mounted) message(context, error.message);
    } on PlatformException {
      if (mounted) message(context, '无法恢复本地音乐的文件访问权限');
    }
  }

  Future<void> saveAccess() async {
    try {
      if (!await local.saveAccess() && mounted) {
        message(context, '部分路径重启后需要重新授权');
      }
    } on PlatformException {
      if (mounted) message(context, '无法保存本地音乐的文件访问权限');
    }
  }

  Future<void> forget(Track song) async {
    try {
      await local.forget(song);
      if (!mounted) return;
      player.localLibraryChanged();
      setState(() {});
      await saveAccess();
    } on MusicError catch (error) {
      if (mounted) message(context, error.message);
    } on PlatformException {
      if (mounted) message(context, '无法打开本地音乐库');
    }
  }

  Future<void> openFiles() => importMusic(false);
  Future<void> importMusic(bool directory) async {
    try {
      final result = await local.pick(folder: directory);
      if (!mounted || result == null) return;
      final files = result.tracks;
      if (files.isEmpty) {
        message(
          context,
          result.skipped > 0 ? '无法读取所选音乐，请检查文件格式和访问权限' : '文件夹中没有支持的音乐',
        );
        return;
      }
      if (result.skipped > 0) {
        message(context, '已跳过 ${result.skipped} 个无法读取的文件或文件夹');
      }
      if (directory) player.localLibraryChanged();
      setState(() {});
      await saveAccess();
      if (!mounted) return;
      if (directory) {
        if (page.kind != 'local') visit(const Destination('local', '本地音乐'));
        return;
      }
      visit(roots.last);
      await player.select(files, 0);
    } on MusicError catch (error) {
      if (mounted) message(context, error.message);
    } on FileSystemException {
      if (mounted) message(context, '无法读取所选文件夹');
    } on PlatformException {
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
    discussion?.dispose();
    navigation.dispose();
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
    syncDiscussion();
    mail?.open = value == 'inbox';
  }

  void syncDiscussion() {
    final id = (inspected ?? player.track)?.id;
    if (dock != 'comments' || id == null || id == discussion?.song) return;
    discussion?.dispose();
    discussion = Discussion(id, session);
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
    final flow = widget.prefs.get('ambient') == 2;
    final colors = theme.colorScheme;
    final main = RailViewport(
      wide: wide,
      navigation: navigation,
      roots: roots,
      feed: feed,
      builder: (rail, content) => ListenableBuilder(
        listenable: player,
        child: WorkspaceFlow(
          enabled: flow,
          moving: !expanded,
          child: Stack(
            fit: StackFit.expand,
            children: [
              // Hit-test the controls first. Only empty header space reaches the window.
              Positioned(
                top: 0,
                left: 0,
                right: 0,
                height: railHeader,
                child: WindowHeader(
                  platform: widget.prefs.platform,
                  back: back,
                  forward: forward,
                ),
              ),
              content,
            ],
          ),
        ),
        builder: (_, child) => NowPlaying(
          player: player,
          expanded: expanded,
          onExpansion: expand,
          leftInset: rail,
          sidebarLyrics: pinned && selected == 'lyrics',
          child: child!,
        ),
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
            const RestoreNotice(),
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
                    child: WorkspacePage(
                      prefs: widget.prefs,
                      feed: feed,
                      submit: submit,
                      search: page.kind == 'search' ? currentSearch : null,
                      retry: () => setState(() => daily.retry()),
                      importMusic: importMusic,
                    ),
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

  @override
  Widget build(BuildContext context) {
    final window = MediaQuery.sizeOf(context);
    final workspaceWidth =
        window.width -
        (pinned ? (window.width * .30).clamp(360.0, 456.0) : 0.0);
    final wide = canOpenRail(context, workspaceWidth);
    final toolbar = WorkspaceToolbar(
      navigation: navigation,
      forward: forward,
      closeDock: closeDock,
      dock: dock,
      mail: mail,
      search: page.kind != 'search'
          ? SearchPill(onTap: openSearch)
          : SearchInput(
              controller: search,
              focus: focus,
              submit: submit,
              changed: queryChanged,
              visit: currentSearch,
            ),
    );
    return DesktopShortcuts(
      openSearch: openSearch,
      openFiles: openFiles,
      settings: settings,
      back: back,
      forward: forward,
      player: player,
      editing: editing || focus.hasFocus,
      escape: () {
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
      child: Focus(
        autofocus: true,
        child: Scaffold(
          body: PlaybackScope(
            player: player,
            child: Workspace(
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
              local: local.tracks,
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
