package studio.iey.data

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.ByteByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/** One generic password in the current user's login Keychain. */
internal object MacSessionKeychain : DesktopLoginStore {
    private interface Security : Library {
        fun SecKeychainGetUserInteractionAllowed(allowed: ByteByReference): Int
        fun SecKeychainSetUserInteractionAllowed(allowed: Byte): Int

        fun SecKeychainFindGenericPassword(
            keychain: Pointer?,
            serviceSize: Int,
            service: ByteArray,
            accountSize: Int,
            account: ByteArray,
            length: IntByReference?,
            data: PointerByReference?,
            item: PointerByReference?,
        ): Int

        fun SecKeychainItemFreeContent(attributes: Pointer?, data: Pointer): Int
        fun SecKeychainItemDelete(item: Pointer): Int

        fun SecKeychainAddGenericPassword(
            keychain: Pointer?,
            serviceSize: Int,
            service: ByteArray,
            accountSize: Int,
            account: ByteArray,
            size: Int,
            data: ByteArray,
            item: PointerByReference?,
        ): Int

        fun SecKeychainItemModifyAttributesAndData(
            item: Pointer,
            attributes: Pointer?,
            size: Int,
            data: ByteArray,
        ): Int
    }

    private interface CoreFoundation : Library {
        fun CFRelease(item: Pointer)
    }

    private val security by lazy { Native.load("Security", Security::class.java) }
    private val cf by lazy { Native.load("CoreFoundation", CoreFoundation::class.java) }
    private val service = "studio.iey.netease.session".encodeToByteArray()
    private val account = "current".encodeToByteArray()
    private const val NOT_FOUND = -25300
    private const val DUPLICATE = -25299

    private fun checkStatus(status: Int) {
        check(status == 0) { "macOS 钥匙串操作失败（$status）" }
    }

    // The login keychain's interaction switch is process-wide. Keep it scoped
    // to this synchronous lookup, and serialize our other keychain operations.
    @Synchronized
    private fun readSilently(): String? {
        val original = ByteByReference()
        checkStatus(security.SecKeychainGetUserInteractionAllowed(original))
        checkStatus(security.SecKeychainSetUserInteractionAllowed(0))
        return try {
            readPassword(interactive = false)
        } finally {
            checkStatus(security.SecKeychainSetUserInteractionAllowed(original.value))
        }
    }

    class InteractionRequired : Exception()

    @Synchronized
    override fun read(interactive: Boolean): String? = if (interactive) readPassword(interactive = true) else readSilently()

    private fun readPassword(interactive: Boolean): String? {
        val size = IntByReference()
        val data = PointerByReference()
        val status =
            security.SecKeychainFindGenericPassword(
                null,
                service.size,
                service,
                account.size,
                account,
                size,
                data,
                null,
            )
        if (status == NOT_FOUND) return null
        // A locked file-based keychain can return errSecAuthFailed for a silent lookup.
        if (!interactive && (status == -25308 || status == -25293)) throw InteractionRequired()
        checkStatus(status)
        val pointer = data.value ?: return null
        return try {
            val bytes = pointer.getByteArray(0, size.value)
            try {
                bytes.decodeToString()
            } finally {
                bytes.fill(0)
            }
        } finally {
            security.SecKeychainItemFreeContent(null, pointer)
        }
    }

    @Synchronized
    override fun save(value: String) {
        val bytes = value.encodeToByteArray()
        try {
            val status =
                security.SecKeychainAddGenericPassword(
                    null,
                    service.size,
                    service,
                    account.size,
                    account,
                    bytes.size,
                    bytes,
                    null,
                )
            if (status != DUPLICATE) {
                checkStatus(status)
                return
            }
            val item = PointerByReference()
            checkStatus(
                security.SecKeychainFindGenericPassword(
                    null,
                    service.size,
                    service,
                    account.size,
                    account,
                    null,
                    null,
                    item,
                )
            )
            try {
                checkStatus(
                    security.SecKeychainItemModifyAttributesAndData(
                        item.value,
                        null,
                        bytes.size,
                        bytes,
                    )
                )
            } finally {
                cf.CFRelease(item.value)
            }
        } finally {
            bytes.fill(0)
        }
    }

    @Synchronized
    override fun remove() {
        val item = PointerByReference()
        val status = security.SecKeychainFindGenericPassword(
            null, service.size, service, account.size, account, null, null, item,
        )
        if (status == NOT_FOUND) return
        checkStatus(status)
        try {
            val deleted = security.SecKeychainItemDelete(item.value)
            if (deleted != NOT_FOUND) checkStatus(deleted)
        } finally {
            cf.CFRelease(item.value)
        }
    }
}
