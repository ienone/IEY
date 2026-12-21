package studio.iey.data

data class LoginQrCode(val url: String, val modules: List<BooleanArray>)

sealed interface LoginStatus {
    data object WaitingScan : LoginStatus

    data object WaitingConfirm : LoginStatus

    data object Expired : LoginStatus

    data class Authorized(val listener: Listener, val storageFailed: Boolean = false) : LoginStatus
}

data class DialingRegion(
    val name: String,
    val englishName: String,
    val code: String,
    val iso: String,
)

class LoginFailure(message: String) : Exception(message)
