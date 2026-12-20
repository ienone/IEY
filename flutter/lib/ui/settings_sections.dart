import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/preferences.dart';
import 'login_cover.dart';
import 'settings_group.dart';
import 'workspace.dart';

class HistorySettings extends StatelessWidget {
  const HistorySettings({super.key});
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final error = Theme.of(context).colorScheme.error;
    Widget clear(String name, String detail, String description, String key) =>
        SettingsRow(
          name,
          detail: detail,
          trailing: Row(
            mainAxisSize: MainAxisSize.min,
            spacing: 6,
            children: [
              Icon(Icons.delete_outline_rounded, size: 18, color: error),
              Text('清空', style: TextStyle(color: error)),
            ],
          ),
          onTap: () async {
            if (await confirm(context, '清空$name？', description) &&
                context.mounted) {
              p.save(key, []);
            }
          },
        );
    return Column(
      children: [
        SettingsGroup('播放记录', [
          if (p.owner != null)
            p.toggle('sync', '同步到网易云', false, detail: '歌曲自然播完后同步实际收听时长'),
          p.toggle('record', '记录本机播放', true, detail: '按账号保存最近 100 首歌和播放次数'),
          if (p.recent.isNotEmpty)
            clear(
              '本机播放记录',
              '本机已记录 ${p.recent.length} 首歌曲',
              '将清除当前账号在本机保存的最近播放记录。',
              'recent',
            ),
        ]),
        SettingsGroup('搜索记录', [
          SettingSwitch('保存最近搜索', p.get('storeSearch') ?? true, (v) async {
            if (!v && p.terms.isNotEmpty) {
              if (!await confirm(context, '关闭搜索记录？', '将清除本机保存的搜索词。') ||
                  !context.mounted) {
                return;
              }
              p.save('terms', []);
            }
            p.set('storeSearch', v);
          }, detail: '关闭后清除已保存的搜索词'),
          if (p.terms.isNotEmpty)
            clear(
              '搜索记录',
              '已保存 ${p.terms.length} 条搜索记录',
              '将清除本机保存的搜索词。',
              'terms',
            ),
        ]),
      ],
    );
  }
}

class KeyboardSettings extends StatelessWidget {
  const KeyboardSettings({super.key});
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    Widget shortcuts(String label, Map<String, String> entries) =>
        SettingsGroup(label, [
          for (final e in entries.entries)
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
              constraints: const BoxConstraints(minHeight: 52),
              child: Row(
                spacing: 4,
                children: [
                  Expanded(child: Text(e.key, style: t.textTheme.bodyLarge)),
                  for (final key in e.value.split(' '))
                    Container(
                      decoration: BoxDecoration(
                        border: Border.all(color: c.outlineVariant),
                        color: c.surfaceContainerHigh,
                        borderRadius: BorderRadius.circular(7),
                      ),
                      constraints: const BoxConstraints(
                        minHeight: 28,
                        minWidth: 30,
                      ),
                      padding: const EdgeInsets.symmetric(
                        vertical: 3,
                        horizontal: 6,
                      ),
                      child: Center(
                        child: Text(key, style: t.textTheme.labelLarge),
                      ),
                    ),
                ],
              ),
            ),
        ], joined: true);
    return Column(
      children: [
        shortcuts('播放控制', {
          '播放或暂停': '空格',
          '上一首': '⌘ ←',
          '下一首': '⌘ →',
          '提高音量': '⌘ ↑',
          '降低音量': '⌘ ↓',
        }),
        shortcuts('导航', {
          '返回': '⌘ [',
          '前进': '⌘ ]',
          '搜索': '⌘ K',
          '打开本地音乐': '⌘ O',
          '设置': '⌘ ,',
          '收起播放面板': 'Esc',
        }),
        shortcuts('窗口', {
          '关闭窗口': '⌘ W',
          '最小化': '⌘ M',
          '切换全屏': '⌃ ⌘ F',
          '隐藏应用': '⌘ H',
          '退出应用': '⌘ Q',
        }),
      ],
    );
  }
}

class StorageSettings extends StatefulWidget {
  const StorageSettings({super.key});
  @override
  State<StorageSettings> createState() => _StorageState();
}

class _StorageState extends State<StorageSettings> {
  final cache = PaintingBinding.instance.imageCache;
  bool cleared = false;
  String mb(int bytes) => '${(bytes / 1000000).toStringAsFixed(1)} MB';
  Future<void> edit() async {
    final prefs = Prefs.of(context);
    var limit = (cache.maximumSizeBytes / 1000000).round();
    final answer = await showDialog<int>(
      context: context,
      builder: (context) => StatefulBuilder(
        builder: (context, set) => AlertDialog(
          title: const Text('内存缓存上限'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text('超出上限时，优先移除最近较少使用的图片。'),
              const SizedBox(height: 18),
              TextFormField(
                autofocus: true,
                initialValue: limit.toString(),
                keyboardType: TextInputType.number,
                inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                onChanged: (v) => set(() => limit = int.tryParse(v) ?? 0),
                decoration: const InputDecoration(
                  border: OutlineInputBorder(),
                  suffixText: 'MB',
                  helperText: '4 至 256 MB',
                ),
              ),
              TextButton(
                onPressed: () =>
                    Navigator.pop(context, Preferences.defaultImageCache),
                child: Text('恢复默认（${mb(Preferences.defaultImageCache)}）'),
              ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: limit < 4 || limit > 256
                  ? null
                  : () => Navigator.pop(context, limit * 1000000),
              child: const Text('保存'),
            ),
          ],
        ),
      ),
    );
    if (answer == null || !mounted) return;
    prefs.set('imageBytes', answer);
    setState(() => cache.maximumSizeBytes = answer);
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), color = t.colorScheme.tertiary;
    final used = cache.currentSizeBytes;
    return SettingsGroup('封面与头像', [
      Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          spacing: 8,
          children: [
            Row(
              children: [
                Expanded(child: Text('内存缓存', style: t.textTheme.bodyLarge)),
                Text(
                  mb(used),
                  style: t.textTheme.titleMedium?.copyWith(color: color),
                ),
              ],
            ),
            LinearProgressIndicator(
              value: (used / cache.maximumSizeBytes).clamp(0, 1),
              minHeight: 6,
              color: color,
              backgroundColor: color.withValues(alpha: .16),
            ),
            Row(
              children: [
                Expanded(
                  child: Text(
                    '上限 ${mb(cache.maximumSizeBytes)}',
                    style: t.textTheme.bodySmall,
                  ),
                ),
                TextButton(onPressed: edit, child: const Text('调整上限')),
              ],
            ),
          ],
        ),
      ),
      SettingsRow(
        cleared ? '图片缓存已清理' : '清理后，浏览时会重新加载图片',
        trailing: FilledButton.tonal(
          onPressed: used == 0
              ? null
              : () => setState(() {
                  cache.clear();
                  cleared = true;
                }),
          child: const Text('清理缓存'),
        ),
      ),
    ], joined: true);
  }
}

