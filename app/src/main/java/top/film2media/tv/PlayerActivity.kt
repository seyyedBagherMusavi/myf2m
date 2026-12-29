package top.film2media.tv

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var historyStore: WatchHistoryStore
    private var streamUrl: String = ""
    private var streamTitle: String = ""
    private var streamPoster: String = ""
    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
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

        setContentView(container)

        val sessionStore = SessionStore(this)
        val headers = mutableMapOf(
            "User-Agent" to SessionStore.DESKTOP_UA,
            "Referer" to "${SessionStore(this).baseUrl}/"
        )
        if (sessionStore.hasSession()) {
            headers["Cookie"] = sessionStore.sessionCookie
        }

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(SessionStore.DESKTOP_UA)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .also { exo ->
                playerView.player = exo
                exo.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        android.util.Log.e("F2M_PLAYER", "Playback error: ${error.errorCodeName} ${error.message}", error)
                        Toast.makeText(
                            this@PlayerActivity,
                            "خطای پخش: ${error.errorCodeName}",
                            Toast.LENGTH_LONG
                        ).show()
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
    }
}
