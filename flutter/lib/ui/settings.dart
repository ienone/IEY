import 'package:material_ui/material_ui.dart';

import '../core/preferences.dart';
import '../core/player.dart';
import 'workspace.dart';
import 'playback_options.dart';

const palettes = {
  '嫩绿': 0xff82a443,
  '竹青': 0xff388563,
  '湖青': 0xff079caa,
  '海蓝': 0xff397dc3,
  '靛蓝': 0xff5459bd,
  '鸢紫': 0xff8963b5,
  '蔷薇': 0xffc44584,
  '珊瑚': 0xffd65145,
  '杏橙': 0xffc77947,
  '琥珀': 0xffbd910d,
};
const variants = {
  '原调': DynamicSchemeVariant.fidelity,
  '邻近': DynamicSchemeVariant.content,
  '表现': DynamicSchemeVariant.expressive,
  '鲜明': DynamicSchemeVariant.vibrant,
  '柔和': DynamicSchemeVariant.tonalSpot,
  '淡雅': DynamicSchemeVariant.neutral,
  '黑白': DynamicSchemeVariant.monochrome,
  '彩虹': DynamicSchemeVariant.rainbow,
  '果彩': DynamicSchemeVariant.fruitSalad,
};

class SettingsPage extends StatelessWidget {
  const SettingsPage(this.player, {super.key});
  final Player player;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final theme = Theme.of(context);
    Widget heading(String name) => Padding(
      padding: const EdgeInsets.only(top: 18, bottom: 10),
      child: Text(name, style: theme.textTheme.titleLarge),
    );
    Widget choices(String key, Map<dynamic, String> items) => Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Wrap(
        spacing: 8,
        runSpacing: 6,
        children: [
          for (final e in items.entries)
            ChoiceChip(
              label: Text(e.value),
              selected: (p.get(key) ?? items.keys.first) == e.key,
              onSelected: (_) => p.set(key, e.key),
            ),
        ],
      ),
    );
    Widget toggle(String key, String label, bool fallback) => SwitchListTile(
      contentPadding: EdgeInsets.zero,
      title: Text(label),
      value: p.get(key) ?? fallback,
      onChanged: (v) => p.set(key, v),
    );
    return ListView(
      key: const PageStorageKey('prefs'),
      padding: const EdgeInsets.fromLTRB(26, 6, 26, 32),
      children: [
        heading('外观'),
        choices('mode', {0: '跟随系统', 1: '浅色', 2: '深色'}),
        toggle('contrast', '高对比度深色主题', false),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            for (final e in palettes.entries)
              Tooltip(
                message: e.key,
                child: IconButton.filled(
                  style: IconButton.styleFrom(backgroundColor: Color(e.value)),
                  onPressed: () => p.set('seed', e.value),
                  icon: Icon(
                    Icons.check,
                    color: (p.get('seed') ?? 0xff397dc3) == e.value
                        ? Colors.white
                        : Colors.transparent,
                  ),
                ),
              ),
            IconButton(
              tooltip: '自定义颜色',
              icon: const Icon(Icons.colorize_rounded),
              onPressed: () async {
                String hex = '';
                final result = await showDialog<int>(
                  context: context,
                  builder: (context) => StatefulBuilder(
                    builder: (context, set) {
                      final rgb = RegExp(r'^[a-fA-F0-9]{6}$').hasMatch(hex)
                          ? int.parse(hex, radix: 16)
                          : null;
                      return AlertDialog(
                        title: const Text('自定义主题色'),
                        content: TextField(
                          autofocus: true,
                          decoration: InputDecoration(
                            hintText: 'RRGGBB',
                            prefixText: '#',
                            suffixIcon: rgb == null
                                ? null
                                : Icon(
                                    Icons.circle,
                                    color: Color(0xff000000 | rgb),
                                  ),
                          ),
                          onChanged: (v) =>
                              set(() => hex = v.trim().replaceFirst('#', '')),
                        ),
                        actions: [
                          TextButton(
                            onPressed: () => Navigator.pop(context),
                            child: const Text('取消'),
                          ),
                          FilledButton(
                            onPressed: rgb == null
                                ? null
                                : () =>
                                      Navigator.pop(context, 0xff000000 | rgb),
                            child: const Text('应用'),
                          ),
                        ],
                      );
                    },
                  ),
                );
                if (result != null && context.mounted) p.set('seed', result);
              },
            ),
          ],
        ),
        choices('style', {for (final v in variants.keys) v: v}),
        toggle('compactRail', '收起导航栏文字', false),
        toggle('squareArtist', '使用方形歌手照片', true),
        const Text('封面流光'),
        choices('ambient', {1: '仅播放器', 0: '关闭', 2: '播放器和浏览页'}),
        heading('启动与播放'),
        toggle('media', '系统媒体键与正在播放', true),
        choices('startup', {0: '首页', 1: '发现', 2: '我的', 3: '播放队列'}),
        toggle('auto', '启动时继续播放', false),
        ListTile(
          contentPadding: EdgeInsets.zero,
          title: const Text('音质、均衡器和定时关闭'),
          trailing: const Icon(Icons.tune_rounded),
          onTap: () => audioSettings(context, player),
        ),
        toggle('record', '记录本机播放', true),
        if (p.owner != null) toggle('sync', '自然播完后同步实际收听时长到网易云', false),
        if (p.recent.isNotEmpty)
          ListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('清空本机播放记录'),
            onTap: () async {
              if (await confirm(context, '清空本机播放记录？', '仅清除当前账号在本机的记录。')) {
                p.save('recent', []);
              }
            },
          ),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          title: const Text('保存最近搜索'),
          value: p.get('storeSearch') ?? true,
          onChanged: (v) async {
            if (!v &&
                p.terms.isNotEmpty &&
                !await confirm(context, '关闭搜索记录？', '将清除当前账号在本机保存的搜索词。')) {
              return;
            }
            if (!v) p.save('terms', []);
            p.set('storeSearch', v);
          },
        ),
        heading('播放器'),
        PlayerOptions(player),
        toggle('reduced', '减少动效', false),
        heading('键盘快捷键'),
        for (final e in const {
          '播放或暂停': '空格',
          '上一首 / 下一首': '⌘ ← / ⌘ →',
          '调节音量': '⌘ ↑ / ⌘ ↓',
          '后退 / 前进': '⌘ [ / ⌘ ]',
          '搜索': '⌘ K',
          '打开本地音乐': '⌘ O',
          '设置': '⌘ ,',
          '收起播放面板': 'Esc',
        }.entries)
          ListTile(
            contentPadding: EdgeInsets.zero,
            title: Text(e.key),
            trailing: Text(e.value),
          ),
        heading('缓存'),
        ListTile(
          contentPadding: EdgeInsets.zero,
          title: const Text('清理封面内存缓存'),
          subtitle: Text(
            '${(PaintingBinding.instance.imageCache.currentSizeBytes / 1048576).toStringAsFixed(1)} MiB',
          ),
          onTap: () {
            PaintingBinding.instance.imageCache.clear();
            message(context, '已清理封面缓存');
          },
        ),
        heading('关于 IEY'),
        FutureBuilder(
          future: Preferences.channel.invokeMethod<String>('version'),
          builder: (_, v) => Text(v.data ?? 'IEY Flutter'),
        ),
        ListTile(
          contentPadding: EdgeInsets.zero,
          title: const Text('开源许可'),
          onTap: () =>
              showLicensePage(context: context, applicationName: 'IEY Flutter'),
        ),
      ],
    );
  }
}

