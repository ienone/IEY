import 'account.dart';
import 'browse.dart';
import 'cached_request.dart';
import 'catalog.dart';
import 'native.dart';

DateTime calendarDay(DateTime day) => DateTime(day.year, day.month, day.day);
String dateKey(DateTime day) => day.toIso8601String().substring(0, 10);

class DailyEdition {
  DailyEdition(this.songs, [this.reasons = const {}]);
  factory DailyEdition.decode(Json data) =>
      DailyEdition(tracks(data['tracks']), {
        for (final e in (data['reasons'] as Json).entries)
          int.parse(e.key): e.value,
      });
  final List<Track> songs;
  final Map<int, String> reasons;
  late final seconds =
      songs.fold<int>(0, (sum, song) => sum + song.duration) ~/ 1000;
}

/// The home shelf and the full list always use the same edition. Keep previous
/// days separate, including the source identity used when returning from a queue.
class DailySelections {
  DailySelections(this.feed, {required this.guest})
    : today = calendarDay(feed.day);
  final DiscoverFeed feed;
  final bool guest;
  final DateTime today;
  DailyEdition? get current => _editions[null]?.value;
  final _dates = CachedRequest<List<DateTime>>();
  final _editions = <DateTime?, CachedRequest<DailyEdition>>{};

  Future<DailyEdition> read([DateTime? day]) => _editions
      .putIfAbsent(day, CachedRequest<DailyEdition>.new)
      .read(() async {
        if (day != null) {
          final data = await feed.catalog.request('past', {
            'date': dateKey(day),
          });
          return DailyEdition.decode(data as Json);
        }
        return guest
            ? DailyEdition(await feed.songs())
            : DailyEdition.decode(
                await feed.catalog.request('daily', const {}) as Json,
              );
      });

  Future<List<DateTime>> dates({bool refresh = false}) {
    return _dates.read(
      () => feed.catalog
          .request('dates', const {})
          .then(
            (data) => [
              for (final text in (data as List).cast<String>())
                if (DateTime.tryParse(text) case final day?
                    when day.isBefore(today))
                  day,
            ],
          ),
      refresh: refresh,
    );
  }

  void retry([DateTime? day]) {
    _editions.remove(day);
    if (guest) feed.clearSongs();
  }

  void dismiss(Track song) {
    final edition = current;
    if (edition == null) return;
    final next = DailyEdition([
      for (final row in edition.songs)
        if (row.id != song.id) row,
    ], Map.of(edition.reasons)..remove(song.id));
    _editions[null]!.replace(next);
  }
}
