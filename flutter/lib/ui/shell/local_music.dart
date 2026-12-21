import 'dart:io' show FileSystemException;

import 'package:flutter/services.dart' show PlatformException;
import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/local_library.dart';
import '../../core/native.dart';
import '../../core/player.dart';
import 'workspace.dart';

class LocalMusicActions {
  LocalMusicActions(
    this.local,
    this.player, {
    required this.changed,
    required this.showLibrary,
    required this.showQueue,
  });
  final LocalLibrary local;
  final Player player;
  final VoidCallback changed, showLibrary, showQueue;

  Future<void> restore(BuildContext context) async {
    try {
      await local.restore();
      if (context.mounted) changed();
    } on MusicError catch (error) {
      if (context.mounted) message(context, error.message);
    } on PlatformException {
      if (context.mounted) message(context, '无法恢复本地音乐的文件访问权限');
    }
  }

  Future<void> _saveAccess(BuildContext context) async {
    try {
      if (!await local.saveAccess() && context.mounted) {
        message(context, '部分路径重启后需要重新授权');
      }
    } on PlatformException {
      if (context.mounted) message(context, '无法保存本地音乐的文件访问权限');
    }
  }

  Future<void> forget(BuildContext context, Track song) async {
    try {
      await local.forget(song);
      if (!context.mounted) return;
      player.localLibraryChanged();
      changed();
      await _saveAccess(context);
    } on MusicError catch (error) {
      if (context.mounted) message(context, error.message);
    } on PlatformException {
      if (context.mounted) message(context, '无法打开本地音乐库');
    }
  }

  Future<void> pick(BuildContext context, bool directory) async {
    try {
      final result = await local.pick(folder: directory);
      if (!context.mounted || result == null) return;
      final files = result.tracks;
      if (files.isEmpty) {
        message(
          context,
          result.skipped > 0 ? '无法读取所选音乐，请检查文件格式和访问权限' : '文件夹中没有支持的音乐',
        );
        return;
      }
      if (result.skipped > 0) {
        message(context, '已跳过 ${result.skipped} 个无法读取的文件或文件夹');
      }
      if (directory) player.localLibraryChanged();
      changed();
      await _saveAccess(context);
      if (!context.mounted) return;
      if (directory) {
        showLibrary();
        return;
      }
      showQueue();
      await player.select(files, 0);
    } on MusicError catch (error) {
      if (context.mounted) message(context, error.message);
    } on FileSystemException {
      if (context.mounted) message(context, '无法读取所选文件夹');
    } on PlatformException {
      if (context.mounted) message(context, '无法打开所选文件');
    }
  }
}
