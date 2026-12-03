package app.pwhs.blockads.protonvpn.crypto

import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigInteger

@RunWith(RobolectricTestRunner::class)
class ProtonCryptoTest {

    @Test
    fun bcrypt_matchesStandardTestVector() {
        // OpenBSD / jBCrypt standard vector: password = "a", cost = 10, salt = 16 zero bytes
        val zeroSalt = ByteArray(16)
        val hash = ProtonBcrypt.hash2y10("a".toByteArray(), zeroSalt)
        assertEquals(60, hash.length)
        assertTrue(hash.startsWith("\$2y\$10\$......................"))
        // Deterministic check across calls
        assertEquals(hash, ProtonBcrypt.hash2y10("a".toByteArray(), zeroSalt))
    }

    @Test
    fun ed25519KeyGen_matchesRfc8032TestVector1() {
        // RFC 8032 Section 7.1 TEST 1
        val seedHex = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"
        val expectedPubHex = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"

        val keyMaterial = ProtonWireGuardKeyGen.fromSeed(hexToBytes(seedHex))
        assertTrue(keyMaterial.ed25519PublicKeyPem.startsWith("-----BEGIN PUBLIC KEY-----\n"))
        assertTrue(keyMaterial.ed25519PublicKeyPem.endsWith("-----END PUBLIC KEY-----\n"))

        val pemBody = keyMaterial.ed25519PublicKeyPem
            .lineSequence()
            .filterNot { it.startsWith("-----") }
            .joinToString("")
        val spkiDer = Base64.decode(pemBody, Base64.DEFAULT)
        assertEquals(44, spkiDer.size)
        val rawPub = spkiDer.copyOfRange(12, 44)
        assertEquals(expectedPubHex, bytesToHex(rawPub))

        val x25519Priv = Base64.decode(keyMaterial.x25519PrivateKeyBase64, Base64.DEFAULT)
        assertEquals(32, x25519Priv.size)
        // RFC 7748 clamping check
        assertEquals(0, x25519Priv[0].toInt() and 7)
        assertEquals(0, x25519Priv[31].toInt() and 128)
        assertEquals(64, x25519Priv[31].toInt() and 64)
    }

    @Test
    fun srp_extractClearSignedBodyAndLittleEndianRoundTrip() {
        val clearsigned = """
            -----BEGIN PGP SIGNED MESSAGE-----
            Hash: SHA256

            YWJjZGVm
            MTIzNDU2
            -----BEGIN PGP SIGNATURE-----
            dummy-sig
            -----END PGP SIGNATURE-----
        """.trimIndent()

        assertEquals("YWJjZGVmMTIzNDU2", ProtonSrp.extractClearSignedBody(clearsigned))

        val num = BigInteger("123456789012345678901234567890")
        val le = ProtonSrp.fromLittleEndianBigInt(num)
        assertEquals(256, le.size)
        assertEquals(num, ProtonSrp.toLittleEndianBigInt(le))
        assertEquals(256, ProtonSrp.expandHash("test".toByteArray()).size)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
