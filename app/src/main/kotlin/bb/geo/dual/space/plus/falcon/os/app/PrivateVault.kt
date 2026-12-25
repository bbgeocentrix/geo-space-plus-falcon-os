package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Private Storage encryption vault under GEO-Space/Private/.
 * AES-GCM with key derived from App lock PIN (or a vault password).
 * Files stored as <name>.vault  (header + iv + ciphertext).
 */
object PrivateVault {
    private const val ITER = 120_000
    private const val KEY_LEN = 256
    private const val GCM_TLEN = 128

    fun dir(c: Context): File = Store.privateStorage(c)

    private fun saltFile(c: Context) = File(dir(c), ".vault_salt")

    private fun salt(c: Context): ByteArray {
        val f = saltFile(c)
        if (f.exists() && f.length() >= 16) return f.readBytes().copyOf(16)
        val s = ByteArray(16).also { SecureRandom().nextBytes(it) }
        f.writeBytes(s)
        return s
    }

    private fun pin(c: Context): String? =
        c.getSharedPreferences("lock", 0).getString("pin", null)

    private fun key(c: Context, password: String): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt(c), ITER, KEY_LEN)
        val sk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
        return SecretKeySpec(sk.encoded, "AES")
    }

    /** Encrypt plain file into GEO-Space/Private/<name>.vault */
    fun encryptFile(c: Context, src: File, password: String? = null): File {
        val pass = password ?: pin(c) ?: throw IllegalStateException("Set App lock or pass a vault password")
        val k = key(c, pass)
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(GCM_TLEN, iv))
        val plain = src.readBytes()
        val enc = cipher.doFinal(plain)
        val out = File(dir(c), src.name + ".vault")
        out.outputStream().use { o ->
            o.write("GEO1".toByteArray())
            o.write(iv)
            o.write(enc)
        }
        return out
    }

    /** Decrypt .vault file to destination (or cache). */
    fun decryptFile(c: Context, vault: File, dest: File, password: String? = null): File {
        val pass = password ?: pin(c) ?: throw IllegalStateException("Set App lock or pass a vault password")
        val all = vault.readBytes()
        require(all.size > 16 && String(all.copyOfRange(0, 4)) == "GEO1") { "Not a GEO vault file" }
        val iv = all.copyOfRange(4, 16)
        val enc = all.copyOfRange(16, all.size)
        val k = key(c, pass)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(GCM_TLEN, iv))
        dest.writeBytes(cipher.doFinal(enc))
        return dest
    }

    fun listVaults(c: Context): List<File> =
        dir(c).listFiles()?.filter { it.isFile && it.name.endsWith(".vault") }?.sortedBy { it.name }.orEmpty()

    fun fingerprint(c: Context): String {
        val s = salt(c)
        return MessageDigest.getInstance("SHA-256").digest(s).joinToString("") { "%02x".format(it) }.take(12)
    }
}
