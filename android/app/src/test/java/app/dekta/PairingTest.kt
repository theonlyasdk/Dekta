package app.dekta

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {

    private fun pairing(
        hostId: String = "8a".repeat(16),
        deviceId: String = "fb".repeat(16),
        fingerprint: String = "2c".repeat(32),
        token: String = "64".repeat(32),
        addresses: List<String> = listOf("192.168.1.20"),
        port: Int = 48261,
        transport: String? = null,
    ) = Pairing(
        v = 1,
        type = "pairing",
        hostId = hostId,
        addresses = addresses,
        port = port,
        fingerprint = fingerprint,
        deviceId = deviceId,
        token = token,
        transport = transport,
    )

    @Test
    fun acceptsWellFormedInvitation() {
        assertTrue(pairing().valid())
        assertFalse(pairing().usbOnly)
        assertTrue(pairing(addresses = emptyList()).valid())
        assertTrue(pairing(addresses = emptyList(), transport = "usb").valid())
        assertTrue(pairing(addresses = emptyList(), transport = "usb").usbOnly)
    }

    @Test
    fun rejectsMalformedCredentials() {
        assertFalse(pairing(hostId = "8a".repeat(15)).valid())
        assertFalse(pairing(deviceId = "zz".repeat(16)).valid())
        assertFalse(pairing(fingerprint = "2c".repeat(31)).valid())
        assertFalse(pairing(token = "64".repeat(31)).valid())
        assertFalse(pairing(token = "64".repeat(33)).valid())
    }

    @Test
    fun rejectsUnscopedOrExcessiveAddresses() {
        assertFalse(pairing(addresses = listOf("8.8.8.8")).valid())
        assertFalse(pairing(addresses = listOf("192.168.1.400")).valid())
        assertFalse(pairing(addresses = listOf("example.local")).valid())
        assertFalse(pairing(addresses = List(13) { "10.0.0.${it + 1}" }).valid())
    }

    @Test
    fun rejectsWrongVersionTypePortOrUsbScope() {
        assertFalse(pairing().copy(v = 2).valid())
        assertFalse(pairing().copy(type = "pairing_pending").valid())
        assertFalse(pairing(port = 80).valid())
        assertFalse(pairing(port = 65536).valid())
        assertFalse(pairing(transport = "usb").valid())
        assertFalse(pairing(addresses = emptyList(), transport = "lan").valid())
    }
}
