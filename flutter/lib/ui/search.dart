import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/account.dart';
import '../core/preferences.dart';
import 'workspace.dart';

final _url = RegExp(
  r'https?://(?:y\.)?music\.163\.com/(?:#/)?(?:m/)?(song|playlist|album|artist)(?:/(\d+)|/?\?([^\s#]+))',
  caseSensitive: false,
);
final _param = RegExp(r'(?:^|&)id=(\d+)(?=&|$|[^a-zA-Z0-9_.%-])');
Destination? musicLink(String text) {
  final match = _url.firstMatch(text);
  if (match == null) return null;
  final id =
      int.tryParse(match[2] ?? _param.firstMatch(match[3] ?? '')?[1] ?? '') ??
      0;
  if (id <= 0) return null;
  final kind = match[1]!.toLowerCase();
  return Destination(
    kind == 'song' ? 'single' : kind,
    const {
      'song': '歌曲',
      'album': '专辑',
      'artist': '歌手',
      'playlist': '歌单',
    }[kind]!,
    {'id': id},
  );
}

Future<void> copyLink(BuildContext context, String kind, int id) async {
  await Clipboard.setData(
    ClipboardData(text: 'https://music.163.com/$kind?id=$id'),
  );
  if (context.mounted) message(context, '已复制链接');
}

class Suggestions extends StatefulWidget {
  const Suggestions(this.controller, this.submit, {super.key});
  final TextEditingController controller;
  final ValueChanged<String> submit;
  @override
  State<Suggestions> createState() => _SuggestionsState();
}

class _SuggestionsState extends State<Suggestions> {
  Timer? timer;
  List<String> terms = [];
  String? query;
  int request = 0;
  @override
  void initState() {
    super.initState();
    widget.controller.addListener(update);
    update();
  }

  void update() {
    final q = widget.controller.text.trim();
    if (q == query) return;
    final ticket = ++request;
    timer?.cancel();
    setState(() {
      terms = [];
      query = q;
    });
    if (q.contains('://')) return;
    timer = Timer(const Duration(milliseconds: 240), () async {
      try {
        final items = await library('terms', {'query': q}) as List;
        if (mounted && request == ticket) {
          setState(() => terms = items.cast<String>());
        }
      } catch (_) {
        /* Local history is still usable offline. */
      }
    });
  }

  @override
  void dispose() {
    timer?.cancel();
    widget.controller.removeListener(update);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final recent = p.terms.where(
      (s) => s.toLowerCase().contains(query!.toLowerCase()),
    );
    return TextFieldTapRegion(
      child: Material(
        color: Theme.of(context).colorScheme.surface,
        child: ListView(
          padding: const EdgeInsets.all(20),
          children: [
            if (query!.isNotEmpty)
              ListTile(
                leading: const Icon(Icons.search),
                title: Text(
                  query!,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                onTap: () => widget.submit(query!),
              ),
            if (recent.isNotEmpty) ...[
              Row(
                children: [
                  const Expanded(child: Text('最近搜索')),
                  TextButton(
                    onPressed: () async {
                      if (await confirm(context, '清空搜索记录？', '将清除本机保存的搜索词。')) {
                        p.save('terms', []);
                      }
                    },
                    child: const Text('清空记录'),
                  ),
                ],
              ),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                children: [
                  for (final term in recent)
                    InputChip(
                      label: Text(term, overflow: TextOverflow.ellipsis),
                      onPressed: () => widget.submit(term),
                      onDeleted: () =>
                          p.save('terms', [...p.terms]..remove(term)),
                    ),
                ],
              ),
            ],
            if (terms.isNotEmpty) ...[
              const SizedBox(height: 16),
              Text(
                query!.isEmpty ? '热搜' : '搜索建议',
                style: Theme.of(context).textTheme.titleMedium,
              ),
              for (final (index, t) in terms.indexed)
                ListTile(
                  leading: Text('${index + 1}'),
                  title: Text(t),
                  onTap: () => widget.submit(t),
                ),
            ],
          ],
        ),
      ),
    );
  }
}
