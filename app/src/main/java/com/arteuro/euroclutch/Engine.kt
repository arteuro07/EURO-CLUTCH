package com.arteuro.euroclutch

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.provider.MediaStore
import android.view.Surface
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Moteur de capture.
 *  - Vidéo : écran virtuel -> MediaCodec (H.264/HEVC) via Surface, encodage matériel.
 *  - Audio : son du jeu (AudioPlaybackCapture) + micro, mixés en une piste AAC.
 *  - BLACK BOX : tampon circulaire des derniers échantillons encodés.
 *  - REC : écriture MP4 activable/désactivable sans arrêter la capture.
 */
class Engine(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val cfg: Config,
    private val cb: Callback
) {

    data class Config(
        val width: Int,
        val height: Int,
        val dpi: Int,
        val fps: Int,
        val bitrate: Int,
        val hevc: Boolean,
        val micOn: Boolean,
        val gameGain: Float,
        val micGain: Float,
        val bufferSec: Int,
        val postSec: Int,
        val autoMark: Boolean,
        val startRec: Boolean
    )

    interface Callback {
        fun onRec(on: Boolean)
        fun onSaved(name: String, replay: Boolean)
        fun onMarker(auto: Boolean)
        fun onInfo(msg: String)
    }

    private class Sample(val video: Boolean, val pts: Long, val flags: Int, val data: ByteArray) {
        val key: Boolean = video && (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
    }

    private companion object {
        const val RATE = 44100
    }

    private val lock = Any()
    private val ring = ArrayDeque<Sample>()
    private val markersUs = ArrayList<Long>()
    private val io = Executors.newSingleThreadScheduledExecutor()

    @Volatile private var running = false
    @Volatile private var pendingSave = false
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    @Volatile private var videoFormat: MediaFormat? = null
    @Volatile private var audioFormat: MediaFormat? = null
    private var audioEnabled = false
    private var gameRec: AudioRecord? = null
    private var micRec: AudioRecord? = null
    private var videoThread: Thread? = null
    private var audioThread: Thread? = null
    private var videoOffset = 0L
    private var videoBaseSet = false
    private var baseBitrate = cfg.bitrate
    private var lastThermalFactor = 1f
    private var thermalListener: Any? = null

    // état REC (protégé par lock)
    private var wantRec = false
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var recUri: Uri? = null
    private var recName = ""
    private var recT0 = 0L
    private var vTrack = -1
    private var aTrack = -1
    private var recWaitFrom = -1L

    val isRecording: Boolean get() = synchronized(lock) { wantRec }

    private fun nowUs(): Long = System.nanoTime() / 1000L

    // ------------------------------------------------------------------ cycle de vie

    fun start() {
        running = true
        initAudio()
        initVideo()
        display = projection.createVirtualDisplay(
            "EURO_CLUTCH", cfg.width, cfg.height, cfg.dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface, null, null
        ) ?: throw IllegalStateException("Écran virtuel impossible")

        synchronized(lock) { wantRec = cfg.startRec }
        if (cfg.startRec) cb.onRec(true)

        videoThread = thread(name = "euro-video") { videoLoop() }
        if (audioEnabled) audioThread = thread(name = "euro-audio") { audioLoop() }
        registerThermal()
    }

    fun stop() {
        if (!running) return
        running = false
        unregisterThermal()
        try { videoThread?.join(1500) } catch (_: Exception) {}
        try { audioThread?.join(1500) } catch (_: Exception) {}
        synchronized(lock) {
            wantRec = false
            closeMuxer()
        }
        cb.onRec(false)
        try { display?.release() } catch (_: Exception) {}
        display = null
        try { videoCodec?.stop() } catch (_: Exception) {}
        try { videoCodec?.release() } catch (_: Exception) {}
        videoCodec = null
        try { surface?.release() } catch (_: Exception) {}
        surface = null
        try { audioCodec?.stop() } catch (_: Exception) {}
        try { audioCodec?.release() } catch (_: Exception) {}
        audioCodec = null
        try { gameRec?.stop() } catch (_: Exception) {}
        try { gameRec?.release() } catch (_: Exception) {}
        try { micRec?.stop() } catch (_: Exception) {}
        try { micRec?.release() } catch (_: Exception) {}
        gameRec = null
        micRec = null
        io.shutdown()
    }

    // ------------------------------------------------------------------ actions publiques

    fun startRec() {
        synchronized(lock) {
            if (wantRec) return
            wantRec = true
            recWaitFrom = -1L
        }
        requestKeyframe()
        cb.onRec(true)
    }

    fun stopRec() {
        var was = false
        synchronized(lock) {
            was = wantRec || muxer != null
            wantRec = false
            closeMuxer()
        }
        if (was) cb.onRec(false)
    }

    fun toggleRec() {
        if (isRecording) stopRec() else startRec()
    }

    fun addMarker(auto: Boolean, atUs: Long = nowUs()) {
        synchronized(lock) { markersUs.add(atUs) }
        cb.onMarker(auto)
    }

    /**
     * Clip BLACK BOX : les dernières secondes avant le tap + postSec secondes après.
     * Pendant un REC, le fichier contient déjà tout : on pose un marqueur au lieu de
     * créer un second fichier du même moment (doublon).
     */
    fun saveReplay() {
        if (isRecording) {
            addMarker(false)
            cb.onInfo("REC en cours : marqueur posé (le fichier contient déjà tout)")
            return
        }
        var busy = false
        synchronized(lock) {
            busy = pendingSave
            pendingSave = true
        }
        if (busy) {
            cb.onInfo("Un clip est déjà en cours de sauvegarde")
            return
        }
        val pressUs = nowUs()
        cb.onInfo("Clip : encore ${cfg.postSec} s puis sauvegarde")
        try {
            io.schedule(Runnable { finishReplay(pressUs) }, cfg.postSec.toLong(), TimeUnit.SECONDS)
        } catch (_: Exception) {
            pendingSave = false
            cb.onInfo("Sauvegarde impossible")
        }
    }

    private fun finishReplay(pressUs: Long) {
        try {
            val snap: List<Sample>
            val vf: MediaFormat?
            val af: MediaFormat?
            val marks: List<Long>
            synchronized(lock) {
                snap = ring.toList()
                vf = videoFormat
                af = audioFormat
                marks = markersUs.toList()
            }
            writeClip(
                snap, vf, af, marks,
                pressUs - cfg.bufferSec * 1_000_000L,
                pressUs + cfg.postSec * 1_000_000L
            )
        } finally {
            pendingSave = false
        }
    }

    // ------------------------------------------------------------------ init vidéo

    private fun hasEncoder(mime: String): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(mime, true) }
        }

    private fun initVideo() {
        val hevc = cfg.hevc && hasEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC)
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val bitrate = if (hevc) (cfg.bitrate * 0.7).toInt() else cfg.bitrate
        baseBitrate = bitrate

        var codec: MediaCodec? = null
        var lastError: Exception? = null
        for (cbr in listOf(true, false)) {
            try {
                val fmt = MediaFormat.createVideoFormat(mime, cfg.width, cfg.height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L)
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    if (cbr) setInteger(MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                }
                val c = MediaCodec.createEncoderByType(mime)
                try {
                    c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (e: Exception) {
                    c.release()
                    throw e
                }
                codec = c
                break
            } catch (e: Exception) {
                lastError = e
            }
        }
        val c = codec ?: throw IllegalStateException(
            "Encodeur vidéo indisponible: ${lastError?.message}")
        surface = c.createInputSurface()
        c.start()
        videoCodec = c
    }

    private fun requestKeyframe() {
        try {
            videoCodec?.setParameters(Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            })
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ init audio

    private fun initAudio() {
        val hasMic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            audioEnabled = false
            cb.onInfo("Pas d'autorisation micro : enregistrement sans audio")
            return
        }

        var game: AudioRecord? = null
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val pc = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val af = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
                val minBuf = AudioRecord.getMinBufferSize(
                    RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val g = AudioRecord.Builder()
                    .setAudioFormat(af)
                    .setBufferSizeInBytes(maxOf(minBuf, 16384) * 2)
                    .setAudioPlaybackCaptureConfig(pc)
                    .build()
                if (g.state == AudioRecord.STATE_INITIALIZED) game = g else g.release()
            } catch (_: Exception) {
                game = null
            }
        }

        var mic: AudioRecord? = null
        if (cfg.micOn) {
            try {
                val minMono = AudioRecord.getMinBufferSize(
                    RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val m = AudioRecord(
                    MediaRecorder.AudioSource.MIC, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minMono, 8192) * 2)
                if (m.state == AudioRecord.STATE_INITIALIZED) mic = m else m.release()
            } catch (_: Exception) {
                mic = null
            }
        }

        if (game == null && mic == null) {
            audioEnabled = false
            cb.onInfo("Audio indisponible : enregistrement sans son")
            return
        }
        if (game == null) cb.onInfo("Son du jeu non capturable : micro seul")

        try {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            audioCodec = c
            gameRec = game
            micRec = mic
            audioEnabled = true
        } catch (e: Exception) {
            game?.release()
            mic?.release()
            audioEnabled = false
            cb.onInfo("Encodeur audio indisponible")
        }
    }

    // ------------------------------------------------------------------ boucles

    private fun videoLoop() {
        val codec = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        while (running) {
            val idx = try {
                codec.dequeueOutputBuffer(info, 10_000)
            } catch (e: Exception) {
                break
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                videoFormat = codec.outputFormat
            } else if (idx >= 0) {
                val buf = codec.getOutputBuffer(idx)
                if (buf != null && info.size > 0 &&
                    (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val data = ByteArray(info.size)
                    buf.get(data)
                    onVideo(data, info.presentationTimeUs, info.flags)
                }
                codec.releaseOutputBuffer(idx, false)
            }
        }
    }

    private fun onVideo(data: ByteArray, rawPts: Long, flags: Int) {
        if (!videoBaseSet) {
            val now = nowUs()
            videoOffset = if (abs(rawPts - now) < 5_000_000L) 0L else now - rawPts
            videoBaseSet = true
        }
        addSample(Sample(true, rawPts + videoOffset, flags, data))
    }

    private fun audioLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val g = gameRec
        val m = micRec
        val codec = audioCodec ?: return
        val chunk = 1024
        val gameBuf = ShortArray(chunk * 2)
        val micBuf = ShortArray(chunk)
        val out = ByteArray(chunk * 4)
        val info = MediaCodec.BufferInfo()
        val gg = cfg.gameGain
        val mg = cfg.micGain

        try {
            g?.startRecording()
            m?.startRecording()
        } catch (e: Exception) {
            cb.onInfo("Audio indisponible")
            return
        }

        // Amorce l'encodeur audio avec un instant de silence : son format est connu tout de
        // suite, même si la capture du son du jeu n'envoie rien au début.
        try {
            val pi = codec.dequeueInputBuffer(50_000)
            if (pi >= 0) {
                val ib = codec.getInputBuffer(pi)
                if (ib != null) {
                    ib.clear()
                    ib.put(ByteArray(chunk * 4), 0, chunk * 4)
                    codec.queueInputBuffer(pi, 0, chunk * 4, nowUs() - 100_000L, 0)
                }
            }
            var tries = 0
            while (audioFormat == null && tries < 40 && running) {
                drainAudio(codec, info)
                if (audioFormat == null) Thread.sleep(10)
                tries++
            }
        } catch (_: Exception) {}

        var total = 0L
        var anchor = -1L
        var firstPts = -1L
        var ema = -1.0
        var lastAuto = 0L
        val startUs = nowUs()
        var gameLoud = false
        var warned = false

        while (running) {
            var frames = 0
            if (g != null) {
                val n = g.read(gameBuf, 0, gameBuf.size)
                if (n < 0) break
                if (n == 0) continue
                frames = n / 2
            } else if (m != null) {
                val n = m.read(micBuf, 0, micBuf.size)
                if (n < 0) break
                if (n == 0) continue
                frames = n
            }
            if (frames <= 0) continue

            var gotMic = 0
            if (m != null && g != null) {
                gotMic = m.read(micBuf, 0, frames, AudioRecord.READ_BLOCKING)
                if (gotMic < 0) gotMic = 0
            } else if (m != null) {
                gotMic = frames
            }

            var sumSq = 0.0
            var peak = 0
            for (i in 0 until frames) {
                var l = 0f
                var r = 0f
                if (g != null) {
                    l = gameBuf[2 * i] * gg
                    r = gameBuf[2 * i + 1] * gg
                    val a = abs(gameBuf[2 * i].toInt())
                    if (a > peak) peak = a
                }
                if (i < gotMic) {
                    val ms = micBuf[i] * mg
                    l += ms
                    r += ms
                }
                val li = l.toInt().coerceIn(-32768, 32767)
                val ri = r.toInt().coerceIn(-32768, 32767)
                sumSq += li.toDouble() * li + ri.toDouble() * ri
                out[4 * i] = li.toByte()
                out[4 * i + 1] = (li shr 8).toByte()
                out[4 * i + 2] = ri.toByte()
                out[4 * i + 3] = (ri shr 8).toByte()
            }
            val rms = sqrt(sumSq / (frames * 2))

            val now = nowUs()
            val dur = frames * 1_000_000L / RATE
            if (anchor < 0) anchor = now - dur
            var pts = anchor + total * 1_000_000L / RATE
            val actual = now - dur
            if (abs(pts - actual) > 80_000L) {
                anchor = actual - total * 1_000_000L / RATE
                pts = actual
            }
            total += frames
            if (firstPts < 0) firstPts = pts

            if (peak > 200) gameLoud = true
            if (g != null && !gameLoud && !warned && now - startUs > 25_000_000L) {
                warned = true
                cb.onInfo("Son du jeu muet : le jeu bloque peut-être la capture audio")
            }

            if (cfg.autoMark) {
                ema = if (ema < 0) rms else ema * 0.995 + rms * 0.005
                if (pts - firstPts > 20_000_000L && rms > 3500 && rms > ema * 3.2 &&
                    pts - lastAuto > 10_000_000L
                ) {
                    lastAuto = pts
                    addMarker(true, pts + dur)
                }
            }

            try {
                val idx = codec.dequeueInputBuffer(20_000)
                if (idx >= 0) {
                    val ib = codec.getInputBuffer(idx)
                    if (ib != null) {
                        ib.clear()
                        ib.put(out, 0, frames * 4)
                        codec.queueInputBuffer(idx, 0, frames * 4, pts, 0)
                    }
                }
                drainAudio(codec, info)
            } catch (e: Exception) {
                break
            }
        }
    }

    private fun drainAudio(codec: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val oi = codec.dequeueOutputBuffer(info, 0)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                audioFormat = codec.outputFormat
            } else if (oi >= 0) {
                val ob = codec.getOutputBuffer(oi)
                if (ob != null && info.size > 0 &&
                    (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    val data = ByteArray(info.size)
                    ob.get(data)
                    addSample(Sample(false, info.presentationTimeUs, 0, data))
                }
                codec.releaseOutputBuffer(oi, false)
            } else {
                return
            }
        }
    }

    // ------------------------------------------------------------------ tampon + fichier

    private fun addSample(s: Sample) {
        synchronized(lock) {
            ring.addLast(s)
            trim()
            if (wantRec) writeToFile(s)
        }
    }

    private fun trim() {
        val maxUs = (cfg.bufferSec + cfg.postSec) * 1_000_000L + 1_500_000L
        val newest = ring.last().pts
        while (ring.size > 1 && newest - ring.first().pts > maxUs) ring.removeFirst()
        if (!wantRec && ring.isNotEmpty()) {
            val oldest = ring.first().pts
            markersUs.removeAll { it < oldest }
        }
    }

    private fun newVideoFile(prefix: String): Triple<Uri, ParcelFileDescriptor, String> {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "${prefix}_$stamp.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/EURO CLUTCH")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
        ) ?: throw IllegalStateException("Création du fichier impossible")
        val p = ctx.contentResolver.openFileDescriptor(uri, "rw")
            ?: throw IllegalStateException("Ouverture du fichier impossible")
        return Triple(uri, p, name)
    }

    private fun markReady(uri: Uri) {
        try {
            val v = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, v, null, null)
        } catch (_: Exception) {}
    }

    // appelé sous lock
    private fun openMuxer(t0: Long): Boolean {
        return try {
            val f = newVideoFile("EURO")
            val m = MediaMuxer(f.second.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            vTrack = m.addTrack(videoFormat!!)
            val af = audioFormat
            aTrack = if (audioEnabled && af != null) m.addTrack(af) else -1
            m.start()
            muxer = m
            pfd = f.second
            recUri = f.first
            recName = f.third
            recT0 = t0
            true
        } catch (e: Exception) {
            wantRec = false
            cb.onInfo("Fichier impossible : ${e.message}")
            cb.onRec(false)
            false
        }
    }

    // appelé sous lock
    private fun writeToFile(s: Sample) {
        if (muxer == null) {
            if (!s.key) return
            if (videoFormat == null) return
            // Attend le format audio, mais jamais plus de 3 s : sinon le fichier ne serait
            // jamais créé (ou commencerait en retard) si la capture du son du jeu reste muette.
            if (audioEnabled && audioFormat == null) {
                if (recWaitFrom < 0) recWaitFrom = s.pts
                if (s.pts - recWaitFrom < 3_000_000L) return
            }
            recWaitFrom = -1L
            if (!openMuxer(s.pts)) return
        }
        if (s.pts < recT0) return
        val track = if (s.video) vTrack else aTrack
        if (track < 0) return
        val info = MediaCodec.BufferInfo()
        info.set(0, s.data.size, s.pts - recT0, s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
        try {
            muxer!!.writeSampleData(track, ByteBuffer.wrap(s.data), info)
        } catch (e: Exception) {
            wantRec = false
            closeMuxer()
            cb.onInfo("Enregistrement interrompu")
            cb.onRec(false)
        }
    }

    // appelé sous lock
    private fun closeMuxer() {
        val m = muxer ?: return
        muxer = null
        var ok = true
        try { m.stop() } catch (_: Exception) { ok = false }
        try { m.release() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        val uri = recUri
        recUri = null
        if (uri != null) {
            if (ok) {
                markReady(uri)
                val t0 = recT0
                Markers.put(ctx, recName, markersUs.filter { it >= t0 }.map { (it - t0) / 1000L })
                cb.onSaved(recName, false)
            } else {
                try { ctx.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            }
        }
        vTrack = -1
        aTrack = -1
    }

    private fun writeClip(
        snap: List<Sample>, vf: MediaFormat?, af: MediaFormat?, marks: List<Long>,
        lowUs: Long, highUs: Long
    ) {
        // départ : dernière image clé avant la borne basse (sinon la première disponible)
        var first = snap.indexOfLast { it.key && it.pts <= lowUs }
        if (first < 0) first = snap.indexOfFirst { it.key }
        if (vf == null || first < 0) {
            cb.onInfo("Rien à sauver pour l'instant")
            return
        }
        val t0 = snap[first].pts
        var uri: Uri? = null
        var p: ParcelFileDescriptor? = null
        var m: MediaMuxer? = null
        var name = ""
        try {
            val f = newVideoFile("EURO_CLIP")
            uri = f.first
            p = f.second
            name = f.third
            m = MediaMuxer(p.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vt = m.addTrack(vf)
            val at = if (af != null && audioEnabled) m.addTrack(af) else -1
            m.start()
            val info = MediaCodec.BufferInfo()
            for (s in snap) {
                if (s.pts < t0 || s.pts > highUs) continue
                val track = if (s.video) vt else at
                if (track < 0) continue
                info.set(0, s.data.size, s.pts - t0, s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                m.writeSampleData(track, ByteBuffer.wrap(s.data), info)
            }
            m.stop()
            m.release()
            m = null
            p.close()
            p = null
            markReady(uri)
            Markers.put(ctx, name,
                marks.filter { it >= t0 && it <= highUs }.map { (it - t0) / 1000L })
            cb.onSaved(name, true)
        } catch (e: Exception) {
            try { m?.release() } catch (_: Exception) {}
            try { p?.close() } catch (_: Exception) {}
            if (uri != null) {
                try { ctx.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            }
            cb.onInfo("Clip impossible : ${e.message}")
        }
    }

    // ------------------------------------------------------------------ thermique

    private fun registerThermal() {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val l = PowerManager.OnThermalStatusChangedListener { st -> adaptBitrate(st) }
            thermalListener = l
            pm.addThermalStatusListener(l)
        } catch (_: Exception) {}
    }

    private fun unregisterThermal() {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val l = thermalListener as? PowerManager.OnThermalStatusChangedListener
            if (l != null) pm.removeThermalStatusListener(l)
        } catch (_: Exception) {}
        thermalListener = null
    }

    private fun adaptBitrate(status: Int) {
        val f = when {
            status >= 3 -> 0.4f
            status == 2 -> 0.6f
            status == 1 -> 0.85f
            else -> 1f
        }
        if (f == lastThermalFactor) return
        lastThermalFactor = f
        try {
            videoCodec?.setParameters(Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, (baseBitrate * f).toInt())
            })
        } catch (_: Exception) {}
        cb.onInfo(if (f < 1f) "Téléphone chaud : qualité réduite" else "Température OK : qualité normale")
    }
}
