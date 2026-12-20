import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/preferences.dart';
import '../core/player.dart';
import 'workspace.dart';
import 'appearance.dart';
import 'settings_group.dart';
import 'settings_sections.dart';
import 'listening_settings.dart';
import 'pane_stack.dart';
import 'login_cover.dart';
import 'avatar.dart';
import 'artwork_theme.dart' show variants;
import 'iey_ink.dart';

export 'artwork_theme.dart' show variants;
export 'listening_settings.dart' show PlayerOptions;

enum _Pane {
  appearance('外观与动效', Icons.wb_sunny_outlined),
  lyrics('歌词显示', Icons.lyrics_outlined),
  playback('启动与播放', Icons.play_arrow_rounded),
  player('播放器与系统', Icons.radio_outlined),
  history('历史记录', Icons.history_rounded),
  storage('存储空间', Icons.storage_rounded),
  keyboard('键盘快捷键', Icons.keyboard_outlined),
  about('关于', Icons.info_outline_rounded);

  const _Pane(this.title, this.icon);
  final String title;
  final IconData icon;
}

class _Selection {
  _Pane? pane;
}

class SettingsPage extends StatefulWidget {
  const SettingsPage(this.player, {super.key});
  final Player player;
  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> {
  final _Selection local = _Selection();
  late final entry = context.getInheritedWidgetOfExactType<Workspace>()!.entry;
  late final selection = entry?.remember(_Selection.new) ?? local;
  void clearSelection() => setState(() => selection.pane = null);

  @override
  void dispose() {
    if (entry?.onBack == clearSelection) entry?.onBack = null;
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final gutter = MediaQuery.sizeOf(context).width >= 840 ? 32.0 : 24.0;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    final selected = selection.pane;
    final current = selected ?? _Pane.appearance;
    final player = widget.player;
    final p = Prefs.of(context);
    final theme = Theme.of(context), c = theme.colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    void choose(_Pane pane) => setState(() => selection.pane = pane);
    Widget detail(_Pane pane) => switch (pane) {
      _Pane.appearance => const AppearancePalette(),
      _Pane.lyrics => LyricSettings(player),
      _Pane.playback => PlaybackSettings(player),
      _Pane.player => PlayerOptions(player, system: true),
      _Pane.history => const HistorySettings(),
      _Pane.storage => const StorageSettings(),
      _Pane.keyboard => const KeyboardSettings(),
      _Pane.about => const AboutSettings(),
    };
    String summary(_Pane pane) => switch (pane) {
      _Pane.appearance => [
        ['跟随系统', '浅色', '深色'][p.get('mode') ?? 0],
        palettes.entries
                .where((e) => e.value == (p.get('seed') ?? 0xff397dc3))
                .firstOrNull
                ?.key ??
            '自定义',
        p.get('style') ?? variants.keys.first,
      ].join('　'),
      _Pane.lyrics => [
        '${lyricSizes[p.get('size') ?? 1]}字号',
        lyricAlignment[p.get('align') ?? 1],
        if (player.romanization) '音译',
        if (player.translations) '译文',
      ].join('　'),
      _Pane.playback => playbackSummary(p, player),
      _Pane.player => '播放页、系统媒体控制与一起听',
      _Pane.history => '播放与搜索',
      _Pane.storage => '封面与头像缓存',
      _Pane.keyboard => '桌面播放与导航',
      _Pane.about => 'IEY',
    };
    Widget index(bool wide) => Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (wide) ...[
          const SizedBox(height: 16),
          const _AccountRow(),
          const SizedBox(height: 16),
          for (final pane in _Pane.values)
            Material(
              color: current == pane
                  ? c.secondaryContainer
                  : Colors.transparent,
              borderRadius: BorderRadius.circular(28),
              animationDuration: reduced
                  ? Duration.zero
                  : const Duration(milliseconds: 160),
              child: IeyInk(
                borderRadius: BorderRadius.circular(28),
                onTap: () => choose(pane),
                child: Semantics(
                  selected: current == pane,
                  inMutuallyExclusiveGroup: true,
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 56),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 16,
                      vertical: 8,
                    ),
                    child: Row(
                      spacing: 12,
                      children: [
                        Icon(
                          pane.icon,
                          size: 24,
                          color: current == pane
                              ? c.onSecondaryContainer
                              : c.onSurfaceVariant,
                        ),
                        Expanded(
                          child: Text(
                            pane.title,
                            style: theme.textTheme.bodyLarge!.copyWith(
                              fontWeight: FontWeight.w500,
                              color: current == pane
                                  ? c.onSecondaryContainer
                                  : c.onSurfaceVariant,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
        ] else ...[
          if (Workspace.of(context).session.id == null)
            const LoginCover()
          else
            const SettingsGroup('账号', [_AccountRow()], joined: true),
          SettingsGroup('偏好设置', [
            for (final pane in _Pane.values)
              SettingsRow(
                pane.title,
                detail: summary(pane),
                icon: pane.icon,
                onTap: () => choose(pane),
              ),
          ]),
        ],
      ],
    );
    Widget column(_Pane? pane, bool wide) => _SettingsScroll(
      key: PageStorageKey(('settings', pane)),
      pane: pane,
      wide: wide,
      child: pane == null ? index(wide) : detail(pane),
    );
    return Align(
      alignment: Alignment.topCenter,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1120),
        child: Padding(
          padding: EdgeInsets.symmetric(horizontal: gutter),
          child: LayoutBuilder(
            builder: (context, box) {
              final wide = box.maxWidth >= 720 * scale;
              entry?.onBack = !wide && selected != null ? clearSelection : null;
              if (!wide) {
                return Align(
                  alignment: Alignment.topCenter,
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 600),
                    child: PaneStack(
                      main: column(null, false),
                      detail: selected == null ? null : column(selected, false),
                      color: c.surface,
                    ),
                  ),
                );
              }
              return Align(
                alignment: Alignment.topCenter,
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 960),
                  child: Row(
                    spacing: 28,
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Expanded(flex: 36, child: column(null, true)),
                      Expanded(
                        flex: 64,
                        child: AnimatedSwitcher(
                          duration: reduced
                              ? Duration.zero
                              : const Duration(milliseconds: 180),
                          reverseDuration: reduced
                              ? Duration.zero
                              : const Duration(milliseconds: 90),
                          switchInCurve: Curves.fastOutSlowIn,
                          layoutBuilder: (active, outgoing) => Stack(
                            fit: StackFit.expand,
                            children: [
                              if (outgoing.isNotEmpty)
                                IgnorePointer(
                                  child: ExcludeSemantics(child: outgoing.last),
                                ),
                              ?active,
                            ],
                          ),
                          child: column(current, true),
                        ),
                      ),
                    ],
                  ),
                ),
              );
            },
          ),
        ),
      ),
    );
  }
}

