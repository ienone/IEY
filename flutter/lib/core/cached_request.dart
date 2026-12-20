import 'package:flutter/foundation.dart';

/// Deliver cached content in the first layout. A one-frame loading placeholder
/// would clamp PageStorage's restored offset to the height of an empty list.
class CachedRequest<T> {
  Future<T>? _request;
  T? value;
  void replace(T result) {
    value = result;
    _request = SynchronousFuture(result);
  }

  void clear() {
    value = null;
    _request = null;
  }

  Future<T> read(Future<T> Function() fetch, {bool refresh = false}) {
    if (refresh) clear();
    if (_request != null) return _request!;
    final pending = _request = Future<T>.sync(fetch);
    pending.then<void>(
      (result) {
        if (identical(_request, pending)) replace(result);
      },
      onError: (Object error) {
        // A refresh may already have replaced this request. Its result wins.
        if (identical(_request, pending)) clear();
      },
    );
    return pending;
  }
}

/// Coalesce simultaneous requests. A failed or temporary result may be
/// shown to the current callers without preventing a later retry.
class RequestCache<K extends Object, T> {
  RequestCache(this.capacity) : assert(capacity > 0);
  final int capacity;
  final _entries = <K, Future<T>>{};

  bool contains(K? key) => _entries.containsKey(key);

  Future<T> read(K key, Future<T> Function() load, {bool Function(T)? keep}) {
    final existing = _entries.remove(key);
    if (existing != null) return _entries[key] = existing;
    if (_entries.length >= capacity) _entries.remove(_entries.keys.first);
    final pending = _entries[key] = Future<T>.sync(load);
    void discard() {
      // Eviction and a new lookup may have replaced this request already.
      if (identical(_entries[key], pending)) _entries.remove(key);
    }

    pending.then<void>((value) {
      if (keep != null && !keep(value)) {
        discard();
      } else if (identical(_entries[key], pending)) {
        _entries[key] = SynchronousFuture(value);
      }
    }, onError: (Object _) => discard());
    return pending;
  }
}