class PlayerToolEditor extends StatelessWidget {
  const PlayerToolEditor({super.key});
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    final tools = p.playerTools;
    final all = [
      ...tools,
      ...Preferences.tools.keys.where((k) => !tools.contains(k)),
    ];
    return AlertDialog(
      title: const Text('自定义快捷工具'),
      content: SizedBox(
        width: 380,
        height: 464,
        child: ListView(
          children: [
            for (final (i, key) in all.indexed)
              CheckboxListTile(
                controlAffinity: ListTileControlAffinity.leading,
                title: Text(Preferences.tools[key]!),
                value: tools.contains(key),
                onChanged: (v) => p.set(
                  'tools',
                  v == true ? [...tools, key] : ([...tools]..remove(key)),
                ),
                secondary: i < tools.length
                    ? Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          for (final d in [-1, 1])
                            IconButton(
                              tooltip: d < 0 ? '上移' : '下移',
                              onPressed: i + d < 0 || i + d >= tools.length
                                  ? null
                                  : () {
                                      final order = [...tools]..removeAt(i);
                                      order.insert(i + d, key);
                                      p.set('tools', order);
                                    },
                              icon: Icon(
                                d < 0
                                    ? Icons.arrow_upward
                                    : Icons.arrow_downward,
                              ),
                            ),
                        ],
                      )
                    : null,
              ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => p.set('tools', null),
          child: const Text('恢复默认'),
        ),
        FilledButton(
          onPressed: () => Navigator.pop(context),
          child: const Text('完成'),
        ),
      ],
    );
  }
}

class PlayerOptions extends StatelessWidget {
  const PlayerOptions(this.player, {super.key});
  final Player player;
  @override
  Widget build(BuildContext context) {
    final p = Prefs.of(context);
    Widget choices(String key, Map<dynamic, String> items) => Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Wrap(
        spacing: 8,
        runSpacing: 6,
        children: [
          for (final e in items.entries)
            ChoiceChip(
              label: Text(e.value),
              selected: (p.get(key) ?? items.keys.first) == e.key,
              onSelected: (_) => p.set(key, e.key),
            ),
        ],
      ),
    );
    Widget toggle(String key, String label, bool fallback) => SwitchListTile(
      contentPadding: EdgeInsets.zero,
      title: Text(label),
      value: p.get(key) ?? fallback,
      onChanged: (v) => p.set(key, v),
    );

    return ListenableBuilder(
      listenable: player,
      builder: (context, _) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          toggle('showTools', '显示播放器快捷工具', true),
          ListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('自定义快捷工具'),
            subtitle: Text(
              p.playerTools.map((k) => Preferences.tools[k]).join('  '),
            ),
            onTap: () => showDialog<void>(
              context: context,
              builder: (_) => const PlayerToolEditor(),
            ),
          ),
          toggle('credits', '歌手与专辑', true),
          toggle('side', '宽屏并排显示歌词', true),
          const Text('单栏展开播放器时显示'),
          choices('openOnLyrics', {false: '封面', true: '歌词'}),
          toggle('spectrum', '显示频谱', true),
          choices('align', {1: '居中', 0: '左对齐', 2: '右对齐'}),
          choices('size', {1.0: '标准歌词', 0.84: '小号歌词', 1.24: '大号歌词'}),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('显示译文'),
            value: player.translations,
            onChanged: (v) => player.setDetails(translation: v),
          ),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('显示音译'),
            value: player.romanization,
            onChanged: (v) => player.setDetails(reading: v),
          ),
          toggle('word', '逐字高亮', true),
          toggle('blur', '柔化远处歌词', true),
        ],
      ),
    );
  }
}
