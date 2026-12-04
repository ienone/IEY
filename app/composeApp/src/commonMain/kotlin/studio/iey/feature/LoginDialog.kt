package studio.iey.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.floor
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import studio.iey.data.*
import studio.iey.navigation.PlayerState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LoginDialog(s: PlayerState) {
    val repo = s.repository as? QrLoginRepository
    val colors = MaterialTheme.colorScheme
    var submitting by remember { mutableStateOf(false) }
    var showScan by remember { mutableStateOf(false) }
    var useCode by remember { mutableStateOf(true) }
    val accountFields = remember { LoginAccounts() }
    Dialog(
        onDismissRequest = { if (!submitting) s.dismissLogin() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(Modifier.padding(16.dp).widthIn(max = 740.dp).fillMaxWidth()) {
            val split = maxWidth >= 628.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) && repo is AccountLoginRepository
            val inset = if (split) 28.dp else 20.dp
            Surface(shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = inset).padding(top = 14.dp, bottom = inset)
                        .semantics { paneTitle = "登录网易云音乐" },
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("网易云音乐", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        QuietIconButton(onClick = s::dismissLogin, enabled = !submitting,
                            modifier = Modifier.semantics { contentDescription = "关闭登录" }) {
                            Symbol(Glyph.Close)
                        }
                    }
                    val scan: @Composable (Modifier) -> Unit = { modifier ->
                        if (repo != null) Box(modifier.testTag("login-scan")
                            .clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainer),
                            contentAlignment = Alignment.Center) {
                            ScanLogin(repo, { !submitting }, s::completeLogin)
                        }
                    }
                    val form: @Composable (Modifier) -> Unit = { modifier ->
                        if (repo is AccountLoginRepository)
                            Column(
                                modifier.testTag("login-form"),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                ConnectedButtonGroup(listOf("验证码", "密码"), if (useCode) 0 else 1,
                                    enabled = !submitting) { useCode = it == 0 }
                                key(useCode) {
                                    CredentialForm(repo, s, useCode, accountFields, submitting) {
                                        submitting = it
                                    }
                                }
                            }
                    }
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        when {
                            repo == null -> Text("当前为离线模式，无法连接网易云音乐")
                            split -> LoginColumns(scan, form)
                            else -> {
                                if (showScan || repo !is AccountLoginRepository)
                                    scan(Modifier.widthIn(max = 268.dp).fillMaxWidth().aspectRatio(1f))
                                else form(Modifier.fillMaxWidth())
                                if (repo is AccountLoginRepository)
                                    TextButton(
                                        onClick = { showScan = !showScan },
                                        enabled = !submitting,
                                    ) {
                                        Text(if (showScan) "账号登录" else "扫码登录")
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Measure the form first so either method, larger type and inline errors determine the row height.
@Composable
private fun LoginColumns(scan: @Composable (Modifier) -> Unit, form: @Composable (Modifier) -> Unit) {
    Layout(content = { scan(Modifier); form(Modifier) }, modifier = Modifier.fillMaxWidth()) { children, bounds ->
        val gap = 28.dp.roundToPx()
        val available = bounds.maxWidth - gap
        val left = (available * .4f).toInt()
        val right = available - left
        val fields = children[1].measure(Constraints(minWidth = right, maxWidth = right))
        val code = children[0].measure(Constraints.fixed(left, fields.height))
        layout(bounds.maxWidth, fields.height) {
            code.placeRelative(0, 0)
            fields.placeRelative(left + gap, 0)
        }
    }
}

private class LoginAccounts {
    var phone by mutableStateOf("")
    var passwordAccount by mutableStateOf<String?>(null)
    var region by mutableStateOf(DialingRegion("中国", "China", "86", "CN"))
}

@Composable
private fun ScanLogin(
    repo: QrLoginRepository,
    canPoll: () -> Boolean,
    complete: (LoginStatus.Authorized) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var qr by remember(attempt) { mutableStateOf<LoginQrCode?>(null) }
    var phase by remember(attempt) { mutableStateOf<LoginStatus?>(null) }
    var failed by remember(attempt) { mutableStateOf(false) }
    val pollingAllowed by rememberUpdatedState(canPoll)
    LaunchedEffect(repo, attempt) {
        try {
            qr = repo.startQrLogin()
            do {
                delay(2000)
                snapshotFlow { pollingAllowed() }.first { it }
                val result = repo.pollQrLogin()
                phase = result
                if (result is LoginStatus.Authorized) {
                    complete(result)
                    break
                }
            } while (phase != LoginStatus.Expired)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        when {
            failed || phase == LoginStatus.Expired -> {
                Text(
                    if (failed) "获取登录状态失败" else "二维码已过期",
                    style = MaterialTheme.typography.titleMedium,
                )
                FilledTonalButton(onClick = { attempt++ }) { Text("重新获取二维码") }
            }
            phase == LoginStatus.WaitingConfirm -> {
                Symbol(Glyph.Profile, Modifier.size(48.dp), MaterialTheme.colorScheme.primary)
                Text("已扫码，请在手机上确认登录")
            }
            else -> {
                Box(
                    Modifier.fillMaxSize().background(Color.White).padding(12.dp),
                    Alignment.Center,
                ) {
                    val modules = qr?.modules
                    if (modules == null) CircularProgressIndicator(Modifier.size(32.dp), color = Color.DarkGray)
                    else LoginCode(modules)
                }
            }
        }
    }
}

@Composable
private fun LoginCode(modules: List<BooleanArray>) {
    Canvas(Modifier.aspectRatio(1f).semantics { contentDescription = "网易云音乐登录二维码" }) {
        drawRect(Color.White)
        val cell = floor(size.minDimension / modules.size)
        val inset = floor((size.minDimension - cell * modules.size) / 2)
        modules.forEachIndexed { y, row ->
            row.forEachIndexed { x, black ->
                if (black)
                    drawRect(
                        Color.Black,
                        Offset(inset + x * cell, inset + y * cell),
                        Size(cell, cell),
                    )
            }
        }
    }
}

@Composable
private fun CredentialForm(
    repo: AccountLoginRepository,
    s: PlayerState,
    useCode: Boolean,
    fields: LoginAccounts,
    busy: Boolean,
    setBusy: (Boolean) -> Unit,
) {
    val country = fields.region.code
    val account = if (useCode) fields.phone else fields.passwordAccount ?: fields.phone
    val phoneLogin = useCode || (account.isNotBlank() && account.all(Char::isDigit))
    var secret by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var remaining by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val enabled = !busy && !sending
    val accountValid =
        if (phoneLogin) country.isNotEmpty() && account.length in 4..15
        else
            account.trim().let {
                it.substringBefore('@').isNotBlank() && it.substringAfter('@', "").contains('.')
            }
    val canSubmit =
        enabled && accountValid && if (useCode) secret.length in 4..8 else secret.isNotEmpty()
    LaunchedEffect(s.smsSentAt) {
        val sent = s.smsSentAt ?: return@LaunchedEffect
        do {
            remaining = (60 - sent.elapsedNow().inWholeSeconds.toInt()).coerceAtLeast(0)
            if (remaining > 0) delay(500)
        } while (remaining > 0)
    }
    fun request(sendCode: Boolean) {
        if (!enabled || !accountValid || (!sendCode && !canSubmit)) return
        sending = sendCode
        setBusy(true)
        error = null
        scope.launch {
            try {
                if (sendCode) {
                    repo.sendLoginCode(account, country)
                    s.smsSentAt = TimeSource.Monotonic.markNow()
                    remaining = 60
                } else {
                    val result =
                        when {
                            !phoneLogin -> repo.loginEmail(account.trim(), secret)
                            useCode -> repo.loginPhoneCode(account, country, secret)
                            else -> repo.loginPhonePassword(account, country, secret)
                        }
                    secret = ""
                    s.completeLogin(result)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: LoginFailure) {
                error = failure.message
            } catch (_: Exception) {
                error = if (sendCode) "发送失败，请稍后重试" else "登录失败，请稍后重试"
            } finally {
                sending = false
                setBusy(false)
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
            account,
            {
                if (useCode) {
                    fields.phone = it.filter(Char::isDigit).take(15)
                    if (fields.passwordAccount?.all(Char::isDigit) == true)
                        fields.passwordAccount = null
                } else {
                    fields.passwordAccount = it.trim()
                    if (it.isNotEmpty() && it.all(Char::isDigit)) fields.phone = it
                }
                error = null
            },
            Modifier.fillMaxWidth().testTag("login-account"),
            enabled = enabled,
            singleLine = true,
            label = { Text(if (useCode) "手机号" else "手机号或网易邮箱") },
            leadingIcon =
                if (phoneLogin) {
                    {
                        DialingRegionPicker(repo, fields.region, enabled) {
                            fields.region = it
                            error = null
                        }
                    }
                } else null,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = if (useCode) KeyboardType.Phone else KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            secret,
            {
                secret = if (useCode) it.filter(Char::isDigit).take(8) else it
                error = null
            },
            Modifier.fillMaxWidth().testTag("login-secret"),
            enabled = enabled,
            singleLine = true,
            label = { Text(if (useCode) "短信验证码" else "输入密码") },
            visualTransformation =
                if (useCode) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = if (useCode) KeyboardType.Number else KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions = KeyboardActions(onDone = { request(false) }),
            trailingIcon =
                if (useCode) {
                    {
                        TextButton(
                            onClick = { request(true) },
                            enabled = enabled && accountValid && remaining == 0,
                        ) {
                            Text(
                                when {
                                    sending -> "发送中"
                                    remaining > 0 -> "${remaining}s 后重发"
                                    else -> "获取验证码"
                                }
                            )
                        }
                    }
                } else null,
            shape = RoundedCornerShape(12.dp),
        )
        error?.let {
            Text(
                it,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Button(
            onClick = { request(false) },
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("login-submit"),
        ) {
            Text(if (busy && !sending) "正在登录…" else "登录")
        }
    }
}
