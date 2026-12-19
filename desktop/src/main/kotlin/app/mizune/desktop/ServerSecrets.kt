package app.mizune.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/** Where the tokens of media server accounts are kept. Calls can block, so keep them off the UI thread. */
interface ServerSecrets {
    /** The account's token, or null when there's none or it can't be read. */
    fun read(accountId: String): String?

    /** Throws [IOException] when the token can't be kept. */
    fun write(accountId: String, token: String)

    /** Throws [IOException] when a token is there and can't be deleted. */
    fun delete(accountId: String)

    /** Whether any token is in a plain file, for want of a keyring. */
    val keptInFile: Boolean get() = false

    companion object {
        /** The store for this computer's system. Nothing is opened until it's first used. */
        fun system(dataDir: File): ServerSecrets = when {
            isMac -> MacKeychainSecrets()
            isWindows -> WindowsCredentialSecrets()
            else -> LinuxServerSecrets(File(dataDir, "servers.secret"))
        }
    }
}

/** Tokens that last as long as the process, for tests. */
class MemoryServerSecrets : ServerSecrets {
    private val tokens = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun read(accountId: String): String? = tokens[accountId]
    override fun write(accountId: String, token: String) {
        tokens[accountId] = token
    }
    override fun delete(accountId: String) {
        tokens.remove(accountId)
    }
}

/**
 * Generic passwords in the macOS Keychain. These are the older SecKeychain functions, which take
 * plain strings where SecItem wants dictionaries.
 */
internal class MacKeychainSecrets(private val service: String = "app.mizune.server") : ServerSecrets {
    @Suppress("FunctionName")
    private interface Security : Library {
        fun SecKeychainAddGenericPassword(
            keychain: Pointer?, serviceLength: Int, service: ByteArray, accountLength: Int, account: ByteArray,
            passwordLength: Int, password: ByteArray, item: PointerByReference?,
        ): Int

        fun SecKeychainFindGenericPassword(
            keychain: Pointer?, serviceLength: Int, service: ByteArray, accountLength: Int, account: ByteArray,
            passwordLength: IntByReference?, password: PointerByReference?, item: PointerByReference?,
        ): Int

        fun SecKeychainItemModifyAttributesAndData(item: Pointer, attributes: Pointer?, length: Int, data: ByteArray): Int
        fun SecKeychainItemDelete(item: Pointer): Int
        fun SecKeychainItemFreeContent(attributes: Pointer?, data: Pointer?): Int
    }

    private val security by lazy { Native.load("/System/Library/Frameworks/Security.framework/Security", Security::class.java) }
    private val release by lazy {
        NativeLibrary.getInstance("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation").getFunction("CFRelease")
    }

    override fun read(accountId: String): String? {
        val name = service.toByteArray()
        val account = accountId.toByteArray()
        val length = IntByReference()
        val data = PointerByReference()
        val status = security.SecKeychainFindGenericPassword(null, name.size, name, account.size, account, length, data, null)
        if (status != OK) return null
        return try {
            String(data.value.getByteArray(0, length.value), Charsets.UTF_8)
        } finally {
            security.SecKeychainItemFreeContent(null, data.value)
        }
    }

    override fun write(accountId: String, token: String) {
        val name = service.toByteArray()
        val account = accountId.toByteArray()
        val secret = token.toByteArray()
        val added = security.SecKeychainAddGenericPassword(null, name.size, name, account.size, account, secret.size, secret, null)
        if (added == DUPLICATE) {
            withItem(accountId) { check(security.SecKeychainItemModifyAttributesAndData(it, null, secret.size, secret)) }
        } else {
            check(added)
        }
    }

    override fun delete(accountId: String) = withItem(accountId) { check(security.SecKeychainItemDelete(it)) }

    /** Does [action] with the account's item, if it has one. */
    private fun withItem(accountId: String, action: (Pointer) -> Unit) {
        val name = service.toByteArray()
        val account = accountId.toByteArray()
        val item = PointerByReference()
        val status = security.SecKeychainFindGenericPassword(null, name.size, name, account.size, account, null, null, item)
        if (status == NOT_FOUND) return
        check(status)
        try {
            action(item.value)
        } finally {
            release.invokeVoid(arrayOf(item.value))
        }
    }

