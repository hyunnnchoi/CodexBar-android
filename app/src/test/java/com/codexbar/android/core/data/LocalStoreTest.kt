package com.codexbar.android.core.data

import androidx.datastore.core.DataStore
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class LocalStoreTest {
    @Test
    fun `a failed write is a storage problem, not a network one`() {
        val full = object : DataStore<Int> {
            override val data: Flow<Int> = flowOf(1)
            override suspend fun updateData(transform: suspend (t: Int) -> Int): Int = throw IOException("ENOSPC")
        }
        val error = runCatching { runBlocking { LocalStore(full).updateData { it + 1 } } }.exceptionOrNull()
        assertEquals(Kind.STORAGE_FULL, (error as UsageException).error.kind)
    }
}