class _AccountRow extends StatelessWidget {
  const _AccountRow();
  @override
  Widget build(BuildContext context) {
    final user = Workspace.of(context).session;
    final t = Theme.of(context);
    final profile = user.profile;
    if (profile == null) return const LoginCover();
    final name = profile['name'] as String;
    return Container(
      constraints: const BoxConstraints(minHeight: 68),
      padding: const EdgeInsets.symmetric(horizontal: 16),
      child: Row(
        spacing: 12,
        children: [
          AccountAvatar(profile['avatar'], size: 40, name: name),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  name,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: t.textTheme.titleMedium,
                ),
                Text(
                  '网易云音乐账号',
                  style: t.textTheme.bodySmall?.copyWith(
                    color: t.colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
          TextButton(
            onPressed: () async {
              if (await confirm(context, '退出登录？', '将在这台设备上退出「$name」并停止播放。') &&
                  context.mounted) {
                await perform(context, user.logout);
              }
            },
            child: const Text('退出登录'),
          ),
        ],
      ),
    );
  }
}

class _SettingsScroll extends StatefulWidget {
  const _SettingsScroll({
    super.key,
    required this.pane,
    required this.wide,
    required this.child,
  });
  final _Pane? pane;
  final bool wide;
  final Widget child;
  @override
  State<_SettingsScroll> createState() => _SettingsScrollState();
}

class _SettingsScrollState extends State<_SettingsScroll> {
  final scroll = ScrollController();
  @override
  void dispose() {
    scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    final title = widget.pane?.title ?? '设置';
    final large = MediaQuery.textScalerOf(context).scale(10) > 13
        ? t.textTheme.headlineSmall!
        : t.textTheme.headlineLarge!;
    final wide = widget.wide;
    final list = SingleChildScrollView(
      controller: scroll,
      padding: EdgeInsets.only(top: wide ? 16 : 8, bottom: 32),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (wide) ...[
            Container(
              alignment: Alignment.centerLeft,
              constraints: const BoxConstraints(minHeight: 40),
              child: Semantics(
                header: true,
                child: Text(
                  title,
                  style:
                      (widget.pane == null ? large : t.textTheme.headlineSmall!)
                          .copyWith(fontWeight: FontWeight.w500),
                ),
              ),
            ),
            if (widget.pane != null) const SizedBox(height: 12),
          ],
          widget.child,
        ],
      ),
    );
    if (wide) return list;
    return Column(
      children: [
        ListenableBuilder(
          listenable: scroll,
          builder: (context, _) {
            final p = Curves.easeInOut.transform(
              ((scroll.hasClients ? scroll.offset : 0) / 64).clamp(0, 1),
            );
            return Container(
              alignment: Alignment.centerLeft,
              constraints: const BoxConstraints(minHeight: 56),
              color: t.colorScheme.surfaceContainer.withValues(alpha: p),
              padding: EdgeInsets.symmetric(horizontal: 8 * p),
              child: Semantics(
                header: true,
                child: Text(
                  title,
                  style: TextStyle.lerp(
                    large,
                    t.textTheme.titleLarge,
                    p,
                  )!.copyWith(fontWeight: FontWeight.w500),
                ),
              ),
            );
          },
        ),
        Expanded(child: list),
      ],
    );
  }
}
