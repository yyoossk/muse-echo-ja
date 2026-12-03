package com.rusty.museecho.noise

/**
 * The responder side, for tests (a stand-in for the Muse VM).
 *
 * Round-12 lightweighting: this class used to sit in the main
 * source set beside [NoiseXXInitiator], but nothing in production
 * ever referenced it — its only caller is the tests' FakeVm — so
 * it moved here, to the test source set in the same package. The
 * pieces it builds on in NoiseXX.kt (SymmetricState, DH_LEN,
 * TAG_LEN) were widened from file-private to internal for this;
 * internal is module-scoped, so nothing became public API.
 */
class NoiseXXResponder(
    private val payload: ByteArray = ByteArray(0),
    private val generateKey: () -> X25519KeyPair = X25519KeyPair::generate,
) {
    private val ss = SymmetricState().apply { initialize() }
    private var e: X25519KeyPair? = null

    fun readMessage1AndWriteMessage2(msg1: ByteArray): ByteArray {
        if (msg1.size < DH_LEN) throw NoiseProtocolError("NoiseXX: message 1 too short")
        val remoteE = msg1.copyOfRange(0, DH_LEN)
        ss.mixHash(remoteE)
        ss.decryptAndHash(msg1.copyOfRange(DH_LEN, msg1.size))
        val eph = generateKey().also { e = it }
        ss.mixHash(eph.publicKey)
        ss.mixKey(x25519(eph, remoteE))
        val s = generateKey()
        val encS = ss.encryptAndHash(s.publicKey)
        ss.mixKey(x25519(s, remoteE))
        return eph.publicKey + encS + ss.encryptAndHash(payload)
    }

    fun readMessage3(msg3: ByteArray) {
        val rs = ss.decryptAndHash(msg3.copyOfRange(0, DH_LEN + TAG_LEN))
        ss.mixKey(x25519(e!!, rs))
        ss.decryptAndHash(msg3.copyOfRange(DH_LEN + TAG_LEN, msg3.size))
    }

    /** Returns (send, receive) from the responder's point of view. */
    fun split(): Pair<CipherState, CipherState> = ss.split().let { (c1, c2) -> c2 to c1 }
}
