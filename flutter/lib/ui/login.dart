import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../core/account.dart';
import '../core/native.dart';
import 'design.dart';

Future<void> login(BuildContext context, Session session) async {
  final result = await showDialog<Json>(
    context: context,
    barrierDismissible: false,
    builder: (_) => const _Login(),
  );
  if (context.mounted && result != null) session.adopt(result);
}

class _Login extends StatefulWidget {
  const _Login();
  @override
  State<_Login> createState() => _LoginState();
}

class _LoginState extends State<_Login> {
  static const modes = ['扫码', '验证码', '手机密码', '邮箱'];
  int mode = 0;
  int ticket = 0;
  bool busy = false;
  String? error, url;
  String status = '请使用网易云音乐扫码';
  Timer? countdown;
  int seconds = 0;
  final name = TextEditingController();
  final country = TextEditingController(text: '86');
  final password = TextEditingController();
  Json get phone => {'phone': name.text.trim(), 'country': country.text.trim()};
  @override
  void initState() {
    super.initState();
    qr();
  }

  @override
  void dispose() {
    countdown?.cancel();
    ticket = 0;
    name.dispose();
    country.dispose();
    password.dispose();
    super.dispose();
  }

  Future<void> qr() async {
    final token = DateTime.now().microsecondsSinceEpoch;
    setState(() {
      ticket = token;
      url = error = null;
      status = '请使用网易云音乐扫码';
    });
    try {
      final link = await account('qr', {'ticket': token});
      if (!mounted || ticket != token) return;
      setState(() => url = link as String);
      while (ticket == token) {
        await Future<void>.delayed(const Duration(seconds: 2));
        if (!mounted || ticket != token) return;
        final data = await account('poll', {'ticket': token});
        if (!mounted || ticket != token) return;
        if (data is Json) {
          Navigator.pop(context, data);
          return;
        }
        setState(() => status = data as String);
      }
    } catch (e) {
      if (mounted && token == ticket) setState(() => error = e.toString());
    }
  }

