package com.artvenn.app.messages

import java.io.File

internal enum class DraftWrite {
    /** [Conflict]: the stored copy is not the one the writer last saw; nothing was written. */
    Saved, Warning, Full, Failed, Conflict;

    val saved: Boolean get() = this == Saved || this == Warning
}

/** All accounts and writers share the no-backup directory. Only call from an I/O dispatcher. */
internal object DraftBudget {
    private const val WARNING = 8L * 1024 * 1024
    private const val LIMIT = 16L * 1024 * 1024
    private const val EDIT_RESERVE = 768L * 1024

    // The size check and atomic replacement form one admission. Acknowledgement records
    // have independent admission so a full draft area cannot strand a pending command.
    @Synchronized
    fun write(home: File, path: File, bytes: Int, pending: Boolean, commit: () -> Boolean): DraftWrite {
        if (bytes == 0) return if (commit()) DraftWrite.Saved else DraftWrite.Failed
        val root = File(home, "local-drafts")
        val used = if (root.exists()) {
            check(root.isDirectory)
            root.walkTopDown().onFail { _, failure -> throw failure }.filter(File::isFile).sumOf(File::length)
        } else 0L
        val old = path.length()
        val projected = used - old + bytes
        val ceiling = if (old > 0L) LIMIT + EDIT_RESERVE else LIMIT
        return when {
            !pending && projected > ceiling && projected > used -> DraftWrite.Full
            !commit() -> DraftWrite.Failed
            projected >= WARNING -> DraftWrite.Warning
            else -> DraftWrite.Saved
        }
    }
}
