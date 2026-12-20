import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/player.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../settings/playback_options.dart';

String? audioSize(int? bytes) {
  if (bytes == null || bytes <= 0) return null;
  final mb = bytes >= 1000000;
  final decimal = (bytes / (mb ? 1000000 : 1000))
      .toStringAsFixed(1)
      .replaceFirst(RegExp(r'\.0$'), '');
  return '$decimal ${mb ? 'MB' : 'kB'}';
}

Map<String, String> audioDetails(Map<String, dynamic> format) => {
  if (format['codec'] case final String value when value.trim().isNotEmpty)
    '编码': value,
  if (format['hz'] case int n when n > 0)
    '采样率': '${(n / 1000).toString().replaceFirst(RegExp(r'\.0$'), '')} kHz',
  if (format['bps'] case int n when n > 0) '码率': '${(n / 1000).round()} kbps',
};

class QualityMenu extends StatefulWidget {
  const QualityMenu({
    super.key,
    required this.song,
    required this.player,
    required this.levels,
    required this.current,
    required this.back,
    required this.standalone,
  });
  final Track song;
  final Player player;
  final Set<String>? levels;
  final bool current, standalone;
  final VoidCallback back;
  @override
  State<QualityMenu> createState() => _QualityState();
}

class _QualityState extends State<QualityMenu> {
  bool expanded = false;
  String? pending, note;

  Future<void> choose(String quality) async {
    if (!widget.current) {
      widget.player.preferQuality(quality);
      return;
    }
    setState(() {
      pending = quality;
      note = null;
    });
    final status = await widget.player.setQuality(quality);
    if (mounted) {
      setState(() {
        pending = null;
        note = status ?? widget.player.error;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final p = widget.player, current = widget.current;
    final format = current ? p.format : const <String, dynamic>{};
    final active = current ? format['quality'] : p.quality;
    final size = audioSize(format['bytes']);
    final details = audioDetails(format);
    final small = t.textTheme.bodySmall?.copyWith(color: c.onSurfaceVariant);
    final status = widget.song.path != null
        ? '本地文件'
        : current && !p.busy && active == null
        ? (p.error == null ? '暂无音源信息' : '暂不可播')
        : null;
    final duration = MediaQuery.disableAnimationsOf(context)
        ? Duration.zero
        : const Duration(milliseconds: 170);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      mainAxisSize: MainAxisSize.min,
      children: [
        Row(
          children: [
            Expanded(
              child: Semantics(
                button: true,
                label: widget.standalone ? '关闭音质菜单' : '返回歌曲操作',
                child: IeyInk(
                  onTap: widget.back,
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 48),
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    child: Row(
                      spacing: 8,
                      children: [
                        Icon(
                          widget.standalone ? Glyph.close : Glyph.back,
                          size: 22,
                        ),
                        Flexible(
                          child: Text(
                            current ? '音质' : '首选音质',
                            style: t.textTheme.titleSmall,
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
            if (size != null || details.isNotEmpty)
              Semantics(
                label: expanded ? '收起音频参数' : '展开音频参数',
                child: IeyInk(
                  onTap: details.isEmpty
                      ? null
                      : () => setState(() => expanded = !expanded),
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 48),
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    child: Row(
                      spacing: 4,
                      children: [
                        if (size != null) Text(size, style: small),
                        if (details.isNotEmpty)
                          AnimatedRotation(
                            turns: expanded ? .5 : 0,
                            duration: duration,
                            child: const Icon(Glyph.down, size: 20),
                          ),
                      ],
                    ),
                  ),
                ),
              ),
          ],
        ),
        if (expanded && details.isNotEmpty)
          Padding(
            padding: const EdgeInsets.fromLTRB(24, 0, 24, 12),
            child: Column(
              spacing: 6,
              children: [
                for (final entry in details.entries)
                  Row(
                    children: [
                      Expanded(child: Text(entry.key, style: small)),
                      Text(entry.value, style: t.textTheme.bodySmall),
                    ],
                  ),
              ],
            ),
          ),
        if (status != null)
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 4),
            child: Text(status, style: t.textTheme.bodySmall),
          ),
        if (widget.song.id != null)
          Padding(
            padding: EdgeInsets.fromLTRB(12, current ? 8 : 4, 12, 0),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (note != null)
                  Text(
                    note!,
                    style: t.textTheme.bodySmall?.copyWith(color: c.primary),
                  ),
                if (widget.levels == null)
                  const Padding(
                    padding: EdgeInsets.all(12),
                    child: LinearProgressIndicator(),
                  )
                else
                  for (final quality in qualities.entries)
                    if (quality.key == active ||
                        quality.key == pending ||
                        widget.levels!.contains(quality.key))
                      _QualityChoice(
                        quality,
                        quality.key == active,
                        quality.key == pending,
                        pending == null ? () => choose(quality.key) : null,
                      ),
              ],
            ),
          ),
      ],
    );
  }
}

class _QualityChoice extends StatelessWidget {
  const _QualityChoice(this.quality, this.selected, this.busy, this.onTap);
  final MapEntry<String, String> quality;
  final bool selected, busy;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final shape = BorderRadius.circular(12);
    return Semantics(
      inMutuallyExclusiveGroup: true,
      checked: selected,
      child: Material(
        color: selected ? c.secondaryContainer : Colors.transparent,
        borderRadius: shape,
        child: IeyInk(
          borderRadius: shape,
          onTap: onTap,
          child: Container(
            constraints: const BoxConstraints(minHeight: 48),
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            child: Row(
              children: [
                Expanded(child: QualityLabel(quality, selected: selected)),
                SizedBox.square(
                  dimension: 20,
                  child: busy
                      ? const CircularProgressIndicator(strokeWidth: 2)
                      : selected
                      ? Icon(
                          Icons.check_rounded,
                          size: 20,
                          color: c.onSecondaryContainer,
                        )
                      : null,
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class QualityLabel extends StatelessWidget {
  const QualityLabel(this.quality, {super.key, this.selected = false});
  final bool selected;
  final MapEntry<String, String> quality;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final membership = switch (quality.key) {
      'lossless' || 'hires' || 'jyeffect' => '黑胶 VIP',
      'sky' || 'vivid' || 'jymaster' => '黑胶 SVIP',
      _ => null,
    };
    return Wrap(
      crossAxisAlignment: WrapCrossAlignment.center,
      spacing: 8,
      runSpacing: 2,
      children: [
        Text(
          quality.value,
          style: t.textTheme.bodyLarge?.copyWith(
            color: selected ? c.onSecondaryContainer : c.onSurface,
          ),
        ),
        if (membership != null)
          Container(
            decoration: BoxDecoration(
              color: c.tertiaryContainer,
              borderRadius: BorderRadius.circular(6),
            ),
            padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
            child: Text(
              membership,
              style: t.textTheme.labelSmall?.copyWith(
                color: c.onTertiaryContainer,
              ),
            ),
          ),
      ],
    );
  }
}
