import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog.dart';
import '../../core/native.dart';
import '../design/glyph.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';

class ArtistPortrait extends StatelessWidget {
  const ArtistPortrait(this.id, {super.key, this.size = 26});
  final int id;
  final double size;
  static final _cache = <int, Future<Object?>>{};
  static Future<Object?> _load(int id) async {
    try {
      return await library('portrait', {'id': id});
    } catch (_) {
      _cache.remove(id);
      return null;
    }
  }

  @override
  Widget build(BuildContext context) {
    if (!_cache.containsKey(id) && _cache.length >= 64) {
      _cache.remove(_cache.keys.first);
    }
    return FutureBuilder(
      future: _cache.putIfAbsent(id, () => _load(id)),
      builder: (_, snap) {
        final url = snap.data as String?;
        return url == null
            ? SizedBox.square(
                dimension: size,
                child: Icon(Glyph.profile, size: size * .72),
              )
            : Artwork(url, size: size, radius: size / 2, decodePixels: 96);
      },
    );
  }
}

Future<void> openArtist(BuildContext context, Track song) async {
  final people = song.artists;
  if (people.isEmpty) return;
  final w = Workspace.of(context);
  Json? person;
  if (people.length == 1) {
    person = people.single;
  } else {
    final box = context.findRenderObject()! as RenderBox;
    final overlay =
        Overlay.of(context).context.findRenderObject()! as RenderBox;
    final bounds = box.localToGlobal(Offset.zero, ancestor: overlay) & box.size;
    person = await showMenu<Json>(
      context: context,
      position: RelativeRect.fromRect(bounds, Offset.zero & overlay.size),
      items: [
        for (final a in people)
          PopupMenuItem(
            value: a,
            child: Row(
              spacing: 10,
              children: [
                ArtistPortrait(a['id'], size: 32),
                Flexible(child: Text(a['name'])),
              ],
            ),
          ),
      ],
    );
  }
  if (person != null && context.mounted) {
    w.go('artist', person['name'], {'id': person['id']});
  }
}
