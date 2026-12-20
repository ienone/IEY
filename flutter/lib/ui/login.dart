import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'iey_menu.dart';

import 'package:qr_flutter/qr_flutter.dart';

import '../core/account.dart';
import '../core/native.dart';
import 'design.dart';
import 'shelf.dart';

Future<void> login(BuildContext context, Session session) async {
  final result = await showDialog<Json>(
    context: context,
    builder: (_) => _Login(session.smsSent),
  );
  if (context.mounted && result != null) session.adopt(result);
}

class _Login extends StatefulWidget {
  const _Login(this.smsSent);
  final Stopwatch smsSent;
  @override
  State<_Login> createState() => _LoginState();
}

class _LoginState extends State<_Login> {
  final name = TextEditingController(), secret = TextEditingController();
  String phone = '', country = '86', region = '中国';
  String? passwordAccount, error;
  bool code = true,
      showScan = false,
      split = false,
      busy = false,
      sending = false;
  int remaining = 0;
  Timer? countdown;

  int ticket = 0;
  String? url, scanError;
  bool confirming = false;
  Future<void>? checking;

  bool get phoneLogin => code || RegExp(r'^\d+$').hasMatch(name.text);
  bool get valid => phoneLogin
      ? name.text.length >= 4 && name.text.length <= 15
      : RegExp(r'^[^@\s]+@[^@\s]*\.[^@\s]+$').hasMatch(name.text.trim());
  bool get canSubmit =>
      !busy &&
      valid &&
      (code ? secret.text.length >= 4 : secret.text.isNotEmpty);

  @override
  void initState() {
    super.initState();
    updateCountdown();
  }