    private fun check(status: Int) {
        if (status != OK) throw IOException("The keychain answered with error $status")
    }

    private companion object {
        const val OK = 0
        const val DUPLICATE = -25299
        const val NOT_FOUND = -25300
    }
}

/** Generic credentials in the Windows Credential Manager. */
internal class WindowsCredentialSecrets(private val prefix: String = "Mizune/") : ServerSecrets {
    /** CREDENTIALW, with its FILETIME as two numbers. */
    @Structure.FieldOrder(
        "flags", "type", "targetName", "comment", "writtenLow", "writtenHigh", "blobSize", "blob", "persist",
        "attributeCount", "attributes", "targetAlias", "userName",
    )
    class Credential : Structure {
        @JvmField var flags = 0
        @JvmField var type = 0
        @JvmField var targetName: WString? = null
        @JvmField var comment: WString? = null
        @JvmField var writtenLow = 0
        @JvmField var writtenHigh = 0
        @JvmField var blobSize = 0
        @JvmField var blob: Pointer? = null
        @JvmField var persist = 0
        @JvmField var attributeCount = 0
        @JvmField var attributes: Pointer? = null
        @JvmField var targetAlias: WString? = null
        @JvmField var userName: WString? = null

        constructor() : super()
        constructor(pointer: Pointer) : super(pointer)
    }

    @Suppress("FunctionName")
    private interface Advapi : Library {
        fun CredWriteW(credential: Credential, flags: Int): Boolean
        fun CredReadW(target: WString, type: Int, flags: Int, credential: PointerByReference): Boolean
        fun CredDeleteW(target: WString, type: Int, flags: Int): Boolean
        fun CredFree(buffer: Pointer)
    }

    private val advapi by lazy { Native.load("advapi32", Advapi::class.java) }

    override fun read(accountId: String): String? {
        val found = PointerByReference()
        if (!advapi.CredReadW(WString(prefix + accountId), GENERIC, 0, found)) return null
        return try {
            val credential = Credential(found.value).apply { read() }
            credential.blob?.getByteArray(0, credential.blobSize)?.toString(Charsets.UTF_8)
        } finally {
            advapi.CredFree(found.value)
        }
    }

    override fun write(accountId: String, token: String) {
        val secret = token.toByteArray()
        val memory = com.sun.jna.Memory(secret.size.toLong().coerceAtLeast(1)).apply { write(0, secret, 0, secret.size) }
        val credential = Credential().apply {
            type = GENERIC
            targetName = WString(prefix + accountId)
            blobSize = secret.size
            blob = memory
            persist = LOCAL_MACHINE
            userName = WString(accountId)
        }
        if (!advapi.CredWriteW(credential, 0)) throw failure()
    }

    override fun delete(accountId: String) {
        if (!advapi.CredDeleteW(WString(prefix + accountId), GENERIC, 0) && Native.getLastError() != NOT_FOUND) throw failure()
    }

    private fun failure() = IOException("Credential Manager answered with error ${Native.getLastError()}")

    private companion object {
        const val GENERIC = 1
        const val LOCAL_MACHINE = 2
        const val NOT_FOUND = 1168
    }
}

/** The Secret Service as Mizune uses it. Every call throws [IOException] when the keyring fails. */
internal interface Keyring {
    fun lookup(accountId: String): String?
    fun store(accountId: String, token: String)
    fun clear(accountId: String)
}

/**
 * The system's keyring through libsecret, or where there's no libsecret or no keyring running, a
 * [file] only its owner can read. A token in the file is newer than one in the keyring.
 */
