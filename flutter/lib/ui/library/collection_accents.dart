import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../design/iey_ink.dart';
import '../design/theme.dart';
import '../shell/workspace.dart';

/// The opposing arch covers shared by DailyRecommendationPage and CollectionPage.
class CollectionAccents extends StatelessWidget {
  const CollectionAccents(
    this.songs, {
    super.key,
    required this.count,
    required this.size,
    required this.spacing,
    this.link = false,
  });
  final List<Track> songs;
  final int count;
  final double size, spacing;
  final bool link;

  @override
  Widget build(BuildContext context) {
    final seen = <int?>{};
    final covers = songs
        .where(
          (s) => s.cover?.isNotEmpty == true && seen.add(s.albumId ?? s.id),
        )
        .take(count)
        .toList();
    final large = Radius.circular(size / 2),
        small = Radius.circular(size * .06);
    return Row(
      mainAxisSize: MainAxisSize.min,
      spacing: spacing,
      children: [
        for (int i = 0; i < covers.length; i++)
          Builder(
            builder: (context) {
              final song = covers[i];
              final shape = BorderRadius.vertical(
                top: i == 0 ? large : small,
                bottom: i == 0 ? small : large,
              );
              final cover = ClipRRect(
                borderRadius: shape,
                child: Artwork(song.cover, size: size, radius: 0),
              );
              if (!link || song.albumId == null) return cover;
              return Tooltip(
                message: '查看专辑《${song.album}》',
                child: Semantics(
                  button: true,
                  child: IeyInk(
                    borderRadius: shape,
                    onTap: () =>
                        Workspace.of(context)
                            .go('album', song.album, MediaRef(song.albumId!)),
                    child: cover,
                  ),
                ),
              );
            },
          ),
      ],
    );
  }
}
