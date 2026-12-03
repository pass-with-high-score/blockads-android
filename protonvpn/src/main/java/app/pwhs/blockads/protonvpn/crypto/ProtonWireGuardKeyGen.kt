package app.pwhs.blockads.protonvpn.crypto

import android.util.Base64
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure Kotlin RFC 8032 Ed25519 keypair generator with PKIX PEM export and
 * RFC 7748 X25519 private key derivation for Proton VPN `/vpn/v1/certificate`.
 */
object ProtonWireGuardKeyGen {

    // SPKI DER prefix for Ed25519 public key (OID 1.3.101.112)
    private val ED25519_SPKI_PREFIX = byteArrayOf(
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val D = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val BY = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    private val BX = recoverX(BY)

    data class KeyMaterial(
        val ed25519PublicKeyPem: String,
        val x25519PrivateKeyBase64: String,
    )

    fun generate(random: SecureRandom = SecureRandom()): KeyMaterial {
        val seed = ByteArray(32)
        random.nextBytes(seed)
        return fromSeed(seed)
    }

    internal fun fromSeed(seed: ByteArray): KeyMaterial {
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
        val digest = MessageDigest.getInstance("SHA-512").digest(seed)
        val scalar = digest.copyOfRange(0, 32)
        scalar[0] = (scalar[0].toInt() and 248).toByte()
        scalar[31] = ((scalar[31].toInt() and 127) or 64).toByte()

        val pubBytes = encodePoint(scalarMultBase(scalar))
        val spkiDer = ED25519_SPKI_PREFIX + pubBytes
        val pemBody = Base64.encodeToString(spkiDer, Base64.NO_WRAP)
        val pem = "-----BEGIN PUBLIC KEY-----\n$pemBody\n-----END PUBLIC KEY-----\n"

        val x25519PrivBase64 = Base64.encodeToString(scalar, Base64.NO_WRAP)
        return KeyMaterial(
            ed25519PublicKeyPem = pem,
            x25519PrivateKeyBase64 = x25519PrivBase64,
        )
    }

    private data class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private fun scalarMultBase(scalarLe: ByteArray): Point {
        val base = Point(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P))
        var r = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        var q = base
        for (byteIdx in 0 until 32) {
            val b = scalarLe[byteIdx].toInt() and 0xff
            for (bit in 0 until 8) {
                if (((b ushr bit) and 1) == 1) {
                    r = pointAdd(r, q)
                }
                q = pointAdd(q, q)
            }
        }
        return r
    }

    private fun pointAdd(p1: Point, p2: Point): Point {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = BigInteger.valueOf(2).multiply(p1.t).multiply(p2.t).multiply(D).mod(P)
        val d = BigInteger.valueOf(2).multiply(p1.z).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return Point(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }

    private fun encodePoint(pt: Point): ByteArray {
        val zInv = pt.z.modInverse(P)
        val x = pt.x.multiply(zInv).mod(P)
        val y = pt.y.multiply(zInv).mod(P)
        val out = ByteArray(32)
        val yBe = y.toByteArray()
        val start = if (yBe.isNotEmpty() && yBe[0].toInt() == 0) 1 else 0
        val len = yBe.size - start
        for (i in 0 until minOf(len, 32)) {
            out[i] = yBe[yBe.size - 1 - i]
        }
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    private fun recoverX(y: BigInteger): BigInteger {
        val y2 = y.multiply(y).mod(P)
        val num = y2.subtract(BigInteger.ONE).mod(P)
        val den = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val xx = num.multiply(den.modInverse(P)).mod(P)
        var x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(xx).mod(P) != BigInteger.ZERO) {
            val sqrtM1 = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
            x = x.multiply(sqrtM1).mod(P)
        }
        if (x.testBit(0)) {
            x = P.subtract(x)
        }
        return x
    }
}
