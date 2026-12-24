package com.egoblockchain.egokit

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

fun File.writeSynced(data: ByteArray) {
    FileOutputStream(this).use { out ->
        out.write(data)
        out.flush()
        out.fd.sync()
    }
}

fun File.writeSyncedText(text: String) = writeSynced(text.toByteArray(Charsets.UTF_8))

fun File.replaceSynced(data: ByteArray) {
    parentFile?.mkdirs()
    val tmp = File(path + ".tmp")
    tmp.writeSynced(data)
    if (!tmp.renameTo(this)) {
        delete()
        if (!tmp.renameTo(this)) {
            tmp.delete()
            throw IOException("Could not save $name")
        }
    }
}
