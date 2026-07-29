package eu.kanade.tachiyomi.core.preference

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class InMemoryPreferenceStore(
    initialPreferences: Sequence<InMemoryPreference<*>> = emptySequence(),
) : PreferenceStore {

    private val preferences = initialPreferences.associateByTo(mutableMapOf()) { it.key() }

    override fun getString(key: String, defaultValue: String) = preference(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long) = preference(key, defaultValue)
    override fun getInt(key: String, defaultValue: Int) = preference(key, defaultValue)
    override fun getFloat(key: String, defaultValue: Float) = preference(key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean) = preference(key, defaultValue)
    override fun getStringSet(key: String, defaultValue: Set<String>) = preference(key, defaultValue)

    override fun <T> getObject(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = preference(key, defaultValue)

    override fun getAll(): Map<String, *> = preferences.mapValues { it.value.get() }

    @Suppress("UNCHECKED_CAST")
    private fun <T> preference(key: String, defaultValue: T): InMemoryPreference<T> =
        preferences.getOrPut(key) { InMemoryPreference(key, null, defaultValue) } as InMemoryPreference<T>

    internal class InMemoryPreference<T>(
        private val key: String,
        data: T?,
        private val defaultValue: T,
    ) : Preference<T> {
        private val state = MutableStateFlow(data ?: defaultValue)
        private var isSet = data != null

        override fun key(): String = key
        override fun get(): T = state.value
        override fun set(value: T) {
            isSet = true
            state.value = value
        }
        override fun isSet(): Boolean = isSet
        override fun delete() {
            isSet = false
            state.value = defaultValue
        }
        override fun defaultValue(): T = defaultValue
        override fun changes(): Flow<T> = state
        override fun stateIn(scope: CoroutineScope): StateFlow<T> = state
    }
}
