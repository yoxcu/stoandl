package de.yoxcu.stoandl.util

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/** Replace this file's content in one step: write a sibling `.tmp`, then move it over the file (atomically
 *  where the filesystem can). A reader never sees half a file. With [ownerOnly] it is 0600 from the start. */
fun File.writeTextAtomic(text: String, ownerOnly: Boolean = false) {
    val tmp = File(absoluteFile.parentFile, "$name.tmp")
    if (ownerOnly) {
        tmp.delete()
        Files.createFile(tmp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    }
    tmp.writeText(text)
    try {
        Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (e: Exception) {
        Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
