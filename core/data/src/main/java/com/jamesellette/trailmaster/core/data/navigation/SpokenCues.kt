/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spoken cues (Session 20B): junctions, off route and back on route, read by the phone's own text-to-speech,
 * which works with no signal (a voice that needs the network is passed over when an offline one is there).
 * Other audio ducks while it speaks. The engine starts on the first cue and is let go when following ends.
 */
@Singleton
class SpokenCues @Inject constructor(@ApplicationContext private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val queued = ArrayDeque<String>()
    private val ids = AtomicInteger()
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()

    /** Says [text], after anything already being said. Quiet in Do Not Disturb, like the alert sounds. */
    @Synchronized
    fun say(text: String) {
        val engine = tts
        if (engine == null) {
            queued.addLast(text)
            start()
            return
        }
        if (!ready) {
            queued.addLast(text)
            return
        }
        speak(engine, text)
    }

    /** Lets the engine go (following ended). */
    @Synchronized
    fun release() {
        queued.clear()
        tts?.runCatching { stop(); shutdown() }
        tts = null
        ready = false
        audio?.abandonAudioFocusRequest(focus)
    }

    private fun start() {
        tts = TextToSpeech(context) { status -> onReady(status == TextToSpeech.SUCCESS) }
    }

    @Synchronized
    private fun onReady(ok: Boolean) {
        val engine = tts ?: return
        if (!ok) {
            queued.clear()
            return
        }
        ready = true
        engine.setAudioAttributes(attributes)
        val locale = Locale.getDefault()
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
        // An offline voice for the language, if the engine has one: cues mustn't need a signal.
        runCatching {
            val current = engine.voice
            if (current == null || current.isNetworkConnectionRequired) {
                engine.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
                    ?.maxByOrNull { it.quality }
                    ?.let { engine.voice = it }
            }
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = done()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = done()
        })
        while (queued.isNotEmpty()) speak(engine, queued.removeFirst())
    }

    private fun speak(engine: TextToSpeech, text: String) {
        audio?.requestAudioFocus(focus)
        engine.speak(text, TextToSpeech.QUEUE_ADD, Bundle(), "cue-${ids.incrementAndGet()}")
    }

    private fun done() {
        if (tts?.isSpeaking != true) audio?.abandonAudioFocusRequest(focus)
    }
}
