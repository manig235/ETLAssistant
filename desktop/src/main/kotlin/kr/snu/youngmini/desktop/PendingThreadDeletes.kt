package kr.snu.youngmini.desktop

import kr.snu.etlassistant.codex.ThreadPurge
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

internal class PendingThreadDeletes(private val paths: AppPaths) {
    private val directory = File(paths.root, "pending-thread-deletes")

    fun enqueue(ids: Collection<String>) {
        if (ids.isEmpty()) return
        Files.createDirectories(directory.toPath())
        for (id in ids) {
            require(ThreadPurge.isThreadId(id))
            try {
                Files.createFile(File(directory, id.lowercase()).toPath())
            } catch (_: FileAlreadyExistsException) {
                // Already queued.
            }
        }
    }

    fun purge(keptThreads: Set<String>, deleteThread: (String) -> Boolean) {
        for (marker in directory.listFiles().orEmpty()) {
            val id = marker.name
            if (!ThreadPurge.isThreadId(id) || id in keptThreads) continue
            try {
                val removed = deleteThread(id)
                ThreadPurge.delete(paths.codexHome, id)
                if (removed && ThreadPurge.find(paths.codexHome, id).isEmpty()) {
                    Files.deleteIfExists(marker.toPath())
                }
            } catch (_: IOException) {
                // Keep the marker for the next start.
            }
        }
    }
}
