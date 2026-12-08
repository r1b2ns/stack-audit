package io.github.r1b2ns.stackaudit

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProcResourceProbeTest {
    private val proc: File = Files.createTempDirectory("proc").toFile()

    @AfterTest
    fun tearDown() {
        proc.deleteRecursively()
    }

    private fun stat(
        name: String,
        utime: Long,
        stime: Long,
    ) = "1 ($name) S 1 1 0 0 -1 0 0 0 0 0 $utime $stime 0 0 20 0 1 0"

    private fun write(
        path: String,
        content: String,
    ) {
        File(proc, path).apply { parentFile.mkdirs() }.writeText(content)
    }

    private fun probe() = ProcResourceProbe(proc, ticksPerSecond = 100, pageSize = 4096, cores = 8)

    @Test
    fun readsProcessCpuMemoryAndThreads() {
        write("stat", stat("demo", 300, 100))
        write("statm", "50000 2500 100 1 0 900 0")
        write("task/10/stat", stat("main", 200, 50))
        write("task/11/stat", stat("OkHttp Dispatcher", 7, 3))
        write("task/notanid/stat", stat("ignored", 1, 1))
        val reading = probe().read()
        assertEquals(4_000_000_000, reading.cpuNanos)
        assertEquals(2500L * 4096, reading.memoryBytes)
        assertEquals(
            listOf(Triple(10L, "main", 2_500_000_000L), Triple(11L, "OkHttp Dispatcher", 100_000_000L)),
            reading.threads.map { Triple(it.id, it.name, it.cpuNanos) }.sortedBy { it.first },
        )
        assertEquals(8, probe().cores)
    }

    @Test
    fun readsIoCounters() {
        write("io", "rchar: 1\nwchar: 2\nread_bytes: 4096\nwrite_bytes: 12288\n")
        val reading = probe().read()
        assertEquals(4096L, reading.diskReadBytes)
        assertEquals(12288L, reading.diskWriteBytes)
    }

    @Test
    fun measuresFoldersAndSpace() {
        val app = Files.createTempDirectory("app").toFile()
        try {
            File(app, "cache/a").apply { parentFile.mkdirs() }.writeBytes(ByteArray(300))
            File(app, "cache/nested/b").apply { parentFile.mkdirs() }.writeBytes(ByteArray(200))
            File(app, "files/c").apply { parentFile.mkdirs() }.writeBytes(ByteArray(50))
            val probe =
                ProcResourceProbe(
                    proc,
                    100,
                    4096,
                    8,
                    folders = listOf("cache" to File(app, "cache"), "files" to File(app, "files"), "missing" to File(app, "missing")),
                    space = { 1_000L to 9_000L },
                )
            val disk = probe.disk()
            assertEquals(listOf(FolderSize("cache", 500), FolderSize("files", 50), FolderSize("missing", 0)), disk.folders)
            assertEquals(1_000L, disk.freeBytes)
            assertEquals(9_000L, disk.totalBytes)
        } finally {
            app.deleteRecursively()
        }
    }

    @Test
    fun missingFilesGiveNullsInsteadOfFailing() {
        val reading = probe().read()
        assertNull(reading.cpuNanos)
        assertNull(reading.memoryBytes)
        assertEquals(emptyList(), reading.threads)
    }
}