  void updateCountdown() {
    countdown?.cancel();
    if (!widget.smsSent.isRunning) return;
    remaining = math.max(0, 60 - widget.smsSent.elapsed.inSeconds);
    if (remaining == 0) return;
    countdown = Timer.periodic(const Duration(milliseconds: 500), (timer) {
      final value = math.max(0, 60 - widget.smsSent.elapsed.inSeconds);
      if (value != remaining) setState(() => remaining = value);
      if (value == 0) timer.cancel();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final width = math.min(740.0, MediaQuery.sizeOf(context).width - 32);
    split =
        width >=
        628 * math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
    if (split && ticket == 0) beginScan();
  }

  @override
  void dispose() {
    ticket = 0;
    countdown?.cancel();
    name.dispose();
    secret.dispose();
    super.dispose();
  }

  void finish(Json? profile) {
    ticket = 0;
    Navigator.of(context).pop(profile);
  }

  Future<void> close() async {
    if (busy) return;
    final id = ticket;
    if (id == 0) {
      finish(null);
      return;
    }
    setState(() {
      busy = true;
      ticket = 0;
    });
    try {
      final result = await account('cancel', {'ticket': id});
      if (mounted) finish(result as Json?);
    } on MusicError {
      if (mounted) finish(null);
    }
  }

  Future<void> beginScan() async {
    final id = ticket = DateTime.now().microsecondsSinceEpoch;
    url = scanError = null;
    confirming = false;
    try {
      final link = await account('qr', {'ticket': id});
      if (!mounted || id != ticket) return;
      setState(() => url = link as String);
      while (id == ticket) {
        await Future<void>.delayed(const Duration(seconds: 2));
        if (!mounted || id != ticket) return;
        if (busy || !split && !showScan) continue;
        checking = poll(id);
        await checking;
        checking = null;
      }
    } on MusicError catch (e) {
      if (mounted && id == ticket) {
        setState(
          () => scanError = e.message.contains('失效') ? '二维码已过期' : '获取登录状态失败',
        );
      }
    }
  }

  Future<void> poll(int id) async {
    final result = await account('poll', {'ticket': id});
    if (!mounted || id != ticket) return;
    if (result is Json) {
      finish(result);
      return;
    }
    final scanned = result == '请在手机上确认登录';
    if (confirming != scanned) setState(() => confirming = scanned);
  }

  void switchMethod(bool useCode) {
    if (busy || useCode == code) return;
    setState(() {
      code = useCode;
      error = null;
      name.text = code ? phone : passwordAccount ?? phone;
      secret.clear();
    });
  }

  void editAccount(String value) {
    setState(() {
      error = null;
      if (code) {
        phone = value;
        if (passwordAccount != null &&
            RegExp(r'^\d*$').hasMatch(passwordAccount!)) {
          passwordAccount = null;
        }
      } else {
        passwordAccount = value.trim();
        if (phoneLogin) phone = value;
      }
    });
  }

  Future<void> submit({bool sendCode = false}) async {
    if (sendCode ? busy || !valid || remaining > 0 : !canSubmit) return;
    setState(() {
      busy = true;
      sending = sendCode;
      error = null;
    });
    try {
      // A phone confirmation already in flight may complete the dialog.
      final id = ticket;
      await checking?.catchError((Object _) {});
      if (!mounted || ticket != id) return;
      final number = {'phone': name.text.trim(), 'country': country};
      if (sendCode) {
        await account('code', number);
        if (!mounted) return;
        widget.smsSent
          ..reset()
          ..start();
        updateCountdown();
      } else {
        final result = phoneLogin
            ? await account('phone', {
                ...number,
                'secret': secret.text,
                'sms': code,
              })
            : await account('email', {
                'email': name.text.trim(),
                'password': secret.text,
              });
        if (mounted) finish(result as Json);
      }
    } on MusicError catch (e) {
      if (mounted) setState(() => error = e.message);
    } finally {
      if (mounted) {
        setState(() {
          busy = false;
          sending = false;
        });
      }
    }
  }

  Widget scan(ThemeData theme) {
    final content = scanError != null
        ? Column(
            mainAxisSize: MainAxisSize.min,
            spacing: 12,
            children: [
              Text(scanError!, style: theme.textTheme.titleMedium),
              FilledButton.tonal(
                onPressed: busy
                    ? null
                    : () {
                        beginScan();
                        setState(() {});
                      },
                child: const Text('重新获取二维码'),
              ),
            ],
          )
        : confirming
        ? Column(
            mainAxisSize: MainAxisSize.min,
            spacing: 12,
            children: [
              Icon(
                Icons.person_rounded,
                size: 48,
                color: theme.colorScheme.primary,
              ),
              const Text('已扫码，请在手机上确认登录', textAlign: TextAlign.center),
            ],
          )
        : ColoredBox(
            color: Colors.white,
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Center(
                child: url == null
                    ? const Busy()
                    : AspectRatio(
                        aspectRatio: 1,
                        child: QrImageView(
                          data: url!,
                          padding: EdgeInsets.zero,
                          semanticsLabel: '网易云音乐登录二维码',
                        ),
                      ),
              ),
            ),
          );
    return ClipRRect(
      borderRadius: BorderRadius.circular(22),
      child: ColoredBox(
        color: theme.colorScheme.surfaceContainer,
        child: scanError == null && !confirming
            ? content
            : Center(child: content),
      ),
    );
  }

  Widget form(ThemeData theme) {
    final border = OutlineInputBorder(borderRadius: BorderRadius.circular(12));
    final account = InputDecoration(
      border: border,
      constraints: const BoxConstraints(minHeight: 56),
      contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 18),
      labelText: code ? '手机号' : '手机号或网易邮箱',
      prefixIcon: phoneLogin
          ? _RegionPicker(
              name: region,
              code: country,
              enabled: !busy,
              choose: (r) => setState(() {
                region = r['name'];
                country = r['code'].toString();
                error = null;
              }),
            )
          : null,
    );
    final credential = InputDecoration(
      border: border,
      constraints: const BoxConstraints(minHeight: 56),
      contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 18),
      labelText: code ? '短信验证码' : '输入密码',
      suffixIcon: code
          ? Padding(
              padding: const EdgeInsets.only(right: 6),
              child: TextButton(
                onPressed: !busy && valid && remaining == 0
                    ? () => submit(sendCode: true)
                    : null,
                child: Text(
                  sending
                      ? '发送中'
                      : remaining > 0
                      ? '${remaining}s 后重发'
                      : '获取验证码',
                ),
              ),
            )
          : null,
    );
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 16,
      children: [
        Padding(
          padding: const EdgeInsets.only(bottom: 2),
          child: IgnorePointer(
            ignoring: busy,
            child: ConnectedChoices<bool>(
              choices: const {true: '验证码', false: '密码'},
              selected: code,
              onSelect: switchMethod,
            ),
          ),
        ),
        TextField(
          controller: name,
          enabled: !busy,
          decoration: account,
          onChanged: editAccount,
          keyboardType: code ? TextInputType.phone : TextInputType.emailAddress,
          inputFormatters: code
              ? [
                  FilteringTextInputFormatter.digitsOnly,
                  LengthLimitingTextInputFormatter(15),
                ]
              : null,
          textInputAction: TextInputAction.next,
          autocorrect: false,
        ),
        TextField(
          controller: secret,
          enabled: !busy,
          decoration: credential,
          onChanged: (_) => setState(() => error = null),
          onSubmitted: (_) => submit(),
          keyboardType: code
              ? TextInputType.number
              : TextInputType.visiblePassword,
          inputFormatters: code
              ? [
                  FilteringTextInputFormatter.digitsOnly,
                  LengthLimitingTextInputFormatter(8),
                ]
              : null,
          textInputAction: TextInputAction.done,
          obscureText: !code,
          enableSuggestions: false,
          autocorrect: false,
        ),
        if (error != null)
          Semantics(
            liveRegion: true,
            child: Text(
              error!,
              style: theme.textTheme.bodyMedium?.copyWith(
                color: theme.colorScheme.error,
              ),
            ),
          ),
        ConstrainedBox(
          constraints: const BoxConstraints(minHeight: 52),
          child: FilledButton(
            onPressed: canSubmit ? submit : null,
            child: Text(busy && !sending ? '正在登录…' : '登录'),
          ),
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final inset = split ? 28.0 : 20.0;
    return PopScope<Json>(
      canPop: false,
      onPopInvokedWithResult: (done, _) {
        if (!done) close();
      },
      child: Dialog(
        constraints: const BoxConstraints(maxWidth: 740),
        insetPadding: const EdgeInsets.all(16),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(28)),
        backgroundColor: theme.colorScheme.surfaceContainerHigh,
        child: Semantics(
          namesRoute: true,
          label: '登录网易云音乐',
          child: Padding(
            padding: EdgeInsets.fromLTRB(inset, 14, inset, inset),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              spacing: 14,
              children: [
                Row(
                  spacing: 12,
                  children: [
                    Expanded(
                      child: Text(
                        '网易云音乐',
                        style: theme.textTheme.titleLarge?.copyWith(
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                    IconButton(
                      tooltip: '关闭登录',
                      onPressed: busy ? null : close,
                      icon: const Icon(Icons.close_rounded),
                    ),
                  ],
                ),
                Flexible(
                  child: SingleChildScrollView(
                    primary: false,
                    child: LayoutBuilder(
                      builder: (context, box) {
                        if (split) {
                          final left = (box.maxWidth - 28) * .4;
                          // Only the form determines height, including wrapped errors.
                          return Stack(
                            children: [
                              Padding(
                                padding: EdgeInsets.only(left: left + 28),
                                child: form(theme),
                              ),
                              Positioned(
                                left: 0,
                                top: 0,
                                bottom: 0,
                                width: left,
                                child: scan(theme),
                              ),
                            ],
                          );
                        }
                        return Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            if (showScan)
                              ConstrainedBox(
                                constraints: const BoxConstraints(
                                  maxWidth: 268,
                                ),
                                child: AspectRatio(
                                  aspectRatio: 1,
                                  child: scan(theme),
                                ),
                              )
                            else
                              form(theme),
                            TextButton(
                              onPressed: busy
                                  ? null
                                  : () {
                                      setState(() => showScan = !showScan);
                                      if (showScan && ticket == 0) beginScan();
                                    },
                              child: Text(showScan ? '账号登录' : '扫码登录'),
                            ),
                          ],
                        );
                      },
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _RegionPicker extends StatelessWidget {
  const _RegionPicker({
    required this.name,
    required this.code,
    required this.enabled,
    required this.choose,
  });
  final String name, code;
  final bool enabled;
  final ValueChanged<Json> choose;
  @override
  Widget build(BuildContext context) {
    return IeyMenuAnchor(
      style: MenuStyle(
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
        ),
      ),
      builder: (context, controller, _) => TextButton(
        onPressed: !enabled
            ? null
            : controller.isOpen
            ? controller.close
            : controller.open,
        style: TextButton.styleFrom(
          padding: const EdgeInsets.symmetric(horizontal: 10),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          spacing: 4,
          children: [
            Text('+$code', semanticsLabel: '选择国家或地区，$name，+$code'),
            Icon(
              controller.isOpen
                  ? Icons.arrow_drop_up_rounded
                  : Icons.arrow_drop_down_rounded,
            ),
          ],
        ),
      ),
      menuChildren: [_Regions(choose)],
    );
  }
}

class _Regions extends StatefulWidget {
  const _Regions(this.choose);
  final ValueChanged<Json> choose;
  @override
  State<_Regions> createState() => _RegionsState();
}

class _RegionsState extends State<_Regions> {
  late Future<Object?> data = account('regions');
  String query = '';
  @override
  Widget build(BuildContext context) => SizedBox(
    width: 268,
    child: Column(
      mainAxisSize: MainAxisSize.min,
      spacing: 6,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(10, 6, 10, 0),
          child: TextField(
            autofocus: true,
            onChanged: (s) => setState(() => query = s.trim().toLowerCase()),
            decoration: InputDecoration(
              labelText: '搜索国家、地区或区号',
              border: OutlineInputBorder(
                borderRadius: BorderRadius.circular(12),
              ),
            ),
          ),
        ),
        FutureBuilder(
          future: data,
          builder: (context, snap) {
            if (snap.hasError) {
              return TextButton(
                onPressed: () => setState(() => data = account('regions')),
                child: const Text('区号加载失败，重新加载'),
              );
            }
            if (!snap.hasData) return const SizedBox(height: 80, child: Busy());
            final rows = (snap.requireData as List)
                .cast<Json>()
                .where(
                  (r) =>
                      r['name'].toString().contains(query) ||
                      r['en'].toString().toLowerCase().contains(query) ||
                      r['locale'].toString().toLowerCase() == query ||
                      '+${r['code']}'.contains(query),
                )
                .toList();
            if (rows.isEmpty) {
              return const Padding(
                padding: EdgeInsets.all(16),
                child: Text('未找到匹配的地区'),
              );
            }
            return SizedBox(
              width: 268,
              height: math.min(5, rows.length) * 48.0,
              child: ListView.builder(
                primary: false,
                itemExtent: 48,
                itemCount: rows.length,
                itemBuilder: (context, i) {
                  final item = rows[i];
                  return MenuItemButton(
                    onPressed: () => widget.choose(item),
                    trailingIcon: Text('+${item['code']}'),
                    child: Text(item['name']),
                  );
                },
              ),
            );
          },
        ),
      ],
    ),
  );
}
