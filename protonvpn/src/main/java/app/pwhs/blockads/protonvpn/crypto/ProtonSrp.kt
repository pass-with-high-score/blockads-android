package app.pwhs.blockads.protonvpn.crypto

import android.util.Base64
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure Kotlin Proton SRP-6a (v3/v4) proof generator matching `ProtonMail/go-srp`.
 */
object ProtonSrp {

    private const val BIT_LENGTH = 2048
    private const val BYTE_LENGTH = BIT_LENGTH / 8
    private val GENERATOR = BigInteger.valueOf(2L)

    data class Proofs(
        val clientEphemeralBase64: String,
        val clientProofBase64: String,
        val expectedServerProofBase64: String,
    )

    fun generateProofs(
        version: Int,
        password: String,
        saltBase64: String,
        signedModulus: String,
        serverEphemeralBase64: String,
        random: SecureRandom = SecureRandom(),
    ): Proofs {
        require(version == 3 || version == 4) { "Unsupported Proton SRP auth version: $version" }

        val modulusBase64 = extractClearSignedBody(signedModulus)
        val modulusBytes = Base64.decode(modulusBase64, Base64.DEFAULT)
        val saltBytes = Base64.decode(saltBase64, Base64.DEFAULT)
        val serverEphemeralBytes = Base64.decode(serverEphemeralBase64, Base64.DEFAULT)

        val hashedPassword = hashPasswordV4(password.toByteArray(Charsets.UTF_8), saltBytes, modulusBytes)
        return computeProofs(modulusBytes, serverEphemeralBytes, hashedPassword, random)
    }

    internal fun extractClearSignedBody(signedMessage: String): String {
        val lines = signedMessage.replace("\r\n", "\n").lines()
        val startIdx = lines.indexOfFirst { it.startsWith("-----BEGIN PGP SIGNED MESSAGE-----") }
        val sigIdx = lines.indexOfFirst { it.startsWith("-----BEGIN PGP SIGNATURE-----") }
        require(startIdx >= 0 && sigIdx > startIdx) { "Invalid PGP clearsigned modulus" }

        var bodyStart = startIdx + 1
        while (bodyStart < sigIdx && lines[bodyStart].isNotBlank()) {
            bodyStart++
        }
        if (bodyStart < sigIdx && lines[bodyStart].isBlank()) {
            bodyStart++
        }
        return lines.subList(bodyStart, sigIdx).joinToString("").trim()
    }

    internal fun hashPasswordV4(
        password: ByteArray,
        salt: ByteArray,
        modulusBytes: ByteArray,
    ): ByteArray {
        val protonSuffix = "proton".toByteArray(Charsets.US_ASCII)
        val salt16 = ByteArray(16)
        val copyLen = minOf(salt.size, 10)
        System.arraycopy(salt, 0, salt16, 0, copyLen)
        System.arraycopy(protonSuffix, 0, salt16, copyLen, minOf(protonSuffix.size, 16 - copyLen))

        val crypted = ProtonBcrypt.hash2y10(password, salt16).toByteArray(Charsets.US_ASCII)
        return expandHash(crypted + modulusBytes)
    }

    internal fun expandHash(data: ByteArray): ByteArray {
        val out = ByteArray(256)
        val md = MessageDigest.getInstance("SHA-512")
        for (i in 0 until 4) {
            md.reset()
            md.update(data)
            md.update(i.toByte())
            System.arraycopy(md.digest(), 0, out, i * 64, 64)
        }
        return out
    }

