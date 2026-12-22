import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/cover_cache.dart';
import '../../core/preferences.dart';
import '../design/cover_image.dart';
import '../shell/workspace.dart' show message;
import 'settings_group.dart';

class StorageSettings extends StatefulWidget {
  const StorageSettings({super.key});
  @override
  State<StorageSettings> createState() => _StorageState();
}

class _StorageState extends State<StorageSettings> {
  final cache = PaintingBinding.instance.imageCache;
  bool cleared = false, clearing = false;
  String mb(int bytes) => '${(bytes / 1000000).toStringAsFixed(1)} MB';

  Future<void> edit(CoverCache? disk) async {
    final prefs = Prefs.of(context);
    final min = disk == null ? 4 : 16;
    final max = disk == null ? 256 : 8192;
    final initial = disk == null
        ? Preferences.defaultImageCache
        : Preferences.defaultDiskCache;
    final current = disk?.limit ?? cache.maximumSizeBytes;
    final currentMb = (current / 1000000).round();
    var limit = currentMb;
    final answer = await showDialog<int>(
      context: context,
      builder: (context) => StatefulBuilder(
        builder: (context, set) => AlertDialog(
          title: Text(disk == null ? '内存缓存上限' : '封面磁盘缓存上限'),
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
                decoration: InputDecoration(
                  border: const OutlineInputBorder(),
                  suffixText: 'MB',
                  helperText: '$min 至 $max MB',
                ),
              ),
              TextButton(
                onPressed: () => Navigator.pop(context, initial),
                child: Text('恢复默认（${mb(initial)}）'),
              ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: limit < min || limit > max
                  ? null
                  : () => Navigator.pop(
                      context,
                      limit == currentMb ? current : limit * 1000000,
                    ),
              child: const Text('保存'),
            ),
          ],
        ),
      ),
    );
    if (answer == null || !mounted) return;
    if (disk == null) {
      prefs.set('imageBytes', answer);
      setState(() => cache.maximumSizeBytes = answer);
    } else {
      try {
        await disk.resize(answer);
        if (mounted) prefs.set('diskBytes', answer);
      } on FileSystemException {
        if (mounted) message(context, '磁盘缓存上限调整失败');
      }
    }
  }

  Future<void> clear(CoverCache? disk) async {
    setState(() => clearing = true);
    try {
      await disk?.clear();
      cache.clear();
      cleared = true;
    } on FileSystemException {
      if (mounted) message(context, '未能完整清理封面缓存');
    } finally {
      if (mounted) setState(() => clearing = false);
    }
  }

  Widget usage(int used, int limit, CoverCache? disk) {
    final t = Theme.of(context), color = t.colorScheme.tertiary;
    return Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        spacing: 8,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  disk == null ? '内存缓存' : '封面磁盘缓存',
                  style: t.textTheme.bodyLarge,
                ),
              ),
              Text(
                mb(used),
                style: t.textTheme.titleMedium?.copyWith(color: color),
              ),
            ],
          ),
          LinearProgressIndicator(
            value: (used / limit).clamp(0, 1),
            minHeight: 6,
            color: color,
            backgroundColor: color.withValues(alpha: .16),
          ),
          Row(
            children: [
              Expanded(
                child: Text('上限 ${mb(limit)}', style: t.textTheme.bodySmall),
              ),
              TextButton(
                onPressed: clearing ? null : () => edit(disk),
                child: const Text('调整上限'),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget section(CoverCache? disk) {
    final bytes = disk?.used;
    final empty = cache.currentSizeBytes == 0 && (bytes ?? 0) == 0;
    return SettingsGroup('封面与头像', [
      usage(cache.currentSizeBytes, cache.maximumSizeBytes, null),
      if (bytes != null && disk != null) usage(bytes, disk.limit, disk),
      SettingsRow(
        cleared && empty ? '图片缓存已清理' : '清理后，浏览时会重新加载图片',
        trailing: FilledButton.tonal(
          onPressed: clearing || empty ? null : () => clear(disk),
          child: const Text('清理缓存'),
        ),
      ),
    ], joined: true);
  }

  @override
  Widget build(BuildContext context) {
    final disk = CoverScope.of(context);
    return disk == null
        ? section(null)
        : ListenableBuilder(listenable: disk, builder: (_, _) => section(disk));
  }
}
