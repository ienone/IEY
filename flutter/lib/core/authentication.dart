import 'catalog.dart' show SessionRequest;
import 'native.dart';

sealed class QrPoll {}

enum QrWaiting implements QrPoll { scan, confirmation }

final class QrAuthorized implements QrPoll {
  const QrAuthorized(this.profile);
  final Json profile;
}

class DialingRegion {
  DialingRegion.fromJson(Json item)
    : name = item['name'],
      code = item['code'],
      _english = item['en'],
      _locale = item['locale'];

  final String name, code, _english, _locale;

  bool matches(String query) =>
      name.contains(query) ||
      _english.toLowerCase().contains(query) ||
      _locale.toLowerCase() == query ||
      '+$code'.contains(query);
}

/// The form, QR challenge and session restoration share a single transport.
class Authentication {
  Authentication(this._request);
  final SessionRequest _request;
  final _smsSent = Stopwatch();

  Future<Json?> restore() async => await _request('restore', const {}) as Json?;
  Future<void> discardCorrupt() async {
    await _request('discard_corrupt', const {});
  }

  Future<void> logout() async {
    await _request('logout', const {});
  }

  Future<String> qr(int ticket) async =>
      await _request('qr', {'ticket': ticket}) as String;

  Future<QrPoll> poll(int ticket) async {
    final reply = await _request('poll', {'ticket': ticket});
    return switch (reply) {
      {'phase': 'waiting_scan'} => QrWaiting.scan,
      {'phase': 'waiting_confirm'} => QrWaiting.confirmation,
      {'phase': 'authorized', 'profile': final Json profile} => QrAuthorized(
        profile,
      ),
      _ => throw const MusicError('获取登录状态失败', kind: 'response'),
    };
  }

  // Authorization may have won the race with closing the dialog.
  Future<Json?> cancel(int ticket) async =>
      await _request('cancel', {'ticket': ticket}) as Json?;

  int get smsRemaining =>
      _smsSent.isRunning ? (60 - _smsSent.elapsed.inSeconds).clamp(0, 60) : 0;

  Future<void> sendCode(String phone, String country) async {
    await _request('code', {'phone': phone, 'country': country});
    _smsSent
      ..reset()
      ..start();
  }

  Future<Json> phone(
    String phone,
    String country,
    String secret, {
    required bool sms,
  }) async => await _request('phone', {
    'phone': phone,
    'country': country,
    'secret': secret,
    'sms': sms,
  }) as Json;

  Future<Json> email(String email, String password) async =>
      await _request('email', {'email': email, 'password': password}) as Json;

  Future<List<DialingRegion>> regions() async {
    final rows = await _request('regions', const {}) as List;
    return rows
        .cast<Json>()
        .map(DialingRegion.fromJson)
        .toList(growable: false);
  }
}