internal class LinuxServerSecrets(
    private val file: File,
    open: () -> Keyring? = { runCatching { LibSecretKeyring() }.getOrNull() },
) : ServerSecrets {
    private val keyring by lazy(open)

    override val keptInFile: Boolean get() = file.length() > 0

    @Synchronized
    override fun read(accountId: String): String? =
        kept().optString(accountId).ifEmpty { null } ?: runCatching { keyring?.lookup(accountId) }.getOrNull()

    @Synchronized
    override fun write(accountId: String, token: String) {
        val stored = keyring?.let { runCatching { it.store(accountId, token) }.isSuccess } == true
        val tokens = kept()
        if (!stored) save(tokens.put(accountId, token))
        else if (tokens.remove(accountId) != null) save(tokens)
    }

    @Synchronized
    override fun delete(accountId: String) {
        val tokens = kept()
        val wasInFile = tokens.remove(accountId) != null
        if (wasInFile) save(tokens)
        try {
            keyring?.clear(accountId)
        } catch (e: IOException) {
            // with no keyring running, the file was all there was
            if (!wasInFile) throw e
        }
    }

    private fun kept(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }

    /** Written beside the file and moved over it, owner-only from the moment it exists. */
    private fun save(tokens: JSONObject) {
        if (tokens.length() == 0) {
            Files.deleteIfExists(file.toPath())
            return
        }
        file.parentFile?.mkdirs()
        val next = File(file.path + ".new").toPath()
        Files.deleteIfExists(next)
        Files.createFile(next, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        Files.write(next, tokens.toString().toByteArray())
        Files.move(next, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

/** libsecret, loaded from the system when first asked for; throws if it isn't there. */
internal class LibSecretKeyring : Keyring {
    @Structure.FieldOrder("name", "type")
    class Attribute : Structure() {
        @JvmField var name: String? = null
        @JvmField var type = 0
    }

    @Structure.FieldOrder("name", "flags", "attributes", "reserved", "reserved1")
    class Schema : Structure() {
        @JvmField var name: String? = null
        @JvmField var flags = 0
        @JvmField var attributes: Array<Attribute> = Array(32) { Attribute() }
        @JvmField var reserved = 0
        @JvmField var reserved1: Array<Pointer?> = arrayOfNulls(7)
    }

    @Suppress("FunctionName")
    private interface LibSecret : Library {
        fun secret_password_store_sync(
            schema: Schema, collection: String?, label: String, password: String, cancellable: Pointer?,
            error: PointerByReference, vararg attributes: Any?,
        ): Boolean

        fun secret_password_lookup_sync(
            schema: Schema, cancellable: Pointer?, error: PointerByReference, vararg attributes: Any?,
        ): Pointer?

        fun secret_password_clear_sync(
            schema: Schema, cancellable: Pointer?, error: PointerByReference, vararg attributes: Any?,
        ): Boolean

        fun secret_password_free(password: Pointer)
    }

    private val library = runCatching { Native.load("libsecret-1.so.0", LibSecret::class.java) }
        .getOrElse { Native.load("secret-1", LibSecret::class.java) }

    private val schema = Schema().apply {
        name = "app.mizune.server"
        attributes[0].name = "account"
    }

    override fun lookup(accountId: String): String? {
        val error = PointerByReference()
        val found = library.secret_password_lookup_sync(schema, null, error, "account", accountId, null)
        check(error)
        if (found == null) return null
        return try {
            found.getString(0, "UTF-8")
        } finally {
            library.secret_password_free(found)
        }
    }

    override fun store(accountId: String, token: String) {
        val error = PointerByReference()
        val stored = library.secret_password_store_sync(
            schema, null, "Mizune media server sign-in", token, null, error, "account", accountId, null,
        )
        check(error)
        if (!stored) throw IOException("The keyring didn't keep the sign-in")
    }

    override fun clear(accountId: String) {
        val error = PointerByReference()
        // false just means there was nothing to clear
        library.secret_password_clear_sync(schema, null, error, "account", accountId, null)
        check(error)
    }

    private fun check(error: PointerByReference) {
        val failure = error.value ?: return
        // GError is a domain and a code, two ints, then the message
        val message = failure.getPointer(8)?.getString(0, "UTF-8")
        runCatching { NativeLibrary.getInstance("libglib-2.0.so.0").getFunction("g_error_free").invokeVoid(arrayOf(failure)) }
        throw IOException(message ?: "The keyring failed")
    }
}
