import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/personal.dart';
import '../../core/track_view.dart';
import '../shell/workspace.dart';

String storageLabel(int bytes) {
  const units = ['B', 'KiB', 'MiB', 'GiB', 'TiB'];
  var unit = 0;
  double value = bytes.toDouble();
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit++;
  }
  final tenths = (value * 10).round();
  return '${tenths ~/ 10}${tenths % 10 == 0 ? '' : '.${tenths % 10}'} ${units[unit]}';
}

String? cloudSpace(CloudContents cloud) {
  if (cloud.used == null) return null;
  return '已用 ${storageLabel(cloud.used!)}${cloud.capacity == null ? '' : ' / ${storageLabel(cloud.capacity!)}'}';
}

class CloudTools extends StatelessWidget {
  const CloudTools(this.data, this.refresh, {super.key});
  final CloudContents data;
  final VoidCallback refresh;
  @override
  Widget build(BuildContext context) {
    final text = cloudSpace(data);
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        children: [
          Expanded(
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 6),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                spacing: 6,
                children: [
                  if (text != null)
                    Text(text, style: Theme.of(context).textTheme.labelLarge),
                  if (data.used != null && (data.capacity ?? 0) > 0)
                    LinearProgressIndicator(
                      value: (data.used! / data.capacity!).clamp(0, 1),
                    ),
                ],
              ),
            ),
          ),
          if (data.songs.isNotEmpty)
            TextButton(
              onPressed: () =>
                  manageCloud(context, songs: data.songs, refresh: refresh),
              child: const Text('管理云盘'),
            ),
          TextButton(onPressed: refresh, child: const Text('刷新')),
        ],
      ),
    );
  }
}

Future<void> manageCloud(
  BuildContext context, {
  List<Track> songs = const [],
  Track? song,
  bool deleting = false,
  VoidCallback? refresh,
}) async {
  final workspace = Workspace.of(context);
  final changed = await showDialog<bool>(
    context: context,
    builder: (_) => _CloudDialog(
      workspace.session,
      workspace.catalog,
      songs,
      song,
      deleting,
    ),
  );
  if (changed == true) {
    if (context.mounted) message(context, '已提交，正在刷新云盘');
    refresh?.call();
  }
}

class _CloudDialog extends StatefulWidget {
  const _CloudDialog(
    this.session,
    this.catalog,
    this.songs,
    this.song,
    this.deleting,
  );
  final Session session;
  final Catalog catalog;
  final List<Track> songs;
  final Track? song;
  final bool deleting;
  @override
  State<_CloudDialog> createState() => _DialogState();
}

class _DialogState extends State<_CloudDialog> {
  late Track? song = widget.song;
  late bool deleting = widget.deleting;
  late bool matching = widget.song != null && !deleting;
  late final int owner = widget.session.id!;
  final query = TextEditingController();
  Track? replacement;
  List<Track> results = const [];
  String? error;
  Timer? debounce;
  bool busy = false, searching = false;
  int ticket = 0;

  @override
  void initState() {
    super.initState();
    if (matching) match();
  }

  @override
  void dispose() {
    debounce?.cancel();
    query.dispose();
    super.dispose();
  }

  void search(String raw) {
    debounce?.cancel();
    final request = ++ticket, term = raw.trim();
    setState(() {
      error = null;
      results = const [];
      searching = matching && term.isNotEmpty;
    });
    if (!searching) return;
    debounce = Timer(const Duration(milliseconds: 300), () async {
      try {
        final rows = await widget.catalog.songs(query: term);
        if (!mounted || ticket != request) return;
        setState(() {
          results = rows;
          searching = false;
        });
      } catch (_) {
        if (mounted && ticket == request) {
          setState(() {
            error = '搜索失败，请重试';
            searching = false;
          });
        }
      }
    });
  }

  void match() {
    matching = true;
    query.text = song!.title;
    search(query.text);
  }

  void back() {
    if (busy) return;
    if (replacement != null) {
      setState(() {
        error = null;
        replacement = null;
      });
    } else if (song == null || widget.song != null) {
      Navigator.pop(context);
    } else {
      setState(() {
        if (matching || deleting) {
          matching = deleting = false;
        } else {
          song = null;
        }
      });
      query.clear();
      search('');
    }
  }

  Future<void> change() async {
    if (widget.session.id != owner) return;
    setState(() {
      busy = true;
      error = null;
    });
    try {
      await widget.session.change(deleting ? 'remove_cloud' : 'match_cloud', {
        'song': song!.id,
        if (!deleting) 'target': replacement!.id,
      });
      if (mounted) Navigator.pop(context, true);
    } catch (_) {
      if (mounted) {
        setState(() {
          busy = false;
          error = '未能确认结果，请刷新云盘后检查';
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final changed = replacement;
    final t = Theme.of(context);
    final ready = deleting || changed != null;
    final needle = query.text.trim().toLowerCase();
    final rows = matching
        ? results
        : widget.songs.where((s) => matchesTrack(s, needle)).toList();
    return PopScope(
      canPop: !busy,
      child: AlertDialog(
        title: Text(
          deleting
              ? '从云盘删除？'
              : changed != null
              ? '确认匹配？'
              : matching
              ? '纠正匹配'
              : '管理云盘',
        ),
        scrollable: true,
        content: SizedBox(
          width: 428,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            spacing: 10,
            children: [
              if (song != null) Text('《${song!.title}》　${song!.artist}'),
              if (deleting)
                const Text('所有设备的云盘都会移除这首歌，无法撤销。')
              else if (changed != null)
                Text('匹配到《${changed.title}》　${changed.artist}　${changed.album}')
              else if (song != null && !matching) ...[
                TextButton(onPressed: match, child: const Text('纠正匹配')),
                TextButton(
                  onPressed: () => setState(() => deleting = true),
                  child: Text(
                    '从云盘删除',
                    style: TextStyle(color: t.colorScheme.error),
                  ),
                ),
              ] else ...[
                TextField(
                  controller: query,
                  autofocus: true,
                  onChanged: search,
                  decoration: InputDecoration(
                    labelText: matching ? '搜索网易云曲库' : '查找云盘歌曲',
                  ),
                ),
                if (searching)
                  const LinearProgressIndicator()
                else if (rows.isEmpty && error == null && needle.isNotEmpty)
                  const Text('没有找到歌曲'),
                if (rows.isNotEmpty)
                  SizedBox(
                    height: (rows.length * 56.0).clamp(56.0, 300.0),
                    child: ListView.builder(
                      itemCount: rows.length,
                      itemBuilder: (_, i) {
                        final item = rows[i];
                        return TextButton(
                          style: TextButton.styleFrom(
                            alignment: Alignment.centerLeft,
                          ),
                          onPressed: () => setState(() {
                            if (matching) {
                              replacement = item;
                            } else {
                              song = item;
                            }
                          }),
                          child: Text(
                            [
                              item.title,
                              item.artist,
                              item.album,
                            ].where((e) => e.isNotEmpty).join('　'),
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                          ),
                        );
                      },
                    ),
                  ),
              ],
              if (error != null)
                Text(error!, style: TextStyle(color: t.colorScheme.error)),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: busy ? null : back,
            child: Text(
              song == null || widget.song != null && changed == null
                  ? '关闭'
                  : '返回',
            ),
          ),
          if (ready)
            FilledButton(
              onPressed: busy ? null : change,
              style: deleting
                  ? FilledButton.styleFrom(backgroundColor: t.colorScheme.error)
                  : null,
              child: Text(deleting ? '永久删除' : '确认匹配'),
            ),
        ],
      ),
    );
  }
}
