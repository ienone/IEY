import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../core/browse.dart';
import '../../core/catalog.dart';
import '../../core/catalog_search.dart';
import '../../core/multi.dart';
import '../../core/native.dart';
import '../../core/personal.dart';
import '../../core/preferences.dart';
import '../../core/track_view.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/moving_label.dart';
import '../design/shelf.dart';
import '../design/theme.dart';
import '../discovery/catalog_tiles.dart';
import '../shell/pane_stack.dart';
import '../shell/workspace.dart';
import 'room_songs.dart';

enum _Source {
  songs('歌曲', '搜索歌曲或歌手'),
  playlists('我的歌单', '查找我的歌单'),
  albums('收藏专辑', '查找收藏的专辑或歌手');

  const _Source(this.label, this.hint);
  final String label, hint;
}

/// Selection spans all three sources. Insertion order is the requested order
/// in the room, even after changing queries or opening a different playlist.
class RoomPicker extends StatefulWidget {
  const RoomPicker(this.room, this.back, {super.key});
  final MultiSession room;
  final VoidCallback back;
  @override
  State<RoomPicker> createState() => RoomPickerState();
}

class RoomPickerState extends State<RoomPicker> {
  MultiSession get m => widget.room;
  final selected = <int, Track>{};
  final added = <int>{};
  final fields = {
    for (final item in _Source.values) item: TextEditingController(),
  };
  final reveal = RowReveal();
  Timer? delay;
  _Source _source = _Source.songs;
  CatalogPage<Track>? results;
  late final albums = m.pair.session.music.saved(SavedMedia.albums);
  RecordVisit? record;
  String? title;
  List<Track>? quick;
  bool multiple = false, loadingAll = false, adding = false, stopping = false;
  int total = 0, progress = 0, loadId = 0;
  String get term => fields[_source]!.text.trim();
  bool get locked => m.busy || loadingAll || adding;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (quick == null) _suggest();
  }

  Future<void> _suggest() async {
    final w = Workspace.of(context), prefs = Prefs.of(context);
    quick = const [];
    final recent = await w.session.recent().catchError((_) => const <Json>[]);
    if (!mounted) return;
    // Only service tracks can be added to a room.
    final history = prefs.plays.merge(recent, const []).songs;
    final daily = await w.daily
        ?.read()
        .then((d) => d.songs)
        .catchError((_) => const <Track>[]);
    if (!mounted) return;
    final player = m.pair.player;
    final existing = {for (final track in player.queue) track.id};
    final unique = <int>{};
    final raw = [
      if (m.active) ...[?player.track, ...player.queue.take(50)],
      ...history.take(20),
      ...?daily?.take(20),
    ].where((s) => s.id != null && unique.add(s.id!)).toList();
    setState(
      () => quick = m.active
          ? raw
          : [
              ...raw.where((t) => !existing.contains(t.id)),
              ...raw.where((t) => existing.contains(t.id)),
            ],
    );
  }

  @override
  void dispose() {
    delay?.cancel();
    results?.dispose();
    record?.dispose();
    for (final field in fields.values) {
      field.dispose();
    }
    super.dispose();
  }

  void change() {
    if (_source != _Source.songs) {
      setState(() {});
      return;
    }
    delay?.cancel();
    final query = term;
    final search = query.isEmpty
        ? null
        : CatalogSearch(Workspace.of(context).catalog, query).songs;
    results?.dispose();
    setState(() => results = search);
    if (search != null) {
      delay = Timer(const Duration(milliseconds: 260), () {
        if (mounted && search == results) search.loadMore();
      });
    }
  }

  void _selectSource(_Source value) {
    FocusScope.of(context).focusedChild?.unfocus();
    setState(() => _source = value);
    if (value == _Source.albums && albums.items.isEmpty && !albums.complete) {
      albums.loadMore();
    }
  }

  void open(BuildContext context, Json item, String name) {
    FocusScope.of(context).focusedChild?.unfocus();
    reveal.capture(context);
    final target = RecordVisit(
      m.pair.session,
      item['id'],
      _source == _Source.albums,
    )..resume();
    setState(() {
      record?.dispose();
      loadingAll = false;
      title = name;
      record = target;
    });
  }

  bool up() {
    if (record == null) return false;
    FocusScope.of(context).focusedChild?.unfocus();
    setState(() {
      record?.dispose();
      record = null;
      title = null;
      loadingAll = false;
      ++loadId;
    });
    return true;
  }

  void choose(Track song) {
    if (locked || song.id == null) return;
    if (!multiple) {
      submit([song]);
      return;
    }
    setState(() {
      if (selected.remove(song.id) == null) selected[song.id!] = song;
    });
  }

  Future<void> submit(List<Track> songs) async {
    if (adding || m.busy || songs.isEmpty) return;
    FocusScope.of(context).focusedChild?.unfocus();
    setState(() {
      adding = true;
      stopping = false;
      progress = 0;
      total = songs.length;
    });
    await m.addSongs(songs, (song) {
      if (!mounted) return;
      setState(() {
        added.add(song.id!);
        selected.remove(song.id);
        progress++;
      });
    }, cancelled: () => !mounted || stopping);
    if (!mounted) return;
    setState(() {
      adding = false;
      stopping = false;
      if (progress == total) {
        multiple = false;
        selected.clear();
      }
    });
  }

  Future<void> whole(RecordVisit data) async {
    final id = ++loadId;
    bool current() =>
        mounted && loadingAll && loadId == id && identical(record, data);
    setState(() => loadingAll = true);
    await data.load(requireAll: current);
    if (!current()) return;
    setState(() {
      loadingAll = false;
      if (data.complete && multiple) {
        final queued = _queued();
        for (final s in data.tracksLoaded) {
          if (s.id != null && !queued.contains(s.id) && !added.contains(s.id)) {
            selected[s.id!] = s;
          }
        }
      }
    });
  }

  Set<int?> _queued() =>
      m.active ? const <int?>{} : {for (final s in m.pair.player.queue) s.id};
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), data = record;
    return Column(
      children: [
        SizedBox(
          height: 56,
          child: Row(
            children: [
              QuietIconButton(
                tooltip: data == null ? '返回一起听' : '返回${_source.label}',
                onPressed: widget.back,
                icon: const Icon(Glyph.back),
              ),
              Expanded(
                child: MovingLabel(
                  title ?? '点歌',
                  style: t.textTheme.titleLarge,
                ),
              ),
              TextButton(
                onPressed: adding || m.busy
                    ? null
                    : () => setState(() {
                        if (multiple) {
                          selected.clear();
                          loadingAll = false;
                          ++loadId;
                        }
                        multiple = !multiple;
                      }),
                child: Text(multiple ? '取消' : '多选'),
              ),
            ],
          ),
        ),
        if (m.problem case final error?)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Text(
              error,
              style: t.textTheme.bodySmall?.copyWith(
                color: t.colorScheme.error,
              ),
            ),
          ),
        Expanded(
          child: PaneStack(
            reveal: reveal,
            main: _main(),
            detail: data == null
                ? null
                : ListenableBuilder(
                    key: ValueKey((data.album, data.id)),
                    listenable: data,
                    builder: (_, _) => _tracks(data.tracksLoaded, data: data),
                  ),
          ),
        ),
        if (multiple)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Row(
              spacing: 8,
              children: [
                if (loadingAll) ...[
                  const Expanded(child: Text('正在读取歌单')),
                  FilledButton.tonal(
                    onPressed: () => setState(() {
                      loadingAll = false;
                      ++loadId;
                    }),
                    child: const Text('停止'),
                  ),
                ] else if (adding) ...[
                  Expanded(child: Text('已添加 $progress / $total 首')),
                  if (m.active)
                    FilledButton.tonal(
                      onPressed: stopping
                          ? null
                          : () => setState(() => stopping = true),
                      child: Text(stopping ? '正在停止' : '停止'),
                    ),
                ] else ...[
                  TextButton(
                    onPressed: selected.isEmpty
                        ? null
                        : () => setState(selected.clear),
                    child: const Text('清空'),
                  ),
                  Expanded(
                    child: FilledButton(
                      onPressed: m.busy || selected.isEmpty
                          ? null
                          : () => submit(selected.values.toList()),
                      child: Text(
                        selected.isEmpty ? '请选择歌曲' : '添加 ${selected.length} 首',
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ),
      ],
    );
  }

  Widget _main() {
    final field = fields[_source]!;
    return Column(
      children: [
        ConnectedChoices(
          choices: {for (final s in _Source.values) s: s.label},
          selected: _source,
          onSelect: _selectSource,
        ),
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 8),
          child: TextField(
            key: ValueKey(_source),
            controller: field,
            onChanged: (_) => change(),
            decoration: InputDecoration(
              filled: true,
              hintText: _source.hint,
              isDense: true,
              prefixIcon: const Icon(Glyph.search),
              suffixIcon: field.text.isEmpty
                  ? null
                  : QuietIconButton(
                      tooltip: '清空',
                      onPressed: () {
                        field.clear();
                        change();
                      },
                      icon: const Icon(Glyph.close),
                    ),
              border: OutlineInputBorder(
                borderRadius: BorderRadius.circular(24),
                borderSide: BorderSide.none,
              ),
            ),
          ),
        ),
        Expanded(
          child: switch (_source) {
            _Source.playlists => _collections(null),
            _Source.albums => ListenableBuilder(
              listenable: albums,
              builder: (_, _) => _collections(albums),
            ),
            _Source.songs =>
              results == null
                  ? _tracks(quick ?? const [])
                  : ListenableBuilder(
                      listenable: results!,
                      builder: (_, _) => _tracks(results!.items, page: results),
                    ),
          },
        ),
      ],
    );
  }

  Widget _collections(CatalogPage<Json>? page) {
    final t = Theme.of(context), session = m.pair.session;
    if (page == null && session.lists.isEmpty) {
      if (session.syncing) return const Busy();
      if (session.syncError != null) {
        return Notice('歌单加载失败', action: '重试', onTap: session.refresh);
      }
    }
    final needle = term.toLowerCase();
    final rows = (page?.items ?? session.lists).where((item) {
      final title = item['favorites'] == true
          ? '我喜欢的音乐'
          : item['title'] as String;
      return title.toLowerCase().contains(needle) ||
          page != null &&
              (catalogByline(item) ?? '').toLowerCase().contains(needle);
    }).toList();
    return ListView.separated(
      key: PageStorageKey(('room-sources', _source, needle)),
      itemCount: rows.length + 1,
      separatorBuilder: (_, _) => const SizedBox(height: 2),
      itemBuilder: (context, i) {
        if (i == rows.length) {
          return _tail(
            page,
            rows.isEmpty
                ? needle.isNotEmpty
                      ? '没有匹配的结果'
                      : page != null
                      ? '还没有收藏专辑'
                      : '还没有歌单'
                : null,
          );
        }
        final item = rows[i], liked = item['favorites'] == true;
        final name = liked ? '我喜欢的音乐' : item['title'] as String;
        final kind = liked
            ? ''
            : item['owner'] == session.id
            ? '自建  '
            : '收藏  ';
        final subtitle = page != null
            ? catalogByline(item) ?? ''
            : '$kind${item['size']} 首';
        return Builder(
          builder: (row) => Material(
            color: t.colorScheme.surfaceContainer,
            borderRadius: roomCorners(i, rows.length),
            clipBehavior: Clip.antiAlias,
            child: IeyInk(
              onTap: () => open(row, item, name),
              child: Padding(
                padding: const EdgeInsets.all(10),
                child: Row(
                  spacing: 12,
                  children: [
                    Artwork(item['cover'], size: 48, radius: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          MovingLabel(
                            name,
                            style: t.textTheme.titleSmall,
                            hoverOnly: true,
                          ),
                          if (subtitle.isNotEmpty)
                            MovingLabel(
                              subtitle,
                              hoverOnly: true,
                              style: t.textTheme.bodySmall?.copyWith(
                                color: t.colorScheme.onSurfaceVariant,
                              ),
                            ),
                        ],
                      ),
                    ),
                    const Icon(Glyph.forward, size: 20),
                  ],
                ),
              ),
            ),
          ),
        );
      },
    );
  }

  Widget _tail(CatalogPage<Object>? page, String? empty) {
    if (page != null && !page.complete) {
      if (page.error != null) {
        return Center(
          child: TextButton(
            onPressed: page.loadMore,
            child: const Text('加载失败，点此重试'),
          ),
        );
      }
      if (page.busy || page == results && delay?.isActive == true) {
        return const SizedBox(height: 48, child: Busy());
      }
      return PageEnd(key: ValueKey((page, page.offset)), load: page.loadMore);
    }
    return empty == null
        ? const SizedBox.shrink()
        : Padding(padding: const EdgeInsets.all(16), child: Text(empty));
  }

  Widget _tracks(
    List<Track> rows, {
    CatalogPage<Track>? page,
    RecordVisit? data,
  }) {
    final t = Theme.of(context), c = t.colorScheme;
    final songs = rows.where((s) => s.id != null).toList();
    final queued = _queued();
    final available = multiple
        ? songs
              .where((s) => !added.contains(s.id) && !queued.contains(s.id))
              .toList()
        : const <Track>[];
    final all =
        available.isNotEmpty &&
        available.every((s) => selected.containsKey(s.id));
    final full = data != null && data.detail != null && !data.complete;
    final label = loadingAll
        ? '已读取 ${data?.tracksLoaded.length} / ${data?.total} 首'
        : full
        ? '全选歌单'
        : all
        ? '取消全选'
        : page != null && !page.complete
        ? '全选已加载的 ${available.length} 首'
        : '全选';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (multiple)
          TextButton(
            onPressed: locked || available.isEmpty && !full
                ? null
                : () {
                    if (full) {
                      whole(data);
                      return;
                    }
                    setState(() {
                      for (final s in available) {
                        if (all) {
                          selected.remove(s.id);
                        } else {
                          selected[s.id!] = s;
                        }
                      }
                    });
                  },
            child: Text(label),
          ),
        Expanded(
          child: ListView.separated(
            key: PageStorageKey(('room-picker', _source, data?.id, term)),
            itemCount: songs.length + 1,
            separatorBuilder: (_, _) => const SizedBox(height: 2),
            itemBuilder: (_, i) {
              if (i == songs.length) {
                if (data != null && !data.complete) {
                  if (data.error != null) {
                    return Center(
                      child: TextButton(
                        onPressed: data.load,
                        child: const Text('加载失败，点此重试'),
                      ),
                    );
                  }
                  if (data.loading || loadingAll) {
                    return const SizedBox(height: 48, child: Busy());
                  }
                  return PageEnd(
                    key: ValueKey((data, songs.length)),
                    load: data.next,
                  );
                }
                return _tail(
                  page,
                  songs.isEmpty
                      ? page == null && data == null
                            ? '搜索一首歌开始吧'
                            : '没有可点的歌曲'
                      : null,
                );
              }
              final song = songs[i],
                  chosen = selected.containsKey(song.id),
                  done = added.contains(song.id),
                  present = queued.contains(song.id);
              return Material(
                color: chosen ? c.secondaryContainer : c.surfaceContainer,
                borderRadius: roomCorners(i, songs.length),
                clipBehavior: Clip.antiAlias,
                child: Semantics(
                  selected: multiple ? chosen : null,
                  child: IeyInk(
                    onTap: locked || done || present
                        ? null
                        : () => choose(song),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 9,
                      ),
                      child: Row(
                        spacing: 12,
                        children: [
                          Artwork(song.cover, size: 42, radius: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                MovingLabel(
                                  song.title,
                                  maxLines: 2,
                                  hoverOnly: true,
                                  style: t.textTheme.titleSmall,
                                ),
                                MovingLabel(
                                  song.artist,
                                  hoverOnly: true,
                                  style: t.textTheme.bodySmall?.copyWith(
                                    color: c.onSurfaceVariant,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          if (done || present)
                            Text(
                              done ? '已添加' : '已在队列',
                              style: t.textTheme.labelMedium?.copyWith(
                                color: done ? c.primary : c.onSurfaceVariant,
                              ),
                            )
                          else if (multiple)
                            ExcludeSemantics(
                              child: IgnorePointer(
                                child: Checkbox(
                                  value: chosen,
                                  onChanged: locked ? null : (_) {},
                                ),
                              ),
                            )
                          else
                            Icon(Glyph.add, color: c.primary),
                        ],
                      ),
                    ),
                  ),
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}
