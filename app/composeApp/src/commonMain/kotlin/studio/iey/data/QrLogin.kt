package studio.iey.data

data class LoginQrCode(val url: String, val modules: List<BooleanArray>)

sealed interface LoginStatus {
    data object WaitingScan : LoginStatus

    data object WaitingConfirm : LoginStatus

    data object Expired : LoginStatus

    data class Authorized(val nickname: String) : LoginStatus
}

interface QrLoginRepository {
    suspend fun startQrLogin(): LoginQrCode

    suspend fun pollQrLogin(): LoginStatus
}
