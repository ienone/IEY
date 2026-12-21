import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/discussion.dart';
import '../../core/inbox.dart';
import '../../core/player.dart';
import '../../core/preferences.dart';
import '../room/room_panel.dart';
import 'navigation.dart';

/// The panel may describe a different track from the one playing. Keep the
/// inspected song, scroll position and nested navigation together.
class ListeningPanels {
  ListeningPanels(this.session, this.player);
  final Session session;
  final Player player;
  final roomKey = GlobalKey<RoomPanelState>();
  String? invitation;
  Track? _inspected;
  Track? get target => _inspected ?? player.track;
  var storage = PageStorageBucket();
  Discussion? discussion;
  bool back() => switch (selected) {
    'comments' => discussion?.back() == true,
    'inbox' => mail?.back() == true,
    'room' => roomKey.currentState?.back() == true,
    _ => false,
  };
  bool _visible = true;
  Mailbox? mail;
  String? _selection;
  String? get selected {
    final song = player.track;
    return switch (_selection) {
      'details' when target == null => 'queue',
      'lyrics' when song == null => 'queue',
      'comments' when target?.id == null => 'queue',
      _ => _selection,
    };
  }

  set selected(String? value) {
    _selection = value;
    syncDiscussion();
    mail?.open = value == 'inbox';
  }

  void syncDiscussion() {
    final id = target?.id;
    if (selected != 'comments' || id == null || id == discussion?.song) return;
    discussion?.dispose();
    discussion = Discussion(id, session);
  }

  void show(String? pane, {Track? song}) {
    _inspected =
        identical(song, player.track) ||
            song?.id != null && song?.id == player.track?.id
        ? null
        : song;
    selected = pane;
  }

  void openInbox(Destination target) {
    final id = target.args['peer'] as int?;
    if (id != null && id != 0) {
      mail!.chat((
        id: id,
        name: target.title,
        avatar: target.args['avatar'] as String?,
      ));
    }
    show('inbox');
  }

  void restore(ListeningReturn origin) {
    storage = origin.storage;
    final inspect = origin.pane == 'details' || origin.pane == 'comments';
    show(origin.pane, song: inspect ? origin.song : null);
  }

  void windowVisible(bool value) {
    _visible = value;
    mail?.visible = value;
    roomKey.currentState?.windowVisible(value);
  }

  void close() {
    show(null);
    storage = PageStorageBucket();
  }

  void reset(Preferences prefs) {
    close();
    invitation = null;
    discussion?.dispose();
    discussion = null;
    mail?.dispose();
    mail = session.id == null ? null : Mailbox(session, prefs, _visible);
  }

  void dispose() {
    discussion?.dispose();
    mail?.dispose();
  }
}
