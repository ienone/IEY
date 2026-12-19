import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'core/catalog.dart';
import 'core/player.dart';
import 'ui/design.dart';
import 'ui/library.dart';
import 'ui/transport.dart';

void main() => runApp(IeyApp(catalog: Catalog()));

class IeyApp extends StatelessWidget {
  const IeyApp({super.key, required this.catalog});
  final Catalog catalog;
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'IEY Flutter',
    debugShowCheckedModeBanner: false,
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    supportedLocales: const [Locale('zh', 'CN')],
    theme: ieyTheme(Brightness.light),
    darkTheme: ieyTheme(Brightness.dark),
    home: Home(catalog: catalog),
  );
}

enum _Page { home, queue, results }

class Home extends StatefulWidget {
  const Home({super.key, required this.catalog});
  final Catalog catalog;
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> {
  final player = Player();
  final search = TextEditingController();
  final focus = FocusNode();
  late Future<List<Chart>> charts = widget.catalog.charts();
  late Future<List<Track>> songs = widget.catalog.songs();
  late Future<List<Track>> results;
  late Future<List<Track>> Function() retrySearch;
  String title = '';
  _Page page = _Page.home;
  _Page previous = _Page.home;

  void navigate(_Page next) {
    if (page == next) return;
    setState(() {
      previous = page;
      page = next;
    });
  }

  void back() {
    final target = page == _Page.queue ? previous : _Page.home;
    navigate(target);
  }

  void browse({String? query, Chart? chart}) {
    query = query?.trim();
    if (chart == null && (query == null || query.isEmpty)) {
      navigate(_Page.home);
      return;
    }
    focus.unfocus();
    if (chart != null) search.clear();
    setState(() {
      title = chart?.title ?? '“$query”的搜索结果';
      retrySearch = () => widget.catalog.songs(query: query, chart: chart?.id);
      results = retrySearch();
      page = _Page.results;
    });
  }

  Future<void> openFiles() async {
    try {
      final files = await widget.catalog.open();
      if (!mounted || files.isEmpty) return;
      navigate(_Page.queue);
      await player.select(files, 0);
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(const SnackBar(content: Text('无法打开所选文件')));
      }
    }
  }

  @override
  void dispose() {
    player.dispose();
    search.dispose();
    focus.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final wide =
        MediaQuery.sizeOf(context).width >= 940 &&
        MediaQuery.textScalerOf(context).scale(14) < 19;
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
        const SingleActivator(LogicalKeyboardKey.escape): () {
          if (focus.hasFocus) {
            focus.unfocus();
          } else {
            back();
          }
        },
      },
      child: Scaffold(
        body: Row(
          children: [
            NavigationRail(
              backgroundColor: Colors.transparent,
              extended: wide,
              minExtendedWidth: 172,
              selectedIndex: page == _Page.results ? null : page.index,
              onDestinationSelected: (i) => navigate(_Page.values[i]),
              leading: Padding(
                padding: const EdgeInsets.symmetric(vertical: 18),
                child: Text(
                  'IEY',
                  style: theme.textTheme.headlineSmall?.copyWith(
                    color: colors.primary,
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
                  icon: Icon(Icons.queue_music_rounded),
                  label: Text('播放队列'),
                ),
              ],
            ),
            Expanded(
              child: Padding(
                padding: const EdgeInsets.fromLTRB(0, 10, 14, 12),
                child: Column(
                  children: [
                    Row(
                      children: [
                        IconButton.filledTonal(
                          tooltip: '返回',
                          onPressed: page == _Page.home ? null : back,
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
                            hintText: '搜索歌曲或歌手',
                            onSubmitted: (q) => browse(query: q),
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
                                          navigate(_Page.home);
                                        },
                                        icon: const Icon(Icons.close_rounded),
                                      ),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(width: 12),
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
                      ],
                    ),
                    const SizedBox(height: 12),
                    Expanded(
                      child: Material(
                        color: colors.surface,
                        borderRadius: BorderRadius.circular(28),
                        clipBehavior: Clip.antiAlias,
                        child: ListenableBuilder(
                          listenable: player,
                          builder: (context, _) => Column(
                            children: [
                              Expanded(
                                child: switch (page) {
                                  _Page.home => Library(
                                    key: const ValueKey('home'),
                                    title: '新歌推荐',
                                    songs: songs,
                                    player: player,
                                    retry: () => setState(
                                      () => songs = widget.catalog.songs(),
                                    ),
                                    header: Charts(
                                      future: charts,
                                      retry: () => setState(
                                        () => charts = widget.catalog.charts(),
                                      ),
                                      open: (c) => browse(chart: c),
                                    ),
                                  ),
                                  _Page.results => Library(
                                    key: ValueKey(results),
                                    title: title,
                                    songs: results,
                                    player: player,
                                    retry: () =>
                                        setState(() => results = retrySearch()),
                                  ),
                                  _Page.queue => TrackList(
                                    key: const ValueKey('queue'),
                                    title: '播放队列',
                                    rows: player.queue,
                                    player: player,
                                    empty: Notice(
                                      '队列还是空的',
                                      action: '去首页选歌',
                                      onTap: () => navigate(_Page.home),
                                    ),
                                  ),
                                },
                              ),
                              if (player.track != null)
                                Padding(
                                  padding: const EdgeInsets.all(10),
                                  child: PlayerBar(
                                    player: player,
                                    showQueue: () => navigate(_Page.queue),
                                  ),
                                ),
                            ],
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
    );
  }
}
