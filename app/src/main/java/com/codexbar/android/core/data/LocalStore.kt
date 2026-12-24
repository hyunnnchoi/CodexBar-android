package com.codexbar.android.core.data

import androidx.datastore.core.DataStore
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageException
import java.io.IOException

/** Says that the phone's storage is full where a plain [IOException] would pass for a network problem. */
class LocalStore<T>(private val store: DataStore<T>) : DataStore<T> by store {
    override suspend fun updateData(transform: suspend (t: T) -> T): T = try {
        store.updateData(transform)
    } catch (e: UsageException) {
        throw e
    } catch (e: IOException) {
        throw UsageException(UsageError.Kind.STORAGE_FULL, e.javaClass.simpleName, e)
    }
}
