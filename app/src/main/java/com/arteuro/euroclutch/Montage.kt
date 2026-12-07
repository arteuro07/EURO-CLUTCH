package com.arteuro.euroclutch

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import kotlin.concurrent.thread

/** Montage automatique : coupe autour des marqueurs et sortie verticale 1080x1920. */
@androidx.annotation.OptIn(UnstableApi::class)
class Montage(private val ctx: Context) {

    private companion object {
        const val PRE_MS = 10_000L
        const val POST_MS = 3_000L
        const val MAX_TOTAL_MS = 60_000L
    }

    /** Retourne la liste des segments [début, fin] en ms. */
    fun plan(durationMs: Long, markersMs: List<Long>): List<LongArray> {
        if (markersMs.isEmpty()) return listOf(longArrayOf(0L, minOf(durationMs, MAX_TOTAL_MS)))

        val raw = markersMs.sorted()
            .map { longArrayOf(maxOf(0L, it - PRE_MS), minOf(durationMs, it + POST_MS)) }
            .filter { it[1] - it[0] >= 1000L }
        if (raw.isEmpty()) return listOf(longArrayOf(0L, minOf(durationMs, MAX_TOTAL_MS)))

        val merged = ArrayList<LongArray>()
        for (s in raw) {
            val last = merged.lastOrNull()
            if (last != null && s[0] <= last[1]) last[1] = maxOf(last[1], s[1]) else merged.add(s)
        }

        val out = ArrayList<LongArray>()
        var total = 0L
        for (s in merged) {
            var len = s[1] - s[0]
            if (total + len > MAX_TOTAL_MS) len = MAX_TOTAL_MS - total
            if (len < 1500L) break
            out.add(longArrayOf(s[0], s[0] + len))
            total += len
        }
        return out
    }

    fun export(
        src: Uri, segs: List<LongArray>, crop: Boolean,
        onProgress: (Int) -> Unit, onDone: (Uri?, String?) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        val out = File(ctx.cacheDir, "montage_${System.currentTimeMillis()}.mp4")

        val layout = if (crop) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        else Presentation.LAYOUT_SCALE_TO_FIT

        val items = segs.map { seg ->
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(seg[0])
                .setEndPositionMs(seg[1])
                .build()
            val mi = MediaItem.Builder().setUri(src).setClippingConfiguration(clipping).build()
            EditedMediaItem.Builder(mi)
                .setEffects(Effects(
                    emptyList<AudioProcessor>(),
                    listOf<Effect>(Presentation.createForWidthAndHeight(1080, 1920, layout))
                ))
                .build()
        }
        val composition = Composition.Builder(EditedMediaItemSequence(items)).build()

        val encoderFactory = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(8_000_000).build())
            .build()

        var finished = false
        val holder = ProgressHolder()
        lateinit var transformer: Transformer

        val poll = object : Runnable {
            override fun run() {
                if (finished) return
                try {
                    if (transformer.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                        onProgress(holder.progress)
                    }
                } catch (_: Exception) {}
                main.postDelayed(this, 500)
            }
        }

        transformer = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finished = true
                    thread {
                        val uri = saveToGallery(out)
                        out.delete()
                        main.post { onDone(uri, if (uri == null) "Copie du montage impossible" else null) }
                    }
                }

                override fun onError(
                    composition: Composition, exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    finished = true
                    out.delete()
                    onDone(null, "Montage impossible : ${exportException.message}")
                }
            })
            .build()

        try {
            transformer.start(composition, out.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Exception) {
            finished = true
            onDone(null, "Montage impossible : ${e.message}")
        }
    }

    private fun saveToGallery(file: File): Uri? {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "TIKTOK_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/EURO CLUTCH/TikTok")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { os ->
                file.inputStream().use { it.copyTo(os) }
            }
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, done, null, null)
            uri
        } catch (_: Exception) {
            null
        }
    }
}