  Future<void> switchTo(int? next) async {
    if (busy || mode == next) return;
    final token = ticket;
    setState(() {
      ticket = 0;
      busy = true;
      error = null;
    });
    try {
      final user = token == 0
          ? null
          : await account('cancel', {'ticket': token});
      if (!mounted) return;
      if (user != null || next == null) {
        Navigator.pop(context, user);
        return;
      }
      password.clear();
      if (mode == 3 || next == 3) name.clear();
      setState(() => mode = next);
      if (next == 0) qr();
    } catch (e) {
      if (mounted) setState(() => error = e.toString());
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> submit({bool code = false}) async {
    if (busy) return;
    if (name.text.trim().isEmpty || (!code && password.text.isEmpty)) {
      setState(() => error = '请填写完整的登录信息');
      return;
    }
    setState(() {
      busy = true;
      error = null;
    });
    try {
      if (code) {
        await account('code', phone);
        if (!mounted) return;
        seconds = 60;
        countdown = Timer.periodic(const Duration(seconds: 1), (t) {
          setState(() => seconds--);
          if (seconds == 0) t.cancel();
        });
      } else {
        final data = mode == 3
            ? await account('email', {
                'email': name.text.trim(),
                'password': password.text,
              })
            : await account('phone', {
                ...phone,
                'secret': password.text,
                'sms': mode == 1,
              });
        if (mounted) Navigator.pop(context, data);
      }
    } catch (e) {
      if (mounted) setState(() => error = e.toString());
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: !busy && ticket == 0,
    onPopInvokedWithResult: (popped, _) {
      if (!popped && !busy) switchTo(null);
    },
    child: AlertDialog(
      title: const Text('登录网易云音乐'),
      scrollable: true,
      content: SizedBox(
        width: 392,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Wrap(
              spacing: 6,
              children: [
                for (final (i, s) in modes.indexed)
                  ChoiceChip(
                    label: Text(s),
                    selected: mode == i,
                    showCheckmark: false,
                    onSelected: busy ? null : (_) => switchTo(i),
                  ),
              ],
            ),
            const SizedBox(height: 18),
            if (mode == 0) ...[
              if (url != null)
                SizedBox.square(
                  dimension: 204,
                  child: QrImageView(
                    data: url!,
                    size: 204,
                    backgroundColor: Colors.white,
                    semanticsLabel: '网易云音乐登录二维码',
                  ),
                )
              else if (error == null)
                const SizedBox(height: 204, child: Busy()),
              if (error == null)
                Padding(
                  padding: const EdgeInsets.only(top: 12),
                  child: Text(status),
                ),
              TextButton.icon(
                onPressed: busy ? null : qr,
                icon: const Icon(Icons.refresh_rounded),
                label: const Text('刷新二维码'),
              ),
            ] else ...[
              Row(
                children: [
                  if (mode != 3) ...[
                    SizedBox(
                      width: 114,
                      child: TextField(
                        controller: country,
                        keyboardType: TextInputType.phone,
                        decoration: InputDecoration(
                          labelText: '区号',
                          suffixIcon: IconButton(
                            tooltip: '选择国家或地区',
                            icon: const Icon(Icons.expand_more),
                            onPressed: () async {
                              final code = await showDialog<String>(
                                context: context,
                                builder: (_) => const _Regions(),
                              );
                              if (code != null && mounted) country.text = code;
                            },
                          ),
                          prefixText: '+',
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                  ],
                  Expanded(
                    child: TextField(
                      controller: name,
                      autofocus: true,
                      decoration: InputDecoration(
                        labelText: mode == 3 ? '网易邮箱' : '手机号',
                      ),
                    ),
                  ),
                ],
              ),
              Row(
                children: [
                  Expanded(
                    child: TextField(
                      controller: password,
                      obscureText: mode != 1,
                      enableSuggestions: false,
                      autocorrect: false,
                      decoration: InputDecoration(
                        labelText: mode == 1 ? '验证码' : '密码',
                      ),
                      onSubmitted: (_) => submit(),
                    ),
                  ),
                  if (mode == 1)
                    TextButton(
                      onPressed: busy || seconds > 0
                          ? null
                          : () => submit(code: true),
                      child: Text(seconds > 0 ? '${seconds}s' : '获取验证码'),
                    ),
                ],
              ),
            ],
            if (error != null)
              Text(
                error!,
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: busy ? null : () => switchTo(null),
          child: const Text('取消'),
        ),
        if (mode != 0)
          FilledButton(
            onPressed: busy ? null : submit,
            child: const Text('登录'),
          ),
      ],
    ),
  );
}

class _Regions extends StatefulWidget {
  const _Regions();
  @override
  State<_Regions> createState() => _RegionsState();
}

class _RegionsState extends State<_Regions> {
  late final data = account('regions');
  String query = '';
  @override
  Widget build(BuildContext context) => AlertDialog(
    title: const Text('国家或地区'),
    content: SizedBox(
      width: 380,
      height: 400,
      child: Column(
        children: [
          TextField(
            autofocus: true,
            onChanged: (q) => setState(
              () => query = q.trim().replaceFirst('+', '').toLowerCase(),
            ),
            decoration: const InputDecoration(hintText: '名称或区号'),
          ),
          Expanded(
            child: FutureBuilder(
              future: data,
              builder: (_, snap) {
                if (snap.hasError) return const Notice('暂时无法加载，可返回手动输入区号');
                if (!snap.hasData) return const Busy();
                final rows = (snap.data as List)
                    .cast<Json>()
                    .where(
                      (r) => r.values.any(
                        (v) => v.toString().toLowerCase().contains(query),
                      ),
                    )
                    .toList();
                return ListView.builder(
                  itemCount: rows.length,
                  itemBuilder: (_, i) => ListTile(
                    title: Text(rows[i]['name']),
                    trailing: Text('+${rows[i]['code']}'),
                    onTap: () => Navigator.pop(context, rows[i]['code']),
                  ),
                );
              },
            ),
          ),
        ],
      ),
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('返回'),
      ),
    ],
  );
}
