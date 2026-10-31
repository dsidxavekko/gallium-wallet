package app.gallium.wallet.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Test

/** Vectors from ethers.js `keccak256`; lengths chosen around the 136-byte block boundary. */
class Keccak256Test {

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun hash(bytes: ByteArray) = hex(Keccak256.hash(bytes))

    @Test
    fun empty() = assertEquals("c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470", hash(ByteArray(0)))

    @Test
    fun abc() = assertEquals("4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45", hash("abc".toByteArray()))

    @Test
    fun aroundTheBlockSize() {
        assertEquals("34367dc248bbd832f4e3e69dfaac2f92638bd0bbd18f2912ba4ef454919cf446", hash(ByteArray(135) { 0x61 }))
        assertEquals("a6c4d403279fe3e0af03729caada8374b5ca54d8065329a3ebcaeb4b60aa386e", hash(ByteArray(136) { 0x61 }))
        assertEquals("d869f639c7046b4929fc92a4d988a8b22c55fbadb802c0c66ebcd484f1915f39", hash(ByteArray(137) { 0x61 }))
    }

    @Test
    fun multipleBlocks() =
        assertEquals("a679e749a6af300c36e7ff2255d220864eab27b382f9cfdc5aa4d13563ba36ff", hash(ByteArray(300) { (it % 256).toByte() }))

    @Test
    fun approvalEventTopic() = assertEquals(
        "8c5be1e5ebec7d5bd14f71427d1e84f3dd0314c0f7b2291e5b200ac8c7c3b925",
        hash("Approval(address,address,uint256)".toByteArray()),
    )
}
