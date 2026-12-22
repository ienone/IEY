import 'catalog.dart';
import 'native.dart';

/// Stable arguments used for page identity. Display metadata is not identity.
sealed class Location {
  const Location();
  Object get key;
}

/// Only music sources are saved with the queue. Panels and chat targets never
/// enter the checkpoint, even if the user starts playback from a side panel.
sealed class MusicSource extends Location {
  const MusicSource();
  Json toJson();

  static MusicSource? restore(Json args) => switch (args) {
    {'id': final int id} => MediaRef(id, item: args['item'] as Json?),
    {'query': final String query} => SearchFilter(
      query,
      args['kind'] as String? ?? 'all',
    ),
    {'playlist': final int list, 'song': final int seed} => HeartSeed(
      list,
      seed,
    ),
    {'date': final String date} => DailyDate(date),
    {'mode': final String mode} => RadioMode(mode),
    {'region': final int region} => ReleaseRegion(region),
    {'week': final bool week} => ListenPeriod(week),
    _ => null,
  };
}

final class MediaRef extends MusicSource {
  const MediaRef(this.id, {this.item, this.avatar});
  final int id;
  final Json? item;
  final String? avatar;
  @override
  int get key => id;
  @override
  Json toJson() => {'id': id, if (item != null) 'item': item};
}

final class SearchFilter extends MusicSource {
  const SearchFilter(this.query, this.facet);
  final String query, facet;
  @override
  (String, String) get key => (query, facet);
  @override
  Json toJson() => {'query': query, 'kind': facet};
}

final class HeartSeed extends MusicSource {
  const HeartSeed(this.playlist, this.song);
  final int playlist, song;
  @override
  (int, int) get key => (playlist, song);
  @override
  Json toJson() => {'playlist': playlist, 'song': song};
}

final class DailyDate extends MusicSource {
  const DailyDate(this.date);
  final String date;
  @override
  String get key => date;
  @override
  Json toJson() => {'date': date};
}

final class RadioMode extends MusicSource {
  const RadioMode(this.mode);
  final String mode;
  @override
  String get key => mode;
  @override
  Json toJson() => {'mode': mode};
}

final class ReleaseRegion extends MusicSource {
  const ReleaseRegion(this.region);
  final int region;
  @override
  int get key => region;
  @override
  Json toJson() => {'region': region};
}

final class ListenPeriod extends MusicSource {
  const ListenPeriod(this.week);
  final bool week;
  @override
  bool get key => week;
  @override
  Json toJson() => {'week': week};
}

final class PlaylistCategory extends Location {
  const PlaylistCategory(this.category);
  final String category;
  @override
  String get key => category;
}

final class SongPanel extends Location {
  const SongPanel(this.song);
  final Track song;
  @override
  Track get key => song;
}

final class RoomInvitation extends Location {
  const RoomInvitation(this.link);
  final String link;
  @override
  String get key => link;
}
