package top.film2media.tv

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var statusOverlay: TextView
    private lateinit var historyStore: WatchHistoryStore
    private var streamUrl: String = ""
    private var streamTitle: String = ""
    private var streamPoster: String = ""
    private var fallbackUrls: List<String> = emptyList()
    private var fallbackIndex: Int = 0
    private var retryCount: Int = 0
    private var lastPositionMs: Long = 0L
    private val maxRetries = 2
    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var retryRunnable: Runnable? = null
    private var slowNetRunnable: Runnable? = null
    private val saveRunnable = object : Runnable {
        override fun run() {
            player?.let { exo ->
                if (exo.currentPosition > 5000L) {
                    historyStore.saveProgress(streamUrl, streamTitle, streamPoster, exo.currentPosition, exo.duration)
                }
            }
            saveHandler.postDelayed(this, 5000L)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        historyStore = WatchHistoryStore(this)
        streamUrl = intent.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        streamTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        streamPoster = intent.getStringExtra(EXTRA_POSTER).orEmpty()
        fallbackUrls = intent.getStringArrayListExtra(EXTRA_FALLBACK_URLS).orEmpty()
            .filter { it.isNotBlank() && it != streamUrl }
        val startPosMs = intent.getLongExtra(EXTRA_START_POS_MS, 0L)
        if (streamUrl.isBlank()) {
            Toast.makeText(this, "لینک پخش معتبر نیست", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        playerView = PlayerView(this)
        container.addView(
            playerView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val backBtn = Button(this).apply {
            text = "بازگشت"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#AA0C0E13"))
            setPadding(24, 12, 24, 12)
            isFocusable = false
            setOnClickListener { finish() }
        }
        container.addView(
            backBtn,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                setMargins(24, 24, 24, 24)
            }
        )

        statusOverlay = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#AA0C0E13"))
            setPadding(20, 10, 20, 10)
            textSize = 12f
            visibility = android.view.View.GONE
        }
        container.addView(
            statusOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                setMargins(24, 24, 24, 24)
            }
        )

        setContentView(container)

        val sessionStore = SessionStore(this)
        val baseUrl = sessionStore.baseUrl
        val referer = "$baseUrl/"
        val host = try { Uri.parse(streamUrl).host ?: streamUrl } catch (_: Exception) { streamUrl }
        android.util.Log.i("F2M_PLAYER", "Starting playback | url=$streamUrl | referer=$referer | hasSession=${sessionStore.hasSession()}")

        val headers = mutableMapOf(
            "User-Agent" to SessionStore.DESKTOP_UA,
            "Referer" to referer
        )
        if (sessionStore.hasSession()) {
            headers["Cookie"] = sessionStore.sessionCookie
        }

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(SessionStore.DESKTOP_UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                60_000,  // minBufferMs: start refilling while 60s is still buffered
                120_000, // maxBufferMs: buffer up to 2 minutes ahead
                2_500,   // bufferForPlaybackMs: start playing after 2.5s buffered
                6_000    // bufferForPlaybackAfterRebufferMs: wait for 6s before resuming
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        lastPositionMs = startPosMs
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .build()
            .also { exo ->
                playerView.player = exo
                exo.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> {
                                statusOverlay.text = "در حال بارگذاری از $host ..."
                                statusOverlay.visibility = android.view.View.VISIBLE
                                slowNetRunnable?.let { saveHandler.removeCallbacks(it) }
                                if (fallbackIndex < fallbackUrls.size) {
                                    val r = Runnable {
                                        switchToLowerQuality("سرعت نت کافی نیست")
                                    }
                                    slowNetRunnable = r
                                    saveHandler.postDelayed(r, 25_000L)
                                }
                            }
                            Player.STATE_READY -> {
                                retryCount = 0
                                slowNetRunnable?.let { saveHandler.removeCallbacks(it) }
                                statusOverlay.visibility = android.view.View.GONE
                            }
                            Player.STATE_ENDED -> {
                                slowNetRunnable?.let { saveHandler.removeCallbacks(it) }
                                statusOverlay.visibility = android.view.View.GONE
                            }
                            else -> Unit
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        slowNetRunnable?.let { saveHandler.removeCallbacks(it) }
                        if (exo.currentPosition > 1000L) {
                            lastPositionMs = exo.currentPosition
                        }
                        android.util.Log.e(
                            "F2M_PLAYER",
                            "Playback error (${retryCount}/$maxRetries): ${error.errorCodeName} | host=$host | referer=$referer | ${error.message}",
                            error
                        )
                        val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                        if (!isDecoderError && retryCount < maxRetries) {
                            retryCount++
                            val delayMs = if (retryCount == 1) 1500L else 3000L
                            statusOverlay.text = "خطای شبکه (${error.errorCodeName}) — تلاش مجدد $retryCount/$maxRetries ..."
                            statusOverlay.visibility = android.view.View.VISIBLE
                            val r = Runnable {
                                player?.let { p ->
                                    p.setMediaItem(ExoMediaItem.fromUri(Uri.parse(streamUrl)))
                                    if (lastPositionMs > 0L) p.seekTo(lastPositionMs)
                                    p.prepare()
                                    p.playWhenReady = true
                                }
                            }
                            retryRunnable?.let { saveHandler.removeCallbacks(it) }
                            retryRunnable = r
                            saveHandler.postDelayed(r, delayMs)
                        } else if (fallbackIndex < fallbackUrls.size) {
                            switchToLowerQuality(error.errorCodeName)
                        } else {
                            statusOverlay.text = "خطای پخش: ${error.errorCodeName}"
                            statusOverlay.visibility = android.view.View.VISIBLE
                            Toast.makeText(
                                this@PlayerActivity,
                                "خطای پخش: ${error.errorCodeName}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                })
                exo.setMediaItem(ExoMediaItem.fromUri(Uri.parse(streamUrl)))
                if (startPosMs > 0L) {
                    exo.seekTo(startPosMs)
                }
                exo.prepare()
                exo.playWhenReady = true
            }
        saveHandler.postDelayed(saveRunnable, 5000L)
    }

    private fun switchToLowerQuality(reason: String) {
        if (fallbackIndex >= fallbackUrls.size) return
        val nextUrl = fallbackUrls[fallbackIndex++]
        val exo = player ?: return
        if (exo.currentPosition > 1000L) {
            lastPositionMs = exo.currentPosition
        }
        streamUrl = nextUrl
        retryCount = 0
        val qLabel = Regex("""(2160p|1080p|720p|480p|360p|4k)""", RegexOption.IGNORE_CASE)
            .find(nextUrl)?.value?.uppercase() ?: "کیفیت پایین‌تر"
        android.util.Log.i("F2M_PLAYER", "Auto quality switch ($reason) -> $qLabel | $nextUrl")
        statusOverlay.text = "$reason — کاهش خودکار کیفیت به $qLabel ..."
        statusOverlay.visibility = android.view.View.VISIBLE
        exo.setMediaItem(ExoMediaItem.fromUri(Uri.parse(nextUrl)))
        if (lastPositionMs > 0L) exo.seekTo(lastPositionMs)
        exo.prepare()
        exo.playWhenReady = true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        ) {
            player?.let { exo ->
                if (exo.isPlaying) exo.pause() else exo.play()
                playerView.showController()
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        player?.let { exo ->
            if (exo.currentPosition > 1000L) {
                historyStore.saveProgress(streamUrl, streamTitle, streamPoster, exo.currentPosition, exo.duration)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        saveHandler.removeCallbacks(saveRunnable)
        retryRunnable?.let { saveHandler.removeCallbacks(it) }
        retryRunnable = null
        slowNetRunnable?.let { saveHandler.removeCallbacks(it) }
        slowNetRunnable = null
        player?.let { exo ->
            if (exo.currentPosition > 1000L) {
                historyStore.saveProgress(streamUrl, streamTitle, streamPoster, exo.currentPosition, exo.duration)
            }
        }
        player?.release()
        player = null
    }

    companion object {
        const val EXTRA_URL = "stream_url"
        const val EXTRA_TITLE = "stream_title"
        const val EXTRA_POSTER = "stream_poster"
        const val EXTRA_START_POS_MS = "start_pos_ms"
        const val EXTRA_FALLBACK_URLS = "fallback_urls"
    }
}
