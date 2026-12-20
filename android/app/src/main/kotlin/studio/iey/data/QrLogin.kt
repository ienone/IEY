package studio.iey.data

data class LoginQrCode(val url: String, val modules: List<BooleanArray>)

sealed interface LoginStatus {
    data object WaitingScan : LoginStatus

    data object WaitingConfirm : LoginStatus

    data object Expired : LoginStatus

    data class Authorized(val listener: Listener, val storageFailed: Boolean = false) : LoginStatus
}

interface QrLoginRepository {
    suspend fun startQrLogin(): LoginQrCode

    suspend fun pollQrLogin(): LoginStatus
}

data class DialingRegion(
    val name: String,
    val englishName: String,
    val code: String,
    val iso: String,
)

interface AccountLoginRepository : QrLoginRepository {
    suspend fun signOut()

    suspend fun dialingRegions(): List<DialingRegion>

    suspend fun sendLoginCode(phone: String, country: String)

    suspend fun loginPhoneCode(phone: String, country: String, code: String): LoginStatus.Authorized

    suspend fun loginPhonePassword(
        phone: String,
        country: String,
        password: String,
    ): LoginStatus.Authorized

    suspend fun loginEmail(email: String, password: String): LoginStatus.Authorized
}

class LoginFailure(message: String) : Exception(message)
