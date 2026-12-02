package com.ayasheta.pulsesmartgym.core.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.ayasheta.pulsesmartgym.core.data.R
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Plays subtle, low-latency audio feedback when a repetition is newly registered.
 */
interface RepSoundPlayer {
    fun playRepTick()

    companion object {
        val NoOp: RepSoundPlayer = object : RepSoundPlayer {
            override fun playRepTick() = Unit
        }
    }
}

class SoundPoolRepSoundPlayer(
    appContext: Context,
    userPreferencesRepository: UserPreferencesRepository,
) : RepSoundPlayer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var isEnabled: Boolean = true

    @Volatile
    private var isLoaded: Boolean = false

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private val soundId: Int

    init {
        soundPool.setOnLoadCompleteListener { _, loadedId, status ->
            if (status == 0 && loadedId == soundId) {
                isLoaded = true
            }
        }
        soundId = soundPool.load(appContext, R.raw.rep_tick, 1)

        scope.launch {
            userPreferencesRepository.observePreferences()
                .map { it.repSoundEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    isEnabled = enabled
                }
        }
    }

    override fun playRepTick() {
        if (!isEnabled || !isLoaded || soundId == 0) return
        soundPool.play(soundId, 1f, 1f, 1, 0, 1f)
    }
}
