import 'native.dart';

class QueueCursor {
  const QueueCursor({
    required this.index,
    required this.position,
    required this.mode,
    this.fetched,
    this.source,
  });

  factory QueueCursor.fromJson(Json data) => QueueCursor(
    index: data['index'] as int,
    position: data['position'] as int,
    mode: data['mode'] as int,
    fetched: data['fetched'] as int?,
    source: data['source'] as Json?,
  );

  final int index, position, mode;
  final int? fetched;
  final Json? source;

  Json toJson() => {
    'index': index,
    'position': position,
    'mode': mode,
    'fetched': fetched,
    'source': source,
  };
}

class QueueCheckpoint {
  QueueCheckpoint.fromJson(Json data)
    : revision = data['revision'] as String,
      queue = (data['queue'] as List).cast<Json>(),
      cursor = QueueCursor.fromJson(data['head'] as Json);

  final String revision;
  final List<Json> queue;
  final QueueCursor cursor;
}
