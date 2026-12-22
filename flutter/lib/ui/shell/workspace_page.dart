import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/catalog_search.dart';
import '../../core/personal.dart';
import '../../core/preferences.dart';
import '../design/iey_menu.dart';
import '../design/theme.dart';
import '../discovery/artist_page.dart';
import '../discovery/daily.dart';
import '../discovery/dashboard.dart';
import '../discovery/discovery.dart';
import '../discovery/feed.dart';
import '../discovery/playlist_browser.dart';
import '../discovery/search_page.dart';
import '../library/cloud.dart';
import '../library/listening_stats.dart';
import '../library/my_library.dart';
import '../library/profile.dart';
import '../library/record_page.dart';
import '../library/saved_media.dart';
import '../library/saved_playlists.dart';
import '../library/track_list.dart';
import '../player/queue_view.dart';
import '../settings/settings.dart';
import 'workspace.dart';

class WorkspacePage extends StatelessWidget {
  const WorkspacePage({
    super.key,
    required this.prefs,
    required this.feed,
    required this.submit,
    required this.search,
    required this.retry,
    required this.importMusic,
  });
  final Preferences prefs;
  final DiscoverFeed feed;
  final ValueChanged<String> submit;
  final SearchVisit? search;
  final VoidCallback retry;
  final ValueChanged<bool> importMusic;
  @override
  Widget build(BuildContext context) {
    final workspace = Workspace.of(context);
    final session = workspace.session,
        player = workspace.player,
        page = workspace.page;
    final entry = workspace.entry!, local = workspace.local;
    final daily = workspace.daily!;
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
          entry.remember(
            () => PlaylistDiscovery(
              feed.catalog,
              tab: page.kind == 'recommended'
                  ? PlaylistTab.recommended
                  : PlaylistTab.popular,
              category: (page.args as PlaylistCategory?)?.category ?? '全部',
            ),
            release: (value) => value.dispose(),
          ),
        );
      case 'search':
        return SearchPage(search!, submit);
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
          retry: retry,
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
        // A profile link has its own Back destination, independent of the library tab's saved scroll.
        if (session.id != null && page.id == session.id) {
          return const Collection();
        }
        return const UserProfilePage();
      case 'record':
        return const ListeningStatsPage();
      case 'mine':
        return const Collection();
      case 'queue':
        return const QueueView();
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
        final data = prefs.plays.merge(const [], local);
        return TrackList(
          title: page.title,
          rows: data.songs,
          days: data.days,
          labels: [
            for (final t in data.songs)
              '${prefs.plays.stats(t.historyId)?.count ?? 1} 次',
          ],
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
}
