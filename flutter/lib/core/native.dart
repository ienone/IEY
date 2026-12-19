import 'dart:convert';
import 'dart:ffi';
import 'dart:isolate';

import 'package:ffi/ffi.dart';

@Native<Pointer<Utf8> Function(Pointer<Utf8>)>(symbol: 'iey_call')
external Pointer<Utf8> _call(Pointer<Utf8> request);

@Native<Void Function(Pointer<Utf8>)>(symbol: 'iey_free')
external void _free(Pointer<Utf8> reply);

typedef Json = Map<String, dynamic>;

Object? _invoke(Json request) {
  final input = jsonEncode(request).toNativeUtf8();
  try {
    final output = _call(input);
    try {
      final result = jsonDecode(output.toDartString()) as Json;
      if (result['error'] case final String message) throw MusicError(message);
      return result['data'];
    } finally {
      _free(output);
    }
  } finally {
    malloc.free(input);
  }
}

class MusicError implements Exception {
  const MusicError(this.message);
  final String message;
  @override
  String toString() => message;
}

Future<Object?> send(Json request) => Isolate.run(() => _invoke(request));

// Snapshot only reads the engine clock. No I/O or decoding on the UI isolate.
List<int> readSpectrum() => (_invoke({'op': 'spectrum'}) as List).cast<int>();

Json? readClock() => _invoke({'op': 'snapshot'}) as Json?;

// Timeline mutations have no I/O. Publish their result before the next UI event.
Object? timeline(int session, String kind, [Json fields = const {}]) =>
    _invoke({
      'op': 'timeline',
      'session': session,
      'action': {'kind': kind, ...fields},
    });

/// One Rust PageIndex per distinct result stream. Completed streams release it
/// immediately. An abandoned page's visit can be collected with its history.
class PageIndex {
  static void _release(int key) => _invoke({'op': 'page', 'key': key});
  static final _cleanup = Finalizer<int>(_release);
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
  }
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
  void dispose() => call('dispose');
}
