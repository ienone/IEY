import 'dart:developer' as developer;
import 'dart:ffi';
import 'dart:isolate';
import 'dart:typed_data';

import 'package:ffi/ffi.dart';
import 'package:msgpack_dart/msgpack_dart.dart' as pack;

final class _Buffer extends Struct {
  external Pointer<Uint8> data;
  @UintPtr()
  external int length;
}

@Native<_Buffer Function(Pointer<Uint8>, UintPtr)>(symbol: 'iey_invoke')
external _Buffer _call(Pointer<Uint8> request, int length);

@Native<Void Function(_Buffer)>(symbol: 'iey_release')
external void _free(_Buffer reply);

typedef _Post =
    Pointer<NativeFunction<Int8 Function(Int64, Pointer<Dart_CObject>)>>;

@Native<Bool Function(Pointer<Uint8>, UintPtr, Int64, _Post)>(
  symbol: 'iey_send',
)
external bool _send(Pointer<Uint8> input, int length, int port, _Post post);

@Native<Uint64 Function()>(symbol: 'iey_select_track')
external int selectTrack();

@Native<Void Function(Uint64)>(symbol: 'iey_cancel_track')
external void cancelTrack(int ticket);

@Native<Bool Function(Float)>(symbol: 'iey_set_volume', isLeaf: true)
external bool _setVolume(double level);

@Native<Bool Function(Int8, Int8, Int8, Int8, Int8, Int8)>(
  symbol: 'iey_set_eq',
  isLeaf: true,
)
external bool _setEq(
  int low,
  int bass,
  int mid,
  int high,
  int treble,
  int balance,
);

void setOutputVolume(double level) {
  if (!_setVolume(level)) throw const MusicError('音量调整失败');
}

void setEqualizer(List<int> bands, int balance) {
  if (!_setEq(bands[0], bands[1], bands[2], bands[3], bands[4], balance)) {
    throw const MusicError('均衡器调整失败');
  }
}

typedef Json = Map<String, dynamic>;

T _withInput<T>(Json request, T Function(Pointer<Uint8>, int) call) {
  final bytes = pack.serialize(request);
  final input = malloc<Uint8>(bytes.length);
  try {
    input.asTypedList(bytes.length).setAll(0, bytes);
    return call(input, bytes.length);
  } finally {
    malloc.free(input);
  }
}

// The MessagePack decoder produces dynamic maps. All bridge keys are strings.
Object? _typed(Object? value) {
  if (value is Map) {
    return <String, dynamic>{
      for (final e in value.entries) e.key as String: _typed(e.value),
    };
  }
  // Binary values can be views into a synchronous reply freed after decoding.
  if (value is Uint8List) return Uint8List.fromList(value);
  if (value is List) return [for (final item in value) _typed(item)];
  return value;
}

Object? _decode(Uint8List bytes) {
  if (bytes.isEmpty) throw const MusicError('音乐服务异常');
  final reply = pack.deserialize(bytes) as Map;
  if (reply['error'] case final Map error) {
    throw MusicError(
      error['message'],
      kind: error['kind'],
      code: error['code'],
    );
  }
  return _typed(reply['data']);
}

Object? _invoke(Json request) {
  final reply = _withInput(request, _call);
  try {
    if (reply.data == nullptr) throw const MusicError('音乐服务异常');
    return _decode(reply.data.asTypedList(reply.length));
  } finally {
    _free(reply);
  }
}

class MusicError implements Exception {
  const MusicError(this.message, {this.kind, this.code});
  final String? kind;
  final int? code;
  final String message;
  @override
  String toString() => message;
}

Future<Object?> send(Json request) async {
  final reply = ReceivePort();
  try {
    final accepted = _withInput(
      request,
      (bytes, length) => _send(
        bytes,
        length,
        reply.sendPort.nativePort,
        NativeApi.postCObject,
      ),
    );
    if (!accepted) throw const MusicError('音乐服务异常');
    return _decode(await reply.first as Uint8List);
  } finally {
    reply.close();
  }
}

@Native<UintPtr Function(Pointer<Uint8>, UintPtr)>(
  symbol: 'iey_spectrum',
  isLeaf: true,
)
external int _spectrum(Pointer<Uint8> out, int capacity);

// The caller may reuse a buffer for the lifetime of its ticker.
List<int> readSpectrum([Uint8List? buffer]) {
  final bytes = buffer ?? Uint8List(64);
  return _spectrum(bytes.address, bytes.length) == 64 ? bytes : const [];
}

final class _Clock extends Struct {
  @Uint64()
  external int position;
  @Int64()
  external int duration;
  @Uint64()
  external int state;
}

@Native<_Clock Function()>(symbol: 'iey_clock')
external _Clock _clock();

