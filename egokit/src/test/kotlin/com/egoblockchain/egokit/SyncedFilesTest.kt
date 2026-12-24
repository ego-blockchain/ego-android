package com.egoblockchain.egokit

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SyncedFilesTest {
    @Test
    fun replaceWritesAndOverwritesWithoutLeavingTmp() {
        val dir = Files.createTempDirectory("synced").toFile()
        val f = File(dir, "sub/seed.enc")
        f.replaceSynced(byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(1, 2, 3), f.readBytes())
        f.replaceSynced(byteArrayOf(9))
        assertContentEquals(byteArrayOf(9), f.readBytes())
        assertFalse(File(f.path + ".tmp").exists())
        dir.deleteRecursively()
    }

    @Test
    fun syncedTextIsUtf8() {
        val dir = Files.createTempDirectory("synced").toFile()
        val f = File(dir, "a.json")
        f.writeSyncedText("ë€")
        assertEquals("ë€", f.readText())
        dir.deleteRecursively()
    }
}
