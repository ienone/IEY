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