typedef PlaybackSample = ({
  int position,
  int? duration,
  bool playing,
  bool ended,
  bool failed,
});

PlaybackSample? readClock() {
  final value = _clock();
  if (value.state == 0) return null;
  return (
    position: value.position,
    duration: value.duration < 0 ? null : value.duration,
    playing: value.state == 2,
    ended: value.state == 3,
    failed: value.state == 4,
  );
}

@Native<Uint32 Function(Int64, Int32, Uint64, Int64, Bool, Bool)>(
  symbol: 'iey_heard',
)
external int heardSample(
  int session,
  int selection,
  int owner,
  int position,
  bool playing,
  bool jumped,
);

// Timeline mutations have no I/O. Publish their result before the next UI event.
Object? timeline(int session, String kind, [Json fields = const {}]) =>
    _invoke({
      'op': 'timeline',
      'session': session,
      'action': {'kind': kind, ...fields},
    });

List<String> searchHistory(List<String> terms, [String? query]) => (_invoke({
  'op': 'history',
  'action': {'kind': 'search', 'terms': terms, 'query': query},
}) as List).cast<String>();

({List<int> current, List<int> archived}) recentOrder(
  List<int> ids,
  List<int> times,
) {
  final order = _invoke({
    'op': 'history',
    'action': {'kind': 'order', 'ids': ids, 'times': times},
  }) as Json;
  return (
    current: (order['current'] as List).cast<int>(),
    archived: (order['archived'] as List).cast<int>(),
  );
}

typedef SongStats = ({int count, int? firstAt, int heardMs, int? at});

({int count, int firstAt}) recordStats(
  int at,
  SongStats? previous, {
  required bool resumed,
}) {
  final result = _invoke({
    'op': 'history',
    'action': {
      'kind': 'record',
      'at': at,
      'resumed': resumed,
      if (previous != null)
        'previous': {
          'firstLocalPlayMs': previous.firstAt ?? previous.at ?? at,
          'localPlays': previous.count,
          'heardSeconds': previous.heardMs ~/ 1000,
        },
    },
  }) as Json;
  return (
    count: result['localPlays'] as int,
    firstAt: result['firstLocalPlayMs'] as int,
  );
}

// Finalizers cannot propagate errors. Explicit disposal still reports failures
// to the caller, while collection is a last chance to release abandoned state.
Finalizer<int> nativeFinalizer(void Function(int) release) =>
    Finalizer<int>((handle) {
      try {
        release(handle);
      } catch (error, stack) {
        developer.log(
          'Native cleanup failed',
          name: 'iey',
          error: error,
          stackTrace: stack,
        );
      }
    });

/// One Rust PageIndex per distinct result stream. Completed streams release it
/// immediately. An abandoned page's visit can be collected with its history.
class PageIndex {
  static void _release(int key) => _invoke({'op': 'page', 'key': key});
  static final _cleanup = nativeFinalizer(_release);
  int? _key;

  List<int> accept(List<int> ids) {
    final reply = _invoke({'op': 'page', 'key': _key, 'ids': ids}) as Json;
    if (_key == null) {
      _key = reply['key'];
      _cleanup.attach(this, _key!, detach: this);
    }
    return (reply['indices'] as List).cast<int>();
  }

  void dispose() {
    if (_key case final key?) {
      _cleanup.detach(this);
      _key = null;
      _release(key);
    }
  }
}

Json receipts(Json marks, Json counts, Json action) => _invoke({
  'op': 'receipts',
  'snapshot': {'marks': marks, 'counts': counts, 'action': action},
}) as Json;

Json? parseInvitation(String raw) =>
    raw.contains('st.music.163.com/listen-together/')
    ? _invoke({'op': 'invitation', 'raw': raw}) as Json?
    : null;

/// One native RoomSync per connected room. Only small playback samples, queue
/// IDs and chat metadata cross the synchronous boundary.
class RoomSync {
  RoomSync(int owner, String room) {
    call('attach', {'owner': owner, 'room': room});
    _cleanup.attach(this, _session, detach: this);
  }
  static final _cleanup = nativeFinalizer(
    (session) => _invoke({
      'op': 'room_state',
      'session': session,
      'action': {'kind': 'dispose'},
    }),
  );
  static int _next = 0;
  final int _session = ++_next;
  Object? call(String kind, [Json args = const {}]) => _invoke({
    'op': 'room_state',
    'session': _session,
    'action': {'kind': kind, ...args},
  });
  int get pending => call('pending') as int;
  int get ticket => call('ticket') as int;
  bool applicable(int ticket) => call('applicable', {'ticket': ticket}) == true;
  List<int> get order => (call('order') as List).cast<int>();
  void publish(List<int> ids) => call('publish', {'ids': ids});
  void dispose() {
    _cleanup.detach(this);
    call('dispose');
  }
}
