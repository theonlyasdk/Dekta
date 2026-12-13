package app.dekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {

    @Test
    fun hotkeyLengthAndCodeRange() {
        assertTrue(Action.Hotkey(listOf(0x11, 0x41)).valid())
        assertTrue(Action.Hotkey(List(8) { 0x41 }).valid())
        assertFalse(Action.Hotkey(emptyList()).valid())
        assertFalse(Action.Hotkey(List(9) { 0x41 }).valid())
        assertFalse(Action.Hotkey(listOf(0)).valid())
        assertFalse(Action.Hotkey(listOf(255)).valid())
        assertTrue(Action.Hotkey(listOf(254)).valid())
    }

    @Test
    fun textLengthAndNul() {
        assertTrue(Action.Text("").valid())
        assertTrue(Action.Text("x".repeat(2048)).valid())
        assertFalse(Action.Text("x".repeat(2049)).valid())
        assertFalse(Action.Text("a\u0000b").valid())
    }

    @Test
    fun volumeLevelRange() {
        assertTrue(Action.Volume(VolumeOperation.Set, 0f).valid())
        assertTrue(Action.Volume(VolumeOperation.Set, 1f).valid())
        assertFalse(Action.Volume(VolumeOperation.Set, 1.01f).valid())
        assertFalse(Action.Volume(VolumeOperation.Set, -0.01f).valid())
        assertTrue(Action.Volume(VolumeOperation.Up).valid())
        assertFalse(Action.AppVolume("chrome.exe", VolumeOperation.Set, 1.5f).valid())
        assertFalse(Action.AppVolume("", VolumeOperation.Set).valid())
        assertFalse(Action.AppVolume("dir/chrome.exe", VolumeOperation.Set).valid())
    }

    @Test
    fun sequenceAndDelayRules() {
        val step = Action.Text("hi")
        assertTrue(Action.Sequence(listOf(step)).valid())
        assertFalse(Action.Sequence(emptyList()).valid())
        assertFalse(Action.Sequence(List(33) { step }).valid())
        assertFalse(Action.Sequence(listOf(Action.Sequence(listOf(step)))).valid())
        assertTrue(Action.Sequence(listOf(Action.Delay(10_000), Action.Delay(10_000))).valid())
        assertFalse(Action.Sequence(List(4) { Action.Delay(10_000) }).valid())
        assertFalse(Action.Delay(500).valid())
        assertTrue(Action.Delay(500).valid(nested = true))
        assertFalse(Action.Delay(10_001).valid(nested = true))
    }

    @Test
    fun faderDetection() {
        assertTrue(Action.Volume(VolumeOperation.Set).isFader())
        assertFalse(Action.Volume(VolumeOperation.Up).isFader())
        assertTrue(Action.AppVolume("chrome.exe", VolumeOperation.Set).isFader())
        assertFalse(Action.MicMute().isFader())
    }

    @Test
    fun actionRoundTrips() {
        val action: Action = Action.Sequence(
            listOf(
                Action.Hotkey(listOf(0x11, 0x41)),
                Action.Delay(250),
                Action.AppVolume("chrome.exe", VolumeOperation.Set, 0.5f),
            ),
        )
        assertEquals(action, WireJson.decodeFromString<Action>(WireJson.encodeToString<Action>(action)))
    }

    @Test
    fun requestAndEventRoundTrips() {
        val press: Request = Request.Press("tap-1", Action.Media(MediaOperation.PlayPause))
        assertEquals(press, WireJson.decodeFromString<Request>(WireJson.encodeToString<Request>(press)))

        val state: Event = Event.State(
            volume = 0.25f,
            muted = false,
            micMuted = true,
            paused = false,
            outputId = "speakers",
            outputs = listOf(OutputDevice("speakers", "Speakers")),
            apps = listOf(AppAudio("chrome.exe", 0.5f, false)),
        )
        assertEquals(state, WireJson.decodeFromString<Event>(WireJson.encodeToString<Event>(state)))

        val stats: Event = Event.Stats(
            cpu = 0.42f,
            ram = 0.65f,
            gpu = 0.18f,
            cpuMhz = 3800,
            cpuCores = 16,
            cpuBrand = "Ryzen 7",
            diskFreeBytes = 300_000_000_000L,
            diskTotalBytes = 1_000_000_000_000L,
            gpuEngine = "3D",
            disks = listOf(
                Event.DiskInfo("C:", "Windows", 100_000_000_000L, 500_000_000_000L, "SSD", "NTFS"),
                Event.DiskInfo("D:", "Data", 200_000_000_000L, 500_000_000_000L, "HDD", "NTFS"),
            ),
        )
        assertEquals(stats, WireJson.decodeFromString<Event>(WireJson.encodeToString<Event>(stats)))

        val legacyStats = WireJson.decodeFromString<Event>(
            """{"v":1,"type":"stats","cpu":0.5,"disk_free_bytes":100,"disk_total_bytes":400}""",
        ) as Event.Stats
        assertEquals(100L, legacyStats.diskFreeBytes)
        assertEquals(400L, legacyStats.diskTotalBytes)
        assertTrue(legacyStats.disks.isEmpty())
    }

    @Test
    fun commandCwdValidationAndRoundTrip() {
        val cmd: Action = Action.Command("git", listOf("status"), cwd = "C:\\repo")
        assertTrue(cmd.valid())
        assertEquals(cmd, WireJson.decodeFromString<Action>(WireJson.encodeToString<Action>(cmd)))

        assertFalse(Action.Command("git", emptyList(), cwd = "   ").valid())
        assertFalse(Action.Command("git", emptyList(), cwd = "bad\u0000dir").valid())
        assertFalse(Action.Command("git", emptyList(), cwd = "x".repeat(2049)).valid())
    }

    @Test
    fun gpuVramFractionUsesPrimaryAdapter() {
        assertNull(gpuVramFraction(Event.Stats()))
        assertNull(
            gpuVramFraction(
                Event.Stats(
                    gpuAdapters = listOf(Event.GpuAdapterStats(name = "iGPU", dedicatedTotalBytes = 0L, dedicatedUsedBytes = 0L)),
                ),
            ),
        )
        assertNull(
            gpuVramFraction(
                Event.Stats(
                    gpuAdapters = listOf(Event.GpuAdapterStats(name = "dGPU", dedicatedTotalBytes = 8_000_000_000L, dedicatedUsedBytes = null)),
                ),
            ),
        )
        val stats = Event.Stats(
            gpuAdapters = listOf(
                Event.GpuAdapterStats(name = "iGPU", dedicatedTotalBytes = 512_000_000L, dedicatedUsedBytes = 256_000_000L),
                Event.GpuAdapterStats(name = "dGPU", dedicatedTotalBytes = 8_000_000_000L, dedicatedUsedBytes = 2_000_000_000L),
            ),
        )
        assertEquals(0.25f, gpuVramFraction(stats)!!, 0.0001f)
    }
}
