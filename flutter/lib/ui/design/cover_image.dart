import 'dart:async';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';

import '../../core/artwork.dart';
import '../../core/cover_cache.dart';
import '../../core/desktop_platform.dart';

/// Keep the result for this on-screen cover even when it was a temporary
/// fallback. Another page or a different cover can immediately try again.
class ArtworkBuilder<T> extends StatefulWidget {
  const ArtworkBuilder({
    super.key,
    required this.source,
    required this.load,
    required this.builder,
  });
  final Object? source;
  final Future<T>? Function() load;
  final Widget Function(BuildContext, T?) builder;

  @override
  State<ArtworkBuilder<T>> createState() => _ArtworkBuilderState<T>();
}

class _ArtworkBuilderState<T> extends State<ArtworkBuilder<T>> {
  late Future<T>? _request = widget.load();

  @override
  void didUpdateWidget(ArtworkBuilder<T> oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.source != oldWidget.source) _request = widget.load();
  }

  @override
  Widget build(BuildContext context) => FutureBuilder<T>(
    future: _request,
    builder: (context, snapshot) =>
        widget.builder(context, _request == null ? null : snapshot.data),
  );
}

class CoverScope extends InheritedWidget {
  const CoverScope({super.key, required this.disk, required super.child});
  final CoverCache? disk;
  static CoverCache? of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<CoverScope>()?.disk;
  @override
  bool updateShouldNotify(CoverScope oldWidget) => disk != oldWidget.disk;
}

ImageProvider coverImage(Uri source, CoverCache? disk) {
  if (source.scheme == 'iey-cover') return _CoverImage(source, null);
  if (disk != null && CoverCache.accepts(source)) {
    return _CoverImage(source, disk);
  }
  return NetworkImage(source.toString());
}

class _CoverImage extends ImageProvider<_CoverImage> {
  const _CoverImage(this.source, this.disk);
  final Uri source;
  final CoverCache? disk;

  @override
  Future<_CoverImage> obtainKey(ImageConfiguration configuration) =>
      SynchronousFuture(this);

  @override
  ImageStreamCompleter loadImage(
    _CoverImage key,
    ImageDecoderCallback decode,
  ) => MultiFrameImageStreamCompleter(codec: _load(decode), scale: 1);

  Future<ui.Codec> _load(ImageDecoderCallback decode) async {
    try {
      if (source.scheme == 'iey-cover') {
        final file = await indexedCover(source, desktopPlatform);
        // Release the file before Flutter caches the decoded image. Windows
        // must be able to remove a superseded revision while it is on screen.
        final bytes = await file.readAsBytes();
        return await decode(await ui.ImmutableBuffer.fromUint8List(bytes));
      }
      return await disk!.load(
        source,
        downloadCover,
        (bytes) async => decode(await ui.ImmutableBuffer.fromUint8List(bytes)),
      );
    } catch (_) {
      scheduleMicrotask(() => PaintingBinding.instance.imageCache.evict(this));
      rethrow;
    }
  }

  @override
  bool operator ==(Object other) =>
      other is _CoverImage && other.source == source && other.disk == disk;

  @override
  int get hashCode => Object.hash(source, disk);
}