class AboutSettings extends StatefulWidget {
  const AboutSettings({super.key});
  @override
  State<AboutSettings> createState() => _AboutState();
}

class _AboutState extends State<AboutSettings> {
  late final version = Preferences.channel.invokeMethod<String>('version');
  bool checking = false;
  String? messageText, latest;
  Future<void> open(String page) async {
    final opened = await Preferences.channel.invokeMethod<bool>(
      'project',
      page,
    );
    if (mounted && opened != true) message(context, '无法打开链接');
  }

  Future<void> check() async {
    if (latest != null) return open('latest');
    setState(() => checking = true);
    final http = HttpClient()..connectionTimeout = const Duration(seconds: 10);
    try {
      final current = await version;
      final request = await http.getUrl(
        Uri.https('api.github.com', '/repos/ienone/IEY/releases/latest'),
      );
      final result = await request.close().timeout(const Duration(seconds: 12));
      if (result.statusCode == 404) {
        messageText = '暂无正式版本';
        return;
      }
      final data =
          jsonDecode(await result.transform(utf8.decoder).join()) as Map;
      final tag = data['tag_name'] as String;
      List<int> parts(String s) => s
          .replaceFirst(RegExp('^v'), '')
          .split(RegExp('[-+]'))
          .first
          .split('.')
          .map(int.parse)
          .toList();
      final target = parts(tag);
      final now = current == null ? null : parts(current);
      final difference = now == null
          ? null
          : [
              for (final (i, n) in now.indexed)
                if (target[i] != n) target[i] - n,
            ].firstOrNull;
      if (now == null ||
          (difference ?? (current!.split('+').first.contains('-') ? 1 : 0)) >
              0) {
        latest = tag;
      } else {
        messageText = '已是最新版本';
      }
    } catch (_) {
      messageText = '检查失败，请重试';
    } finally {
      http.close(force: true);
      if (mounted) setState(() => checking = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    Widget link(String page, String label, String summary, IconData icon) =>
        SettingsRow(
          label,
          detail: summary,
          icon: icon,
          onTap: () => open(page),
          trailing: const Icon(Icons.north_east_rounded),
        );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Material(
          color: c.primaryContainer,
          borderRadius: BorderRadius.circular(28),
          clipBehavior: Clip.antiAlias,
          child: Stack(
            children: [
              Positioned.fill(child: CustomPaint(painter: RecordLabel(c))),
              FractionallySizedBox(
                widthFactor: .56,
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(24, 24, 0, 24),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        'IEY',
                        style: t.textTheme.displayLarge!.copyWith(
                          fontWeight: FontWeight.w900,
                          color: c.onPrimaryContainer,
                        ),
                      ),
                      FutureBuilder(
                        future: version,
                        builder: (_, v) => Text(
                          v.data ?? '开发版',
                          style: t.textTheme.titleMedium?.copyWith(
                            color: c.onPrimaryContainer,
                          ),
                        ),
                      ),
                      const SizedBox(height: 24),
                      FilledButton(
                        onPressed: checking ? null : check,
                        style: FilledButton.styleFrom(
                          backgroundColor: c.onPrimaryContainer,
                          foregroundColor: c.primaryContainer,
                          overlayColor: Colors.transparent,
                        ),
                        child: Text(
                          checking
                              ? '正在检查…'
                              : latest == null
                              ? '检查更新'
                              : '查看 $latest',
                        ),
                      ),
                      if (messageText != null && !checking)
                        Padding(
                          padding: const EdgeInsets.only(top: 8),
                          child: Text(messageText!),
                        ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
        SettingsGroup('项目', [
          link('home', '项目主页', 'github.com/ienone/IEY', Icons.home_outlined),
          link('releases', '版本记录', '查看历次更新与安装包', Icons.history_rounded),
          link(
            'issues',
            '问题与建议',
            '前往 GitHub Issues 反馈',
            Icons.chat_bubble_outline_rounded,
          ),
          SettingsRow(
            '开源许可',
            icon: Icons.description_outlined,
            trailing: const Icon(Icons.arrow_forward_rounded),
            onTap: () =>
                showLicensePage(context: context, applicationName: 'IEY'),
          ),
        ]),
      ],
    );
  }
}
