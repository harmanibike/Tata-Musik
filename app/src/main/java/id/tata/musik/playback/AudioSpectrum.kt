package id.tata.musik.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory spectrum shared by the playback service and the Compose player UI.
 * Values are normalized to 0f..1f and are never persisted.
 */
object AudioSpectrum {
    private val _levels = MutableStateFlow(List(48) { 0f })
    val levels = _levels.asStateFlow()

    fun publish(values: List<Float>) {
        _levels.value = values
    }

    fun clear() {
        _levels.value = List(48) { 0f }
    }
}
