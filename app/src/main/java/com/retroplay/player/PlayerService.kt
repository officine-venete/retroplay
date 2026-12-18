package com.retroplay.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.ln
import kotlin.random.Random

class PlayerService : Service() {

    enum class State { STOPPED, PLAYING, PAUSED }

    /** Chi disegna lo spettro (la schermata). Uno solo alla volta. */
    interface VisSink {
        fun onFft(fft: ByteArray)
        fun onWave(wave: ByteArray)
    }

    interface Listener {
        fun onPlayerChanged()
    }

    inner class LocalBinder : Binder() {
        val service: PlayerService get() = this@PlayerService
    }

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())
    val listeners = mutableSetOf<Listener>()

    val playlist = mutableListOf<Track>()
    var current = -1
        private set
    var state = State.STOPPED
        private set
    var shuffle = false
        set(v) { field = v; savePrefs() }
    /** 0 = no, 1 = tutta la playlist, 2 = un brano */
    var repeat = 0
        set(v) { field = v; savePrefs() }
    var volume = 1f
        set(v) { field = v.coerceIn(0f, 1f); player?.setVolume(field, field); savePrefs() }

    private var player: MediaPlayer? = null
    private var prepared = false
    private var errorsInARow = 0

    var audioSessionId = 0
        private set
    private var equalizer: Equalizer? = null

    private lateinit var audioManager: AudioManager
    private lateinit var session: MediaSessionCompat
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player?.setVolume(volume * 0.3f, volume * 0.3f)
                    AudioManager.AUDIOFOCUS_GAIN -> player?.setVolume(volume, volume)
                }
            }
            .build()
    }

    /** Pausa quando si staccano le cuffie. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (state == State.PLAYING) pause()
        }
    }

    // ------------------------------------------------------------------ ciclo di vita

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioSessionId = audioManager.generateAudioSessionId()

        val p = getSharedPreferences("settings", Context.MODE_PRIVATE)
        shuffle = p.getBoolean("shuffle", false)
        repeat = p.getInt("repeat", 0)
        volume = p.getFloat("volume", 1f)

        equalizer = try {
            Equalizer(0, audioSessionId)
        } catch (_: Exception) {
            null
        }
        restoreEq()

        playlist.addAll(PlaylistStore.load(this))

        session = MediaSessionCompat(this, "RetroPlay").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onStop() = stop()
                override fun onSkipToNext() = next()
                override fun onSkipToPrevious() = previous()
                override fun onSeekTo(pos: Long) = seekTo(pos)
            })
            isActive = true
        }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Riproduzione", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        ContextCompat.registerReceiver(
            this, noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> if (state == State.PLAYING) pause() else play()
            ACTION_NEXT -> next()
            ACTION_PREV -> previous()
            ACTION_STOP -> stop()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (state != State.PLAYING) stopSelf()
    }

    override fun onDestroy() {
        try { unregisterReceiver(noisyReceiver) } catch (_: Exception) {}
        player?.release()
        player = null
        equalizer?.release()
        main.removeCallbacks(visWatchdog)
        releaseVisualizer()
        session.release()
        audioManager.abandonAudioFocusRequest(focusRequest)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ playlist

    fun addUris(uris: List<Uri>): Int {
        val tracks = uris.map { u ->
            var name = u.lastPathSegment ?: "Brano"
            var size = -1L
            try {
                contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            } catch (_: Exception) {
            }
            Track(u, cleanName(name), size)
        }
        return addTracks(tracks.sortedWith { x, y -> naturalCompare(x.name, y.name) })
    }

    /** Aggiunge tutti i brani di una cartella e delle sue sottocartelle, ordinati per nome. */
    fun addTree(tree: Uri, onDone: (Int) -> Unit) {
        Thread {
            val found = mutableListOf<Track>()
            try {
                scanDir(tree, DocumentsContract.getTreeDocumentId(tree), found, 0)
            } catch (_: Exception) {
            }
            found.sortWith { x, y -> naturalCompare(x.name, y.name) }
            main.post { onDone(addTracks(found)) }
        }.start()
    }

    private fun scanDir(tree: Uri, docId: String, out: MutableList<Track>, depth: Int) {
        if (depth > 20) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val subDirs = mutableListOf<String>()
        contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    subDirs.add(id)
                } else if (mime.startsWith("audio/") || AUDIO_EXT.containsMatchIn(name)) {
                    val size = if (c.isNull(3)) -1L else c.getLong(3)
                    out.add(Track(DocumentsContract.buildDocumentUriUsingTree(tree, id), cleanName(name), size))
                }
            }
        }
        subDirs.forEach { scanDir(tree, it, out, depth + 1) }
    }

    private fun addTracks(tracks: List<Track>): Int {
        if (tracks.isEmpty()) return 0
        val start = playlist.size
        playlist.addAll(tracks)
        PlaylistStore.save(this, playlist)
        loadDurations(tracks.filter { !it.isStream })
        notifyChanged()
        if (state == State.STOPPED && current == -1) playIndex(start)
        return tracks.size
    }

    /** Aggiunge una web radio in fondo alla playlist e la fa partire. */
    fun addStream(name: String, url: String, kbps: Int) {
        val t = Track(Uri.parse(url), name, -1, -1, kbps)
        playlist.add(t)
        PlaylistStore.save(this, playlist)
        notifyChanged()
        playIndex(playlist.size - 1)
    }

    private fun cleanName(n: String) = n.substringBeforeLast('.').replace('_', ' ')

    private fun loadDurations(tracks: List<Track>) {
        Thread {
            for (t in tracks) {
                try {
                    val r = MediaMetadataRetriever()
                    r.setDataSource(this, t.uri)
                    t.durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1
                    r.release()
                } catch (_: Exception) {
                }
            }
            main.post {
                PlaylistStore.save(this, playlist)
                notifyChanged()
            }
        }.start()
    }

    fun remove(i: Int) {
        if (i !in playlist.indices) return
        if (i == current) {
            releasePlayer()
            current = -1
            setState(State.STOPPED)
        } else if (i < current) {
            current--
        }
        playlist.removeAt(i)
        PlaylistStore.save(this, playlist)
        notifyChanged()
    }

    fun move(i: Int, dir: Int): Int {
        val j = i + dir
        if (i !in playlist.indices || j !in playlist.indices) return i
        val t = playlist[i]; playlist[i] = playlist[j]; playlist[j] = t
        if (current == i) current = j else if (current == j) current = i
        PlaylistStore.save(this, playlist)
        notifyChanged()
        return j
    }

    fun clear() {
        releasePlayer()
        playlist.clear()
        current = -1
        PlaylistStore.save(this, playlist)
        setState(State.STOPPED)
    }

    // ------------------------------------------------------------------ riproduzione

    val position: Long get() = if (prepared) (player?.currentPosition ?: 0).toLong() else 0L
    val duration: Long
        get() {
            val t = playlist.getOrNull(current)
            if (t?.isStream == true) return 0L // in diretta: nessuna durata
            return if (prepared) (player?.duration ?: 0).toLong() else t?.durationMs ?: 0L
        }

    fun playIndex(i: Int) {
        if (i !in playlist.indices) return
        releasePlayer()
        current = i
        val track = playlist[i]
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attrs)
            mp.audioSessionId = audioSessionId
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setVolume(volume, volume)
            mp.setDataSource(this, track.uri)
            mp.setOnPreparedListener {
                prepared = true
                errorsInARow = 0
                if (!track.isStream) track.durationMs = it.duration.toLong()
                startPlayback()
            }
            mp.setOnCompletionListener { onCompletion() }
            mp.setOnErrorListener { _, _, _ -> onError(); true }
            mp.prepareAsync()
        } catch (_: Exception) {
            onError()
        }
        notifyChanged()
    }

    private fun startPlayback() {
        val mp = player ?: return
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        mp.setVolume(volume, volume)
        mp.start()
        setState(State.PLAYING)
    }

    fun play() {
        when {
            playlist.isEmpty() -> return
            player != null && prepared && state != State.PLAYING -> startPlayback()
            player == null -> playIndex(if (current in playlist.indices) current else 0)
        }
    }

    fun pause() {
        if (state != State.PLAYING) return
        player?.pause()
        setState(State.PAUSED)
    }

    fun togglePause() {
        when (state) {
            State.PLAYING -> pause()
            State.PAUSED -> play()
            State.STOPPED -> play()
        }
    }

    fun stop() {
        if (playlist.getOrNull(current)?.isStream == true) {
            // una radio non si "riavvolge": si chiude e alla ripartenza si riconnette in diretta
            releasePlayer()
            setState(State.STOPPED)
            return
        }
        if (prepared) {
            player?.pause()
            player?.seekTo(0)
        }
        setState(State.STOPPED)
    }

    fun seekTo(ms: Long) {
        if (playlist.getOrNull(current)?.isStream == true) return
        if (prepared) player?.seekTo(ms.toInt())
        updateSession()
    }

    fun next() {
        val j = nextIndex(1)
        if (j >= 0) playIndex(j)
    }

    fun previous() {
        if (position > 3000 && playlist.getOrNull(current)?.isStream != true) {
            seekTo(0); return
        }
        val j = nextIndex(-1)
        if (j >= 0) playIndex(j)
    }

    private fun nextIndex(dir: Int): Int {
        if (playlist.isEmpty()) return -1
        if (shuffle && playlist.size > 1) {
            var j: Int
            do { j = Random.nextInt(playlist.size) } while (j == current)
            return j
        }
        val j = current + dir
        return when {
            j >= playlist.size -> if (repeat == 1) 0 else -1
            j < 0 -> if (repeat == 1) playlist.size - 1 else 0
            else -> j
        }
    }

    private fun onCompletion() {
        if (repeat == 2) {
            player?.seekTo(0); player?.start(); return
        }
        val j = nextIndex(1)
        if (j >= 0) playIndex(j) else {
            player?.seekTo(0)
            setState(State.STOPPED)
        }
    }

    private fun onError() {
        releasePlayer()
        errorsInARow++
        if (errorsInARow < playlist.size) {
            val j = nextIndex(1)
            if (j >= 0) { playIndex(j); return }
        }
        errorsInARow = 0
        setState(State.STOPPED)
    }

    private fun releasePlayer() {
        prepared = false
        player?.setOnCompletionListener(null)
        player?.setOnErrorListener(null)
        try { player?.release() } catch (_: Exception) {}
        player = null
    }

    private fun setState(s: State) {
        state = s
        if (s != State.PLAYING) audioManager.abandonAudioFocusRequest(focusRequest)
        updateSession()
        updateNotification()
        notifyChanged()
    }

    private fun notifyChanged() = listeners.toList().forEach { it.onPlayerChanged() }

    private fun savePrefs() {
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putBoolean("shuffle", shuffle)
            .putInt("repeat", repeat)
            .putFloat("volume", volume)
            .apply()
    }

    // ------------------------------------------------------------------ spettro
    // Un solo Visualizer, tenuto dal servizio: sopravvive ai cambi di interfaccia
    // della schermata ed è ricreato se smette di mandare dati.

    private var visualizer: Visualizer? = null
    private var visSink: VisSink? = null
    private var lastVisData = 0L

    private val visWatchdog = object : Runnable {
        override fun run() {
            if (visSink == null) return
            if (state == State.PLAYING && SystemClock.uptimeMillis() - lastVisData > 2000) {
                releaseVisualizer()
                createVisualizer()
            }
            main.postDelayed(this, 1500)
        }
    }

    fun attachVisualizer(sink: VisSink): Boolean {
        visSink = sink
        if (visualizer == null) createVisualizer()
        try { visualizer?.setEnabled(true) } catch (_: Exception) {}
        lastVisData = SystemClock.uptimeMillis()
        main.removeCallbacks(visWatchdog)
        main.postDelayed(visWatchdog, 1500)
        return visualizer != null
    }

    fun detachVisualizer(sink: VisSink) {
        if (visSink !== sink) return // un'altra schermata ha già preso il posto
        visSink = null
        main.removeCallbacks(visWatchdog)
        try { visualizer?.setEnabled(false) } catch (_: Exception) {}
    }

    private fun createVisualizer() {
        visualizer = try {
            Visualizer(audioSessionId).apply {
                setCaptureSize(Visualizer.getCaptureSizeRange()[1].coerceAtMost(512))
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, rate: Int) {
                        if (w != null && state == State.PLAYING) visSink?.onWave(w)
                    }
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) {
                        if (fft == null) return
                        lastVisData = SystemClock.uptimeMillis()
                        if (state == State.PLAYING) visSink?.onFft(fft)
                    }
                }, Visualizer.getMaxCaptureRate() / 2, true, true)
                if (visSink != null) setEnabled(true)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun releaseVisualizer() {
        try {
            visualizer?.setEnabled(false)
            visualizer?.release()
        } catch (_: Exception) {
        }
        visualizer = null
    }

    // ------------------------------------------------------------------ equalizzatore

    val hasEq: Boolean get() = equalizer != null
    val eqBandCount: Int get() = equalizer?.numberOfBands?.toInt() ?: 0
    val eqRange: IntArray
        get() = equalizer?.bandLevelRange?.let { intArrayOf(it[0].toInt(), it[1].toInt()) } ?: intArrayOf(-1500, 1500)
    val eqEnabled: Boolean get() = try { equalizer?.getEnabled() == true } catch (_: Exception) { false }

    fun eqFreqHz(i: Int): Int = (equalizer?.getCenterFreq(i.toShort()) ?: 0) / 1000
    fun eqLevel(i: Int): Int = try { equalizer?.getBandLevel(i.toShort())?.toInt() ?: 0 } catch (_: Exception) { 0 }

    fun setEqLevel(i: Int, millibel: Int) {
        val r = eqRange
        try { equalizer?.setBandLevel(i.toShort(), millibel.coerceIn(r[0], r[1]).toShort()) } catch (_: Exception) {}
    }

    fun setEqEnabled(on: Boolean) {
        try { equalizer?.setEnabled(on) } catch (_: Exception) {}
        saveEq()
    }

    /** Preset semplici definiti su 60/250/1k/4k/12k Hz e adattati alle bande del telefono. */
    fun applyPreset(db: IntArray) {
        val ref = intArrayOf(60, 250, 1000, 4000, 12000)
        for (i in 0 until eqBandCount) {
            val f = eqFreqHz(i).coerceAtLeast(20)
            val k = ref.indices.minBy { abs(ln(f.toDouble()) - ln(ref[it].toDouble())) }
            setEqLevel(i, db[k] * 100)
        }
        setEqEnabled(true)
    }

    fun resetEq() {
        for (i in 0 until eqBandCount) setEqLevel(i, 0)
        saveEq()
    }

    fun saveEq() {
        val levels = (0 until eqBandCount).joinToString(",") { eqLevel(it).toString() }
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putBoolean("eq_on", eqEnabled)
            .putString("eq_levels", levels)
            .apply()
    }

    private fun restoreEq() {
        val p = getSharedPreferences("settings", Context.MODE_PRIVATE)
        p.getString("eq_levels", null)?.split(",")?.forEachIndexed { i, s ->
            if (i < eqBandCount) s.toIntOrNull()?.let { setEqLevel(i, it) }
        }
        try { equalizer?.setEnabled(p.getBoolean("eq_on", false)) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ sessione e notifica

    private fun updateSession() {
        val st = when (state) {
            State.PLAYING -> PlaybackStateCompat.STATE_PLAYING
            State.PAUSED -> PlaybackStateCompat.STATE_PAUSED
            State.STOPPED -> PlaybackStateCompat.STATE_STOPPED
        }
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_SEEK_TO
                )
                .setState(st, position, if (state == State.PLAYING) 1f else 0f)
                .build()
        )
        playlist.getOrNull(current)?.let {
            session.setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, it.name)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "RetroPlay")
                    .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
                    .build()
            )
        }
    }

    private fun actionIntent(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code, Intent(this, PlayerService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun buildNotification(): Notification {
        val t = playlist.getOrNull(current)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val playing = state == State.PLAYING
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(t?.name ?: "RetroPlay")
            .setContentText(if (playing) "In riproduzione" else "In pausa")
            .setContentIntent(open)
            .setDeleteIntent(actionIntent(ACTION_STOP, 4))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .addAction(R.drawable.ic_prev, "Precedente", actionIntent(ACTION_PREV, 1))
            .addAction(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                if (playing) "Pausa" else "Play",
                actionIntent(ACTION_TOGGLE, 2)
            )
            .addAction(R.drawable.ic_next, "Successivo", actionIntent(ACTION_NEXT, 3))
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        when {
            state == State.PLAYING -> try {
                ServiceCompat.startForeground(
                    this, NOTIF_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } catch (_: Exception) {
                nm.notify(NOTIF_ID, buildNotification())
            }
            state == State.PAUSED -> {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
                nm.notify(NOTIF_ID, buildNotification())
            }
            else -> {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                nm.cancel(NOTIF_ID)
            }
        }
    }

    companion object {
        const val CHANNEL = "playback"
        private val AUDIO_EXT = Regex("\\.(mp3|m4a|aac|ogg|oga|opus|flac|wav)$", RegexOption.IGNORE_CASE)

        /** Confronto "naturale": 2 viene prima di 10, maiuscole e minuscole uguali. */
        fun naturalCompare(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                val ca = a[i]
                val cb = b[j]
                if (ca.isDigit() && cb.isDigit()) {
                    var ei = i; while (ei < a.length && a[ei].isDigit()) ei++
                    var ej = j; while (ej < b.length && b[ej].isDigit()) ej++
                    val na = a.substring(i, ei).trimStart('0')
                    val nb = b.substring(j, ej).trimStart('0')
                    if (na.length != nb.length) return na.length - nb.length
                    val cmp = na.compareTo(nb)
                    if (cmp != 0) return cmp
                    i = ei; j = ej
                } else {
                    val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                    if (cmp != 0) return cmp
                    i++; j++
                }
            }
            return (a.length - i) - (b.length - j)
        }
        const val NOTIF_ID = 1
        const val ACTION_TOGGLE = "com.retroplay.player.TOGGLE"
        const val ACTION_NEXT = "com.retroplay.player.NEXT"
        const val ACTION_PREV = "com.retroplay.player.PREV"
        const val ACTION_STOP = "com.retroplay.player.STOP"
    }
}
