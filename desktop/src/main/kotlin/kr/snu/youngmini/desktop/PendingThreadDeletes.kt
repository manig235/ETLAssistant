package kr.snu.youngmini.desktop

import kr.snu.etlassistant.codex.ThreadPurge
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

internal class PendingThreadDeletes(private val paths: AppPaths) {
    private val directory = File(paths.root, "pending-thread-deletes")
    private val orphansSwept = File(paths.root, "thread-orphans-swept")

    /**
     * 0.5.5까지는 대화를 지워도 Codex rollout을 남겼다(#44). 시작 때 한 번, 저장된 대화([savedThreads])와
     * 지금 열린 대화([liveThreads]) 어디에도 없는 스레드의 rollout을 지울 목록에 넣고 완료 표시를 남긴다.
     * [savedThreads]가 null(대화 기록을 하나라도 읽지 못함)이면 아무것도 넣지 않고 다음 시작에 다시 본다.
     * [startedAt] 이후에 고친 rollout은 이번 실행에서 만든 대화일 수 있어 건드리지 않는다. 넣은 개수를 돌려준다.
     */
    fun enqueueOrphansOnce(savedThreads: Set<String>?, liveThreads: Set<String>, startedAt: Long): Int {
        if (orphansSwept.exists() || savedThreads == null) return 0
        val orphans = ThreadPurge.orphans(paths.codexHome, savedThreads + liveThreads, startedAt)
        enqueue(orphans)
        atomicWrite(orphansSwept, "${orphans.size}\n".toByteArray(Charsets.UTF_8))
        return orphans.size
    }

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
