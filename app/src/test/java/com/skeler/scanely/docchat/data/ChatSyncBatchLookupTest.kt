package com.skeler.scanely.docchat.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

/** Restore reads local copies in chunks: the SELECT count follows the batch count, not the message count. */
class ChatSyncBatchLookupTest {
    private class Recorder(val stored: Map<String, MessageEntity>) {
        val lookups = mutableListOf<List<String>>()
        val upserted = mutableListOf<MessageEntity>()

        @Suppress("UNCHECKED_CAST")
        val dao = Proxy.newProxyInstance(ChatDao::class.java.classLoader, arrayOf(ChatDao::class.java)) { _, method, args ->
            when (method.name) {
                "messagesByIds" -> (args[0] as List<String>).also { lookups += it }.mapNotNull { stored[it] }
                "upsertMessages" -> upserted.addAll(args[0] as List<MessageEntity>).let { Unit }
                else -> error("unexpected DAO call ${method.name}")
            }
        } as ChatDao
    }

    private fun local(id: String, updatedAt: Long, synced: Boolean, chatId: String = "c") = MessageEntity(
        id = id, chatId = chatId, seq = 1, role = "ai", kind = "file", body = "{}", searchText = "",
        createdAt = 1, updatedAt = updatedAt, synced = synced
    )

    private fun remote(id: String, updatedAt: Long) = RemoteMessage(id, 1, "ai", "file", "{}", 1, updatedAt)

    @Test
    fun `a mixed batch keeps the merge rules`() = runTest {
        val recorder = Recorder(
            mapOf(
                "synced" to local("synced", updatedAt = 9, synced = true),
                "unsent-newer" to local("unsent-newer", updatedAt = 9, synced = false),
                "unsent-older" to local("unsent-older", updatedAt = 1, synced = false),
                "elsewhere" to local("elsewhere", updatedAt = 1, synced = true, chatId = "other")
            )
        )
        val remote = listOf("new", "synced", "unsent-newer", "unsent-older", "elsewhere").map { remote(it, 5) }
        mergeRemoteMessages(recorder.dao, "c", remote)
        assertEquals(1, recorder.lookups.size)
        assertEquals(listOf("new", "synced", "unsent-older"), recorder.upserted.map { it.id })
        assertEquals(setOf("c"), recorder.upserted.map { it.chatId }.toSet())
    }

    @Test
    fun `selects scale with chunks and stay under the bind limit`() = runTest {
        for ((count, selects) in listOf(1 to 1, MESSAGE_LOOKUP_CHUNK to 1, MESSAGE_LOOKUP_CHUNK + 1 to 2, 2_345 to 5)) {
            val recorder = Recorder(emptyMap())
            mergeRemoteMessages(recorder.dao, "c", (1..count).map { remote("m$it", 5) })
            assertEquals("$count messages", selects, recorder.lookups.size)
            assertEquals(count, recorder.upserted.size)
            assert(recorder.lookups.all { it.size <= 999 })
        }
    }
}
