import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:iey_flutter/core/account.dart';
import 'package:iey_flutter/core/authentication.dart';
import 'package:iey_flutter/core/catalog.dart';
import 'package:iey_flutter/core/native.dart';
import 'package:iey_flutter/ui/account/login.dart';
import 'package:material_ui/material_ui.dart';

Future<Session> showLogin(WidgetTester tester, SessionRequest request) async {
  final session = Session(
    authenticate: request,
    request: (method, _) async => switch (method) {
      'lists' => <Json>[],
      'likes' => {'ids': <int>[], 'tracks': <Json>[]},
      _ => fail(method),
    },
  );
  addTearDown(session.dispose);
  await tester.pumpWidget(
    MaterialApp(
      home: Builder(
        builder: (context) => Scaffold(
          body: TextButton(
            onPressed: () => login(context, session),
            child: const Text('打开'),
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('打开'));
  await tester.pumpAndSettle();
  return session;
}

void main() {
  testWidgets(
    'QR phases and storage failures do not depend on translated text',
    (tester) async {
      var polls = 0;
      final challenges = <int>[];
      await showLogin(tester, (method, data) async {
        final ticket = data['ticket'] as int;
        if (method == 'qr') {
          challenges.add(ticket);
          return 'https://example.com/login';
        }
        expect(ticket, challenges.last);
        if (method == 'cancel') return null;
        expect(method, 'poll');
        return switch (++polls) {
          1 => {'phase': 'waiting_scan'},
          2 => {'phase': 'waiting_confirm'},
          3 => throw const MusicError('请解锁系统密钥环后重试', kind: 'storage'),
          _ => throw const MusicError('Challenge expired', kind: 'qr_expired'),
        };
      });
      await tester.pump(const Duration(seconds: 2));
      expect(find.textContaining('已扫码'), findsNothing);
      await tester.pump(const Duration(seconds: 2));
      expect(find.textContaining('已扫码'), findsOneWidget);
      await tester.pump(const Duration(seconds: 2));
      expect(find.text('请解锁系统密钥环后重试'), findsOneWidget);
      await tester.tap(find.text('重新获取二维码'));
      await tester.pump();
      expect(challenges.toSet(), hasLength(2));
      await tester.pump(const Duration(seconds: 2));
      expect(find.text('二维码已过期'), findsOneWidget);
      await tester.tap(find.bySemanticsLabel('关闭登录'));
      await tester.pumpAndSettle();
    },
  );

  testWidgets('Cancellation wins over an in-flight QR poll', (tester) async {
    final reply = Completer<Object?>();
    final calls = <String>[];
    final session = await showLogin(tester, (method, data) async {
      calls.add(method);
      return switch (method) {
        'qr' => 'https://example.com/login',
        'poll' => await reply.future,
        'cancel' => null,
        _ => fail(method),
      };
    });
    await tester.pump(const Duration(seconds: 2));
    await tester.tap(find.bySemanticsLabel('关闭登录'));
    await tester.pumpAndSettle();
    reply.complete({
      'phase': 'authorized',
      'profile': {'id': 7},
    });
    await tester.pump(const Duration(seconds: 3));
    expect(calls, ['qr', 'poll', 'cancel']);
    expect(session.id, isNull);
  });

  testWidgets('Submitting a password cannot replace a confirmed QR login', (
    tester,
  ) async {
    final reply = Completer<Object?>();
    final calls = <String>[];
    final session = await showLogin(tester, (method, data) async {
      calls.add(method);
      return switch (method) {
        'qr' => 'https://example.com/login',
        'poll' => await reply.future,
        _ => fail(method),
      };
    });
    await tester.pump(const Duration(seconds: 2));
    expect(find.text('获取登录状态失败'), findsNothing);
    await tester.tap(find.text('密码'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).first, 'user@example.org');
    await tester.enterText(find.byType(TextField).last, 'test');
    await tester.pump();
    expect(calls, ['qr', 'poll']);
    await tester.tap(find.text('登录'));
    await tester.pump();
    expect(calls, ['qr', 'poll']);
    reply.complete({
      'phase': 'authorized',
      'profile': {'id': 7},
    });
    await tester.pumpAndSettle();
    expect(session.id, 7);
    expect(find.text('网易云音乐'), findsNothing);
  });

  testWidgets('Closing before the first QR poll leaves no scheduled work', (
    tester,
  ) async {
    final calls = <String>[];
    await showLogin(tester, (method, data) async {
      calls.add(method);
      return switch (method) {
        'qr' => 'https://example.com/login',
        'cancel' => null,
        _ => fail(method),
      };
    });
    await tester.tap(find.bySemanticsLabel('关闭登录'));
    await tester.pumpAndSettle();
    expect(calls, ['qr', 'cancel']);
  });

  testWidgets('Email sign-in can complete before the first QR poll', (
    tester,
  ) async {
    final calls = <String>[];
    final session = await showLogin(tester, (method, data) async {
      calls.add(method);
      if (method == 'qr') return 'https://example.com/login';
      expect(method, 'email');
      expect(data, {'email': 'user@example.org', 'password': 'test'});
      return {'id': 8};
    });
    await tester.tap(find.text('密码'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).first, 'user@example.org');
    await tester.enterText(find.byType(TextField).last, 'test');
    await tester.pump();
    await tester.tap(find.text('登录'));
    await tester.pumpAndSettle();
    expect(calls, ['qr', 'email']);
    expect(session.id, 8);
  });

  test(
    'SMS cooldown starts only on success and regions use service codes',
    () async {
      final calls = <String>[];
      final api = Authentication((method, data) async {
        calls.add(method);
        if (method == 'regions') {
          return [
            {'name': '中国', 'en': 'China', 'code': '86', 'locale': 'CN'},
          ];
        }
        expect(data['country'], '86');
        if (method == 'code' && calls.length == 2) {
          throw const MusicError('retry', kind: 'network');
        }
        if (method == 'phone') {
          expect(data['sms'], true);
          return {'id': 7};
        }
        return null;
      });
      final region = (await api.regions()).single;
      expect(['中国', 'china', 'cn', '+86'].every(region.matches), isTrue);
      await expectLater(
        api.sendCode('1234', region.code),
        throwsA(isA<MusicError>()),
      );
      expect(api.smsRemaining, 0);
      await api.sendCode('1234', region.code);
      expect(api.smsRemaining, greaterThan(0));
      expect(
        (await api.phone('1234', region.code, '0000', sms: true))['id'],
        7,
      );
      expect(calls, ['regions', 'code', 'code', 'phone']);
    },
  );

  test('An unrecognized QR reply cannot silently become a waiting state', () {
    final api = Authentication((_, _) async => {'phase': 'authorized'});
    return expectLater(
      api.poll(9),
      throwsA(isA<MusicError>().having((e) => e.kind, 'kind', 'response')),
    );
  });
}
