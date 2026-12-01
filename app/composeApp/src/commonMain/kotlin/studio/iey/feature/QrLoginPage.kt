package studio.iey.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import studio.iey.data.*
import studio.iey.navigation.PlayerState

@Composable
internal fun QrLoginPage(s: PlayerState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Action(Glyph.Back, "返回", s::pop, tone = ActionTone.Surface)
        Label("扫码登录", MaterialTheme.typography.headlineLarge)
    }
    val repository = s.repository as? QrLoginRepository
    if (repository == null || s.nickname != null) {
        Label(s.nickname?.let { "已登录为 $it" } ?: "离线模式暂不支持扫码登录")
        return
    }
    var attempt by remember { mutableIntStateOf(0) }
    var code by remember(attempt) { mutableStateOf<LoginQrCode?>(null) }
    var status by remember(attempt) { mutableStateOf("正在获取登录二维码") }
    var retry by remember(attempt) { mutableStateOf(false) }
    LaunchedEffect(repository, attempt) {
        try {
            code = repository.startQrLogin()
            status = "请使用网易云音乐 App 扫码"
            while (true) {
                delay(2000)
                when (val result = repository.pollQrLogin()) {
                    LoginStatus.WaitingScan -> Unit
                    LoginStatus.WaitingConfirm -> status = "已扫码，请在手机上确认登录"
                    LoginStatus.Expired -> {
                        status = "二维码已过期"
                        retry = true
                        break
                    }
                    is LoginStatus.Authorized -> {
                        s.signedIn(result.nickname)
                        break
                    }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            error.printStackTrace()
            status = "登录失败：" + error.message.orEmpty().ifBlank { error::class.simpleName.orEmpty() }
            retry = true
        }
    }
    TonalGroup {
        val modules = code?.modules
        if (modules != null && !retry) {
            Canvas(
                Modifier.padding(vertical = 12.dp).size(224.dp).semantics {
                    contentDescription = "网易云音乐登录二维码"
                }
            ) {
                drawRect(Color.White)
                val cell = floor(size.minDimension / modules.size)
                val inset = (size.minDimension - cell * modules.size) / 2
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
        Label(status, MaterialTheme.typography.bodyLarge)
        if (retry) TextButton(onClick = { attempt++ }) { Text("重新获取二维码") }
    }
}