    internal fun computeProofs(
        modulusBytes: ByteArray,
        serverEphemeralBytes: ByteArray,
        hashedPassword: ByteArray,
        random: SecureRandom = SecureRandom(),
        fixedClientSecret: BigInteger? = null,
    ): Proofs {
        val modulus = toLittleEndianBigInt(modulusBytes)
        val serverEphemeral = toLittleEndianBigInt(serverEphemeralBytes)
        validateParams(modulus, serverEphemeral)

        val modulusMinusOne = modulus.subtract(BigInteger.ONE)
        val multiplier = toLittleEndianBigInt(
            expandHash(fromLittleEndianBigInt(GENERATOR) + fromLittleEndianBigInt(modulus))
        ).mod(modulus)
        require(multiplier > BigInteger.ONE && multiplier < modulusMinusOne) {
            "SRP multiplier out of bounds"
        }

        val clientSecret = fixedClientSecret ?: generateClientSecret(modulusMinusOne, random)
        val clientEphemeralInt = GENERATOR.modPow(clientSecret, modulus)
        val clientEphemeralBytes = fromLittleEndianBigInt(clientEphemeralInt)

        val u = toLittleEndianBigInt(expandHash(clientEphemeralBytes + serverEphemeralBytes))
        val x = toLittleEndianBigInt(hashedPassword)

        val gx = GENERATOR.modPow(x, modulus)
        val kgx = multiplier.multiply(gx).mod(modulus)
        val base = serverEphemeral.subtract(kgx).mod(modulus)
        val exp = u.multiply(x).add(clientSecret).mod(modulusMinusOne)
        val sharedSecretInt = base.modPow(exp, modulus)
        val sharedSecretBytes = fromLittleEndianBigInt(sharedSecretInt)

        val clientProofBytes = expandHash(clientEphemeralBytes + serverEphemeralBytes + sharedSecretBytes)
        val serverProofBytes = expandHash(clientEphemeralBytes + clientProofBytes + sharedSecretBytes)

        return Proofs(
            clientEphemeralBase64 = Base64.encodeToString(clientEphemeralBytes, Base64.NO_WRAP),
            clientProofBase64 = Base64.encodeToString(clientProofBytes, Base64.NO_WRAP),
            expectedServerProofBase64 = Base64.encodeToString(serverProofBytes, Base64.NO_WRAP),
        )
    }

    private fun validateParams(modulus: BigInteger, serverEphemeral: BigInteger) {
        require(modulus.bitLength() == BIT_LENGTH) { "SRP modulus has incorrect bit length" }
        require(modulus.testBit(0) && modulus.testBit(1) && !modulus.testBit(2)) {
            "SRP modulus is not 3 mod 8"
        }
        val modulusMinusOne = modulus.subtract(BigInteger.ONE)
        require(serverEphemeral > BigInteger.ONE && serverEphemeral < modulusMinusOne) {
            "SRP server ephemeral out of bounds"
        }
        val halfModulus = modulus.shiftRight(1)
        require(halfModulus.isProbablePrime(10)) { "SRP modulus is not a safe prime" }
        require(GENERATOR.modPow(halfModulus, modulus) == modulusMinusOne) {
            "SRP modulus failed Lucas primality check"
        }
    }

    private fun generateClientSecret(modulusMinusOne: BigInteger, random: SecureRandom): BigInteger {
        val lowerBound = BigInteger.valueOf((BIT_LENGTH * 2).toLong())
        while (true) {
            val candidate = BigInteger(BIT_LENGTH, random)
            if (candidate > lowerBound && candidate < modulusMinusOne) {
                return candidate
            }
        }
    }

    internal fun toLittleEndianBigInt(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size)
        for (i in bytes.indices) {
            reversed[bytes.size - 1 - i] = bytes[i]
        }
        return BigInteger(1, reversed)
    }

    internal fun fromLittleEndianBigInt(num: BigInteger): ByteArray {
        val bigEndian = num.toByteArray()
        val out = ByteArray(BYTE_LENGTH)
        val start = if (bigEndian.isNotEmpty() && bigEndian[0].toInt() == 0) 1 else 0
        val len = bigEndian.size - start
        for (i in 0 until minOf(len, BYTE_LENGTH)) {
            out[i] = bigEndian[bigEndian.size - 1 - i]
        }
        return out
    }
}
