import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/player.dart';
import '../../core/preferences.dart';
import '../account/login_cover.dart';
import '../design/avatar.dart';
import '../design/glyph.dart';
import '../design/palette.dart';
import '../design/scrolling_bars.dart';
import '../design/text_scale.dart';
import '../design/theme.dart' show PageInsets;
import '../shell/drawer_links.dart';
import '../shell/pane_stack.dart';
import '../shell/workspace.dart';
import 'appearance.dart';
import 'listening_settings.dart';
import 'settings_group.dart';
import 'settings_sections.dart';
import 'storage_settings.dart';

export 'listening_settings.dart' show PlayerOptions;

enum _Pane {
  appearance('外观与动效', Glyph.sun),
  lyrics('歌词显示', Glyph.lyrics),
  playback('启动与播放', Glyph.play),
  player('播放器与系统', Glyph.radio),
  history('历史记录', Glyph.history),
  storage('存储空间', Glyph.storage),
  keyboard('键盘快捷键', Glyph.keyboard),
  about('关于', Glyph.info);

  const _Pane(this.title, this.icon);
  final String title;
  final IconData icon;

  Widget detail(Player player) => switch (this) {
    _Pane.appearance => const AppearancePalette(),
    _Pane.lyrics => LyricSettings(player),
    _Pane.playback => PlaybackSettings(player),
    _Pane.player => PlayerOptions(player, system: true),
    _Pane.history => const HistorySettings(),
    _Pane.storage => const StorageSettings(),
    _Pane.keyboard => const KeyboardSettings(),
    _Pane.about => const AboutSettings(),
  };
  String summary(Preferences p, Player player) => switch (this) {
    _Pane.appearance => [
      ['跟随系统', '浅色', '深色'][p.themeMode.index],
      p.appPalette?.label ?? '自定义',
      p.paletteStyle.label,
    ].join('　'),
    _Pane.lyrics => [
      '${lyricSizes[p.lyricScale]}字号',
      lyricAlignment[p.alignment],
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
    final scale = layoutTextScale(context);
    final selected = selection.pane;
    final current = selected ?? _Pane.appearance;
    final player = widget.player;
    final theme = Theme.of(context), c = theme.colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    void choose(_Pane pane) => setState(() => selection.pane = pane);
    return LayoutBuilder(
      builder: (_, box) {
        final gutter = PageInsets.gutter(context, box.maxWidth);
        final width = box.maxWidth - 2 * gutter;
        final wide = width >= 720 * scale;
        entry?.onBack = !wide && selected != null ? clearSelection : null;
        Widget column(_Pane? pane) => _SettingsScroll(
          key: PageStorageKey(('settings', pane)),
          pane: pane,
          wide: wide,
          inset: wide ? 0 : math.max(gutter, (box.maxWidth - 600) / 2),
          child: pane == null
              ? _SettingsIndex(player, current, wide, choose)
              : pane.detail(player),
        );
        if (!wide) {
          return PaneStack(
            main: column(null),
            detail: selected == null ? null : column(selected),
            color: c.surface,
          );
        }
        return Align(
          alignment: Alignment.topCenter,
          child: ConstrainedBox(
            constraints: BoxConstraints(maxWidth: math.min(width, 960)),
            child: Row(
              spacing: 28,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Expanded(flex: 36, child: column(null)),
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
                    child: column(current),
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

class _SettingsIndex extends StatelessWidget {
  const _SettingsIndex(this.player, this.current, this.wide, this.choose);
  final Player player;
  final _Pane current;
  final bool wide;
  final ValueChanged<_Pane> choose;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (wide) ...[
          const SizedBox(height: 16),
          const _AccountRow(),
          const SizedBox(height: 16),
          DrawerLinks(
            selected: current.index,
            onSelect: (i) => choose(_Pane.values[i]),
            destinations: [
              for (final pane in _Pane.values)
                NavigationDrawerDestination(
                  icon: Icon(pane.icon),
                  label: Text(pane.title),
                ),
            ],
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
                detail: pane.summary(Prefs.of(context), player),
                icon: pane.icon,
                onTap: () => choose(pane),
              ),
          ]),
        ],
      ],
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
    return ListTile(
      minTileHeight: 68,
      contentPadding: const EdgeInsets.symmetric(horizontal: 16),
      horizontalTitleGap: 12,
      leading: AccountAvatar(profile['avatar'], size: 40, name: name),
      title: Text(
        name,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: t.textTheme.titleMedium,
      ),
      subtitle: Text(
        '网易云音乐账号',
        style: t.textTheme.bodySmall?.copyWith(
          color: t.colorScheme.onSurfaceVariant,
        ),
      ),
      trailing: TextButton(
        onPressed: () async {
          if (await confirm(context, '退出登录？', '将在这台设备上退出「$name」并停止播放。') &&
              context.mounted) {
            await perform(context, user.logout);
          }
        },
        child: const Text('退出登录'),
      ),
    );
  }
}

class _SettingsScroll extends StatefulWidget {
  const _SettingsScroll({
    super.key,
    required this.pane,
    required this.wide,
    required this.inset,
    required this.child,
  });
  final _Pane? pane;
  final bool wide;
  final double inset;
  final Widget child;
  @override
  State<_SettingsScroll> createState() => _SettingsScrollState();
}

class _SettingsScrollState extends State<_SettingsScroll> {
  final scroll = ScrollController();
  late final collapse = HeaderProgress(scroll, distance: 64);

  @override
  void dispose() {
    collapse.dispose();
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
    final top = MediaQuery.sizeOf(context).width < 600 ? 12.0 : 16.0;
    final list = SingleChildScrollView(
      controller: scroll,
      padding: EdgeInsets.only(
        top: wide ? top : top - 8,
        bottom: PageInsets.gutter(context) + PageInsets.bottom(context),
      ),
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
        ValueListenableBuilder(
          valueListenable: collapse,
          builder: (context, p, _) {
            return Container(
              alignment: Alignment.centerLeft,
              constraints: const BoxConstraints(minHeight: 56),
              color: t.colorScheme.surfaceContainer.withValues(alpha: p),
              padding: EdgeInsets.symmetric(horizontal: widget.inset + 8 * p),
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
        Expanded(
          child: Padding(
            padding: EdgeInsets.symmetric(horizontal: widget.inset),
            child: collapse.track(list),
          ),
        ),
      ],
    );
  }
}
