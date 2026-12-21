import 'dart:async';
import 'dart:ui' show AppExitResponse;

import 'package:flutter/services.dart' show PlatformException;
import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/daily.dart';
import '../../core/local_library.dart';
import '../../core/multi.dart';
import '../../core/pair.dart';
import '../../core/playback_session.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../account/login.dart';
import '../discovery/search.dart';
import '../room/room_panel.dart';
import 'listening_pane.dart';
import 'listening_panels.dart';
import 'local_music.dart';
import 'shortcuts.dart';
import 'workspace.dart';
import 'workspace_page.dart';
import 'workspace_search.dart';
import 'workspace_toolbar.dart';
import 'workspace_viewport.dart';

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
  late final playback = PlaybackSession(session, widget.prefs);
  Player get player => playback.player;
  late final pair = PairSession(player, session);
  late final multi = MultiSession(pair);
  late final panels = ListeningPanels(session, player);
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
    if (editing) FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      panels.invitation = invitation;
      panels.show('room');
    });
  }

  late final search = WorkspaceSearch(
    widget.catalog,
    widget.prefs,
    entry: () => navigation.entry,
    start: () =>
        setState(() => navigation.open(const Destination('search', '搜索'))),
    visit: visit,
    together: together,
  );
  late MusicNavigation navigation = MusicNavigation(
    roots,
    roots[widget.prefs.startup],
  );
  void settings() => visit(const Destination('settings', '设置'));
  void forward() {
    if (!navigation.canForward || expanded || overlay) return;
    search.focus.unfocus();
    setState(() {
      navigation.forward();
      search.sync();
    });
  }

  Destination get page => navigation.entry.page;
  late final local = LocalLibrary(
    widget.catalog,
    widget.prefs.platform,
    persistent: widget.prefs.persistent,
  );
  late final files = LocalMusicActions(
    local,
    player,
    changed: () => setState(() {}),
    showLibrary: () {
      if (page.kind != 'local') visit(const Destination('local', '本地音乐'));
    },
    showQueue: () => visit(roots.last),
  );
  void openFiles() => files.pick(context, false);

  bool _sessionReady = false;
  late final calendar = DiscoveryCalendar(
    widget.catalog,
    guest: session.id == null,
    onRollover: () => setState(() {}),
  );
  AppLifecycleListener? lifecycle;

  @override
  void initState() {
    super.initState();
    FocusManager.instance.addListener(editingChanged);
    final localReady = widget.resume
        ? files.restore(context)
        : Future<void>.value();
    player.addListener(trackChanged);
    session.addListener(sessionChanged);
    multi.addListener(roomChanged);
    if (widget.restore) {
      lifecycle = AppLifecycleListener(
        onExitRequested: () async {
          await playback.flush();
          return AppExitResponse.exit;
        },
        onResume: calendar.resume,
        onShow: () {
          panels.windowVisible(true);
          calendar.resume();
        },
        onHide: () {
          panels.windowVisible(false);
          calendar.pause();
          unawaited(playback.flush());
        },
      );
      calendar.resume();
      if (widget.resume) {
        playback.attach(
          localReady: localReady,
          openSearch: openSearch,
          openSettings: settings,
        );
      }
      session.restore();
    }
  }

  Track? _activeTrack;
  bool get hasTrack => _activeTrack != null;

  void trackChanged() {
    if (identical(_activeTrack, player.track)) return;
    setState(() {
      _activeTrack = player.track;
      panels.syncDiscussion();
      if (!hasTrack) expanded = false;
    });
  }

  void sessionChanged() {
    if (!mounted || session.restoring) return;
    final initial = !_sessionReady;
    final previous = player.listenerId;
    if (!initial && previous == session.id) return;
    _sessionReady = true;
    if (initial && session.id == null) {
      // Offline restoration still owns the guest queue. Keep music and
      // searches started while authentication was pending.
      unawaited(playback.activate(initial: true));
      return;
    }
    setState(() {
      final starting =
          previous == null && player.track == null && navigation.starting;
      panels.reset(widget.prefs);
      expanded = false;
      unawaited(activatePlayback(initial));
      navigation.dispose();
      navigation = MusicNavigation(
        roots,
        starting ? roots[widget.prefs.startup] : roots.first,
      );
      search.controller.clear();
      calendar.reset(guest: session.id == null);
    });
  }

  Future<void> activatePlayback(bool initial) async {
    try {
      await playback.activate(initial: initial);
    } on PlatformException {
      if (mounted) message(context, '已退出登录，上次播放记录未能清除');
    }
  }

  void visit(Destination target) {
    search.focus.unfocus();
    if (page.kind == 'mine' &&
        target.kind == 'listener' &&
        session.id != null &&
        target.args['id'] == session.id) {
      if (overlay) closeDock();
      if (expanded) expand(false);
      return;
    }
    if (target.kind == 'stage') {
      expand(true);
      return;
    }
    if (target.kind == 'inbox' && panels.mail != null) {
      setState(() => panels.openInbox(target));
      return;
    }
    if (target.kind == 'room') {
      together(target.args['invitation']);
      return;
    }
    if (target.kind == 'details' || target.kind == 'comments') {
      setState(() => panels.show(target.kind, song: target.args['song']));
      return;
    }
    final listening = (expanded || overlay) && target.locate == null
        ? (
            expanded: expanded,
            pane: dock,
            song: panels.target,
            storage: panels.storage,
          )
        : null;
    if (expanded) expand(false);
    if (overlay) closeDock();
    setState(() {
      navigation.open(target, listening: listening);
      search.sync();
    });
  }

  void back() {
    if (overlay) {
      if (!panels.back()) closeDock();
      return;
    }
    if (expanded) {
      expand(false);
      return;
    }
    final close = navigation.entry.onBack;
    if (close != null) return close();
    if (!navigation.canBack) return;
    search.focus.unfocus();
    setState(() {
      final origin = navigation.entry.listening;
      navigation.back();
      if (origin != null) {
        expanded = origin.expanded && player.track != null;
        panels.restore(origin);
      }
      search.sync();
    });
  }

  @override
  void dispose() {
    panels.dispose();
    navigation.dispose();
    lifecycle?.dispose();
    calendar.pause();
    multi.removeListener(roomChanged);
    multi.dispose();
    pair.dispose();
    player.removeListener(trackChanged);
    playback.dispose();
    session.dispose();
    search.dispose();
    FocusManager.instance.removeListener(editingChanged);
    super.dispose();
  }

  bool editing = false;
  void editingChanged() {
    final field = FocusManager.instance.primaryFocus?.context;
    final active = field?.findAncestorWidgetOfExactType<EditableText>() != null;
    if (mounted && editing != active) setState(() => editing = active);
  }

  bool get fullQueue => page.kind == 'queue' && !expanded;

  String? get dock {
    final selected = panels.selected;
    // Keep the pinned choice so it returns when we leave the full queue.
    return fullQueue && selected == 'queue' ? null : selected;
  }

  bool expanded = false;
  bool get canPin => MediaQuery.sizeOf(context).width >= 1120;
  bool get pinned =>
      dock != null && canPin && widget.prefs.get('pinPanel') == true;
  bool get overlay => dock != null && !pinned;

  void expand(bool value) {
    if (value) search.focus.unfocus();
    setState(() => expanded = value && player.track != null);
  }

  void closeDock() => setState(panels.close);

  void toggleDock() {
    if (dock == 'queue') {
      closeDock();
      return;
    }
    if (fullQueue) {
      if (dock != null) {
        closeDock();
      } else if (navigation.canBack) {
        back();
      }
      return;
    }
    search.focus.unfocus();
    setState(() => panels.show('queue'));
  }

  void openSearch() {
    if (!mounted || ModalRoute.of(context)?.isCurrent == false) return;
    if (expanded) expand(false);
    if (overlay) closeDock();
    search.open();
  }

  @override
  Widget build(BuildContext context) {
    final selected = dock;
    final toolbar = WorkspaceToolbar(
      navigation: navigation,
      forward: forward,
      closeDock: closeDock,
      dock: dock,
      mail: panels.mail,
      search: page.kind != 'search'
          ? SearchPill(onTap: openSearch)
          : SearchInput(
              controller: search.controller,
              focus: search.focus,
              submit: search.submit,
              changed: search.change,
              visit: search.current,
            ),
    );
    return DesktopShortcuts(
      openSearch: openSearch,
      openFiles: openFiles,
      settings: settings,
      back: back,
      forward: forward,
      player: player,
      editing: editing || search.focus.hasFocus,
      escape: () {
        if (search.focus.hasFocus) {
          search.focus.unfocus();
        } else if (dock != null) {
          if (!panels.back()) closeDock();
        } else if (expanded) {
          expand(false);
        } else if (navigation.entry.onBack != null ||
            ['queue', 'settings'].contains(page.kind)) {
          back();
        }
      },
      // Releasing a text field must keep the focus inside DesktopShortcuts.
      child: FocusScope(
        autofocus: true,
        child: Scaffold(
          body: PlaybackScope(
            player: player,
            child: Workspace(
              catalog: widget.catalog,
              session: session,
              player: player,
              visit: visit,
              page: page,
              entry: navigation.entry,
              files: openFiles,
              queue: toggleDock,
              together: together,
              room: multi,
              forget: (song) => files.forget(context, song),
              daily: calendar.daily,
              dismissSong: (song) =>
                  setState(() => calendar.daily.dismiss(song)),
              back: back,
              local: local.tracks,
              child: ListeningFrame(
                owner: session.id,
                pinned: pinned,
                close: closeDock,
                forward: forward,
                main: WorkspaceViewport(
                  navigation: navigation,
                  feed: calendar.daily.feed,
                  expanded: expanded,
                  onExpansion: expand,
                  sidebarLyrics: pinned && selected == 'lyrics',
                  toolbar: toolbar,
                  child: WorkspacePage(
                    prefs: widget.prefs,
                    feed: calendar.daily.feed,
                    submit: search.submit,
                    search: page.kind == 'search' ? search.current : null,
                    retry: () => setState(() => calendar.daily.retry()),
                    importMusic: (folder) => files.pick(context, folder),
                  ),
                ),
                pane: selected == null
                    ? null
                    : PageStorage(
                        bucket: panels.storage,
                        child: ListeningPane(
                          selected: selected,
                          song: panels.target,
                          discussion: panels.discussion,
                          mail: panels.mail,
                          roomPanel: selected == 'room'
                              ? RoomPanel(
                                  multi,
                                  key: panels.roomKey,
                                  expanded: expanded,
                                  invitation: panels.invitation,
                                )
                              : null,
                          pinned: pinned,
                          canPin: canPin,
                          close: closeDock,
                          choose: (value) {
                            if (fullQueue && value == 'queue') {
                              closeDock();
                            } else {
                              setState(() => panels.selected = value);
                            }
                          },
                        ),
                      ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
