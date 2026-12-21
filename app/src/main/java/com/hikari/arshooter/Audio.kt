package com.hikari.arshooter

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** Короткие звуки боя: выстрелы, перезарядка, попадание. */
class Audio(context: Context) {

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val shots = intArrayOf(
        pool.load(context, R.raw.shot_glock, 1),
        pool.load(context, R.raw.shot_m4, 1),
        pool.load(context, R.raw.shot_sniper, 1)
    )
    private val reload = pool.load(context, R.raw.reload, 1)
    private val empty = pool.load(context, R.raw.empty, 1)
    private val hit = pool.load(context, R.raw.hit, 1)

    fun shot(weaponIndex: Int) {
        val id = shots[weaponIndex % shots.size]
        pool.play(id, 0.85f, 0.85f, 1, 0, 1f)
    }

    fun reload() {
        pool.play(reload, 0.7f, 0.7f, 1, 0, 1f)
    }

    fun empty() {
        pool.play(empty, 0.6f, 0.6f, 1, 0, 1f)
    }

    fun hit() {
        pool.play(hit, 0.5f, 0.5f, 1, 0, 1f)
    }

    fun release() {
        pool.release()
    }
}
