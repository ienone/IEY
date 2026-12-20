import 'dart:io' show Platform;

import 'package:material_ui/material_ui.dart';

import '../../core/desktop_platform.dart';
import '../../core/preferences.dart';
import '../../core/updates.dart';
import '../account/login_cover.dart';
import '../design/glyph.dart';
import '../shell/workspace.dart';
import 'settings_group.dart';

class HistorySettings extends StatelessWidget {
  const HistorySettings({super.key});
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final error = Theme.of(context).colorScheme.error;
    Widget clear(
      String name,
      String detail,
      String description,
      VoidCallback clearRecords,
    ) => SettingsRow(
      name,
      detail: detail,
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        spacing: 6,
        children: [
          Icon(Glyph.discard, size: 18, color: error),
          Text('清空', style: TextStyle(color: error)),
        ],
      ),
      onTap: () async {
        if (await confirm(context, '清空$name？', description) &&
            context.mounted) {
          clearRecords();
        }
      },
    );
    return Column(
      children: [
        SettingsGroup('播放记录', [
          if (p.owner != null)
            p.toggle('sync', '同步到网易云', false, detail: '歌曲自然播完后同步实际收听时长'),
          p.toggle(
            'record',
            '记录本机播放',
            true,
            detail: '按账号保存最近 100 首歌和每首歌的累计播放统计',
          ),
          if (p.plays.length > 0)
            clear(
              '本机播放记录',
              '本机已记录 ${p.plays.length} 首歌曲',
              '将清除本机保存的最近播放记录和单曲统计，保留每日总时长。',
              p.clearHistory,
            ),
        ]),
        SettingsGroup('搜索记录', [
          SettingSwitch('保存最近搜索', p.option('storeSearch', true), (v) async {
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
              () => p.save('terms', []),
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
    final modifier = Platform.isMacOS ? '⌘' : 'Ctrl';
    return Column(
      children: [
        shortcuts('播放控制', {
          '播放或暂停': '空格',
          '上一首': '$modifier ←',
          '下一首': '$modifier →',
          '提高音量': '$modifier ↑',
          '降低音量': '$modifier ↓',
        }),
        shortcuts('导航', {
          '返回': '$modifier [',
          '前进': '$modifier ]',
          '搜索': '$modifier K',
          '打开本地音乐': '$modifier O',
          '设置': '$modifier ,',
          '收起播放面板': 'Esc',
        }),
        if (Platform.isMacOS)
          shortcuts('窗口', {
            '关闭窗口': '$modifier W',
            '最小化': '$modifier M',
            '切换全屏': '⌃ ⌘ F',
            '隐藏应用': '$modifier H',
            '退出应用': '$modifier Q',
          }),
      ],
    );
  }
}

class AboutSettings extends StatefulWidget {
  const AboutSettings({super.key});
  @override
  State<AboutSettings> createState() => _AboutState();
}

class _AboutState extends State<AboutSettings> {
  late final version = desktopPlatform.version();
  bool checking = false;
  String? messageText;
  Release? latest;
  Future<void> open(ProjectLink page) async {
    final opened = await desktopPlatform.open(page);
    if (mounted && opened != true) message(context, '无法打开链接');
  }

  Future<void> check() async {
    if (latest case final release?) return open(release.link);
    setState(() {
      checking = true;
      messageText = null;
    });
    try {
      final release = await latestRelease();
      if (release == null) {
        messageText = '暂无正式版本';
      } else if (isNewerRelease(release.tag, await version)) {
        latest = release;
      } else {
        messageText = '已是最新版本';
      }
    } catch (_) {
      messageText = '检查失败，请重试';
    } finally {
      if (mounted) setState(() => checking = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    Widget link(
      ProjectLink page,
      String label,
      String summary,
      IconData icon,
    ) => SettingsRow(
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
                              : switch (latest) {
                                  null => '检查更新',
                                  Release(:final tag, download: null) =>
                                    '查看 $tag',
                                  Release(:final tag) => '下载 $tag',
                                },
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
          link(
            ProjectLink.home,
            '项目主页',
            'github.com/ienone/IEY',
            Glyph.homeOutline,
          ),
          link(ProjectLink.releases, '版本记录', '查看历次更新与安装包', Glyph.history),
          link(
            ProjectLink.issues,
            '问题与建议',
            '前往 GitHub Issues 反馈',
            Glyph.comment,
          ),
          SettingsRow(
            '开源许可',
            icon: Icons.description_outlined,
            trailing: const Icon(Glyph.forward),
            onTap: () =>
                showLicensePage(context: context, applicationName: 'IEY'),
          ),
        ]),
      ],
    );
  }
}
