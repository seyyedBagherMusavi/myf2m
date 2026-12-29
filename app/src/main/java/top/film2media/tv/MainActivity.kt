package top.film2media.tv

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var sessionStore: SessionStore
    private lateinit var apiClient: F2MApiClient

    private lateinit var hubContainer: ScrollView
    private lateinit var listContainer: LinearLayout
    private lateinit var latestAdapter: MediaAdapter
    private lateinit var gridAdapter: MediaAdapter
    private lateinit var listTitle: TextView
    private lateinit var listProgress: ProgressBar
    private lateinit var searchInput: EditText
    private lateinit var loginTile: TextView
    private lateinit var bgImage: ImageView
    private lateinit var latestRecycler: RecyclerView

    private var inSectionView = false
    private var bannerCount = 0
    private var bannerIndex = 0
    private val autoScrollHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val autoScrollRunnable = object : Runnable {
        override fun run() {
            val focused = currentFocus
            val userInBanners = focused != null && latestRecycler.hasFocus()
            if (!inSectionView && bannerCount > 1 && !userInBanners && latestRecycler.scrollState == RecyclerView.SCROLL_STATE_IDLE) {
                bannerIndex = (bannerIndex + 1) % bannerCount
                val url = latestAdapter.getItemAt(bannerIndex)?.posterUrl
                if (!url.isNullOrBlank()) updateBackground(url)
            }
            autoScrollHandler.postDelayed(this, 4500)
        }
    }
    private var currentPage = 1
    private var currentSectionTitle = ""
    private var currentFetcher: ((Int) -> List<MediaItem>)? = null
    private lateinit var prevPageBtn: Button
    private lateinit var nextPageBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sessionStore = SessionStore(this)
        apiClient = F2MApiClient(sessionStore)

        val outerFrame = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0C0E13"))
        }
        bgImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.22f
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#AA0C0E13"))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        outerFrame.addView(bgImage, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT
        ))
        outerFrame.addView(root, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // --- HOME HUB VIEW ---
        hubContainer = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
        }
        val hubContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 32)
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 16)
        }
        val appTitle = TextView(this).apply {
            text = "فیلم تو مدیا TV"
            textSize = 26f
            setTextColor(Color.WHITE)
        }
        searchInput = EditText(this).apply {
            hint = "جستجوی فیلم یا سریال..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#9CA3AF"))
            setSingleLine(true)
            setBackgroundColor(Color.parseColor("#1A202C"))
            setPadding(20, 12, 20, 12)
        }
        val searchBtn = Button(this).apply {
            text = "جستجو"
            setOnClickListener {
                val q = searchInput.text.toString().trim()
                val encoded = java.net.URLEncoder.encode(q, "UTF-8")
                openSection("جستجو: $q") { page ->
                    apiClient.fetchPageItems(
                        "${sessionStore.baseUrl}/?s=$encoded&genre%5B%5D=0&sortby=newest&madeby%5B%5D=0&min_year=1800&paged=$page"
                    )
                }
            }
        }
        header.addView(appTitle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = 24 })
        header.addView(searchInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = 12
        })
        header.addView(searchBtn)
        hubContent.addView(header)

        // Rolling horizontal row: Latest
        val latestHeading = TextView(this).apply {
            text = "جدیدترین‌ها"
            textSize = 18f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 4, 0, 10)
        }
        latestAdapter = MediaAdapter(
            isHorizontal = true,
            onFocus = { item -> if (item.posterUrl.isNotBlank()) updateBackground(item.posterUrl) }
        ) { item -> showItemDialog(item) }
        latestRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = latestAdapter
            clipChildren = false
            clipToPadding = false
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        hubContent.addView(latestHeading)
        hubContent.addView(latestRecycler, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(275)
        ))

        // Hub Grid Tiles
        val tilesHeading = TextView(this).apply {
            text = "بخش‌ها"
            textSize = 18f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 22, 0, 12)
        }
        hubContent.addView(tilesHeading)

        fun makeRow(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 14)
        }

        fun makeTile(label: String, subtitle: String, colorHex: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = "$label\n$subtitle"
                textSize = 18f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(24, 34, 24, 34)
                isFocusable = true
                isClickable = true
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(colorHex))
                    cornerRadius = 18f
                }
                setOnFocusChangeListener { v, hasFocus ->
                    val bg = v.background as? GradientDrawable
                    bg?.setStroke(if (hasFocus) 5 else 0, Color.parseColor("#38BDF8"))
                    v.scaleX = if (hasFocus) 1.03f else 1f
                    v.scaleY = if (hasFocus) 1.03f else 1f
                }
                setOnClickListener { onClick() }
            }
        }

        val row1 = makeRow()
        val tContinue = makeTile("▶️ در حال تماشا", "ادامه پخش", "#7C2D12") {
            openSection("در حال تماشا") { _ ->
                WatchHistoryStore(this@MainActivity).getAll().map { entry ->
                    val cleanTitle = entry.title.substringBefore(" • ").trim()
                    val matched = try {
                        if (cleanTitle.isNotBlank()) {
                            apiClient.search(query = cleanTitle, limit = 1).firstOrNull()
                        } else null
                    } catch (_: Exception) {
                        null
                    }
                    MediaItem(
                        postId = matched?.postId ?: entry.url.hashCode(),
                        titleFa = entry.title,
                        titleEn = matched?.titleEn ?: entry.title,
                        type = "continue",
                        year = matched?.year ?: 0,
                        rating = matched?.rating ?: 0.0,
                        metaLabel = entry.formatProgress(),
                        posterUrl = matched?.posterUrl?.takeIf { it.isNotBlank() } ?: entry.posterUrl,
                        pagePath = entry.url,
                        isDubbed = matched?.isDubbed ?: false,
                        isMembersOnly = matched?.isMembersOnly ?: false
                    )
                }
            }
        }
        val tWatchlist = makeTile("⭐ لیست تماشا", "پروفایل کاربری", "#1E293B") {
            openSection("لیست تماشا") { page ->
                apiClient.fetchPageItems("${sessionStore.baseUrl}/profile/watchlist/page/$page/")
            }
        }
        val tMovies = makeTile("🎬 فیلم‌ها", "جدیدترین فیلم‌های سایت", "#172554") {
            openSection("فیلم‌ها") { page ->
                apiClient.fetchPageItems("${sessionStore.baseUrl}/movies/page/$page/")
            }
        }
        val tSeries = makeTile("📺 سریال‌ها", "جدیدترین سریال‌های سایت", "#312E81") {
            openSection("سریال‌ها") { page ->
                apiClient.fetchPageItems("${sessionStore.baseUrl}/series/page/$page/")
            }
        }
        row1.addView(tContinue, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        row1.addView(tWatchlist, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        row1.addView(tMovies, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        row1.addView(tSeries, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        hubContent.addView(row1)

        val row2 = makeRow()
        val tFavMovies = makeTile("🔥 منتخب فیلم‌های من", "دوبله • IMDb +7", "#064E3B") {
            openSection("منتخب فیلم‌های من") { page ->
                apiClient.fetchPageItems("${sessionStore.baseUrl}/movies/page/$page/")
                    .filter { it.isDubbed && it.rating >= 7.0 }
            }
        }
        val tFavSeries = makeTile("💎 منتخب سریال‌های من", "دوبله • IMDb +7 • بدون کره‌ای", "#134E4A") {
            openSection("منتخب سریال‌های من") { page ->
                apiClient.fetchPageItems("${sessionStore.baseUrl}/series/page/$page/")
                    .filter { it.isDubbed && it.rating >= 7.0 && !it.isKorean }
            }
        }
        loginTile = makeTile("🔐 ورود / سشن", "", "#3F3F46") {
            startActivity(Intent(this@MainActivity, LoginActivity::class.java))
        }
        val tSettings = makeTile("⚙️ تنظیمات", "آدرس • نام کاربری • رمز عبور", "#334155") {
            showSettingsDialog()
        }
        row2.addView(tFavMovies, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        row2.addView(tFavSeries, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        row2.addView(loginTile, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 14 })
        row2.addView(tSettings, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        hubContent.addView(row2)

        hubContainer.addView(hubContent)

        // --- SECTION GRID VIEW ---
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(28, 20, 28, 16)
        }
        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 12)
        }
        val backBtn = Button(this).apply {
            text = "بازگشت"
            setOnClickListener { showHub() }
        }
        prevPageBtn = Button(this).apply {
            text = "صفحه قبل"
            setOnClickListener {
                if (currentPage > 1) {
                    currentPage--
                    loadCurrentSectionPage()
                }
            }
        }
        nextPageBtn = Button(this).apply {
            text = "صفحه بعد"
            setOnClickListener {
                currentPage++
                loadCurrentSectionPage()
            }
        }
        listTitle = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(16, 0, 16, 0)
        }
        listProgress = ProgressBar(this).apply { visibility = View.GONE }
        listHeader.addView(backBtn)
        listHeader.addView(listTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        listHeader.addView(listProgress)
        listHeader.addView(prevPageBtn)
        listHeader.addView(nextPageBtn)

        gridAdapter = MediaAdapter(isHorizontal = false) { item -> showItemDialog(item) }
        val gridRecycler = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 4)
            adapter = gridAdapter
            clipChildren = false
            clipToPadding = false
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }

        listContainer.addView(listHeader)
        listContainer.addView(gridRecycler, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(hubContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        root.addView(listContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))

        setContentView(outerFrame)
        updateLoginTile()
        loadLatestRow()
    }

    override fun onResume() {
        super.onResume()
        updateLoginTile()
        autoScrollHandler.removeCallbacks(autoScrollRunnable)
        autoScrollHandler.postDelayed(autoScrollRunnable, 4500)
    }

    override fun onPause() {
        super.onPause()
        autoScrollHandler.removeCallbacks(autoScrollRunnable)
    }

    private fun updateBackground(url: String) {
        bgImage.load(url) {
            crossfade(600)
            addHeader("User-Agent", SessionStore.DESKTOP_UA)
            addHeader("Referer", "${SessionStore(this@MainActivity).baseUrl}/")
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) && inSectionView) {
            showHub()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun updateLoginTile() {
        loginTile.text = if (sessionStore.hasSession()) {
            "سشن فعال ✓\nمدیریت حساب و کوکی"
        } else {
            "ورود / کپچا\nذخیره سشن"
        }
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val urlInput = EditText(this).apply {
            hint = "آدرس صفحه ورود (مثال: https://www.myf2m.org/profile/)"
            setText(sessionStore.loginUrl)
            setSingleLine(true)
        }
        val userInput = EditText(this).apply {
            hint = "نام کاربری"
            setText(sessionStore.username)
            setSingleLine(true)
        }
        val passInput = EditText(this).apply {
            hint = "رمز عبور"
            setText(sessionStore.password)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(TextView(this).apply { text = "آدرس صفحه ورود:" })
        layout.addView(urlInput)
        layout.addView(TextView(this).apply { text = "نام کاربری:"; setPadding(0, dp(8), 0, 0) })
        layout.addView(userInput)
        layout.addView(TextView(this).apply { text = "رمز عبور:"; setPadding(0, dp(8), 0, 0) })
        layout.addView(passInput)

        AlertDialog.Builder(this)
            .setTitle("تنظیمات")
            .setView(layout)
            .setPositiveButton("ذخیره") { _, _ ->
                val url = urlInput.text.toString().trim()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    sessionStore.loginUrl = url
                }
                sessionStore.username = userInput.text.toString().trim()
                sessionStore.password = passInput.text.toString()
                Toast.makeText(this, "تنظیمات ذخیره شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showHub() {
        inSectionView = false
        listContainer.visibility = View.GONE
        hubContainer.visibility = View.VISIBLE
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun loadLatestRow() {
        lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) {
                    apiClient.fetchHomeBanners()
                }
                latestAdapter.submitList(items)
                bannerCount = items.size
                bannerIndex = 0
                items.firstOrNull()?.posterUrl?.takeIf { it.isNotBlank() }?.let { updateBackground(it) }
            } catch (_: Exception) {
            }
        }
    }

    private fun openSection(title: String, fetcher: (Int) -> List<MediaItem>) {
        inSectionView = true
        currentSectionTitle = title
        currentPage = 1
        currentFetcher = fetcher
        hubContainer.visibility = View.GONE
        listContainer.visibility = View.VISIBLE
        loadCurrentSectionPage()
    }

    private fun loadCurrentSectionPage() {
        val fetcher = currentFetcher ?: return
        val page = currentPage
        val title = currentSectionTitle
        prevPageBtn.isEnabled = page > 1
        listTitle.text = "$title — صفحه $page — در حال بارگذاری..."
        listProgress.visibility = View.VISIBLE
        gridAdapter.submitList(emptyList())

        lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { fetcher(page) }
                gridAdapter.submitList(items)
                listTitle.text = "$title — صفحه $page (${items.size} مورد)"
            } catch (e: Exception) {
                listTitle.text = "$title — خطا: ${e.message}"
                Toast.makeText(this@MainActivity, "خطا: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                listProgress.visibility = View.GONE
            }
        }
    }

    private fun showItemDialog(item: MediaItem) {
        if (item.type == "continue") {
            val entry = WatchHistoryStore(this).getAll().firstOrNull { it.url == item.pagePath }
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_URL, item.pagePath)
                    .putExtra(PlayerActivity.EXTRA_TITLE, item.titleFa)
                    .putExtra(PlayerActivity.EXTRA_POSTER, item.posterUrl)
                    .putExtra(PlayerActivity.EXTRA_START_POS_MS, entry?.positionMs ?: 0L)
            )
            return
        }
        val loadingDialog = AlertDialog.Builder(this)
            .setTitle(item.titleFa)
            .setMessage("در حال دریافت لینک‌های پخش با سشن فعال...")
            .setCancelable(false)
            .show()

        lifecycleScope.launch {
            val links = try {
                withContext(Dispatchers.IO) {
                    apiClient.fetchMediaLinks(item.pagePath)
                }
            } catch (_: Exception) {
                emptyList()
            } finally {
                loadingDialog.dismiss()
            }

            if (links.isNotEmpty()) {
                if (item.type == "series") {
                    showSeasonPicker(item.titleFa, item.posterUrl, links)
                } else {
                    showLinkPicker(item.titleFa, item.posterUrl, links)
                }
            } else {
                val urlInput = EditText(this@MainActivity).apply {
                    hint = "لینک مستقیم پخش (mp4/mkv/m3u8)"
                    setSingleLine(true)
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(item.titleFa)
                    .setMessage("لینک مستقیمی از صفحه پیدا نشد (ممکن است نیاز به تمدید سشن باشد). می‌توانید لینک را دستی وارد کنید:")
                    .setView(urlInput)
                    .setPositiveButton("پخش با ExoPlayer") { _, _ ->
                        val streamUrl = urlInput.text.toString().trim()
                        if (streamUrl.startsWith("http://") || streamUrl.startsWith("https://")) {
                            startActivity(
                                Intent(this@MainActivity, PlayerActivity::class.java)
                                    .putExtra(PlayerActivity.EXTRA_URL, streamUrl)
                            )
                        }
                    }
                    .setNeutralButton("ورود / سشن") { _, _ ->
                        startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                    }
                    .setNegativeButton("بستن", null)
                    .show()
            }
        }
    }

    private fun showContinueWatching() {
        val entries = WatchHistoryStore(this).getAll()
        if (entries.isEmpty()) {
            Toast.makeText(this, "هنوز موردی در حال تماشا ندارید", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = entries.map { "${it.title}\n${it.formatProgress()}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("در حال تماشا (${entries.size})")
            .setItems(labels) { _, which ->
                val chosen = entries[which]
                startActivity(
                    Intent(this, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_URL, chosen.url)
                        .putExtra(PlayerActivity.EXTRA_TITLE, chosen.title)
                        .putExtra(PlayerActivity.EXTRA_POSTER, chosen.posterUrl)
                        .putExtra(PlayerActivity.EXTRA_START_POS_MS, chosen.positionMs)
                )
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showLinkPicker(title: String, posterUrl: String, links: List<StreamLink>) {
        val trailer = links.firstOrNull { it.isTrailer }
        val streamLinks = links.filterNot { it.isTrailer }
        val displayLinks = if (streamLinks.isNotEmpty()) streamLinks else links
        val labels = displayLinks.map { it.label }.toTypedArray()

        val builder = AlertDialog.Builder(this@MainActivity)
            .setTitle("$title (${displayLinks.size} لینک پخش)")
            .setItems(labels) { _, which ->
                val chosen = displayLinks[which]
                val fallbacks = if (chosen.isTrailer) {
                    arrayListOf()
                } else {
                    val chosenQ = parseQualityScore(chosen.label, chosen.url)
                    ArrayList(
                        displayLinks
                            .filter { !it.isTrailer && it.url != chosen.url }
                            .map { it to parseQualityScore(it.label, it.url) }
                            .filter { (_, q) -> q > 0 && (chosenQ == 0 || q < chosenQ) }
                            .sortedByDescending { it.second }
                            .map { it.first.url }
                            .distinct()
                    )
                }
                startActivity(
                    Intent(this@MainActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_URL, chosen.url)
                        .putExtra(PlayerActivity.EXTRA_TITLE, if (chosen.isTrailer) "$title — تریلر" else title)
                        .putExtra(PlayerActivity.EXTRA_POSTER, posterUrl)
                        .putStringArrayListExtra(PlayerActivity.EXTRA_FALLBACK_URLS, fallbacks)
                )
            }
            .setNegativeButton("بستن", null)

        if (trailer != null && streamLinks.isNotEmpty()) {
            builder.setNeutralButton("🎬 پخش تریلر") { _, _ ->
                startActivity(
                    Intent(this@MainActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_URL, trailer.url)
                        .putExtra(PlayerActivity.EXTRA_TITLE, "$title — تریلر")
                        .putExtra(PlayerActivity.EXTRA_POSTER, posterUrl)
                )
            }
        }
        builder.show()
    }

    private fun parseQualityScore(label: String, url: String): Int {
        val text = "$label $url".lowercase()
        return when {
            text.contains("2160p") || text.contains("4k") -> 2160
            text.contains("1080p") -> 1080
            text.contains("720p") -> 720
            text.contains("480p") -> 480
            text.contains("360p") -> 360
            else -> 0
        }
    }

    private fun showSeasonPicker(seriesTitle: String, posterUrl: String, links: List<StreamLink>) {
        val trailer = links.firstOrNull { it.isTrailer }
        val episodeLinks = links.filterNot { it.isTrailer }
        if (episodeLinks.isEmpty()) {
            showLinkPicker(seriesTitle, posterUrl, links)
            return
        }

        val seRegex = Regex("""[Ss](\d{1,2})[Ee](\d{1,3})""")
        val sRegex = Regex("""[Ss](\d{1,2})(?![A-Za-z0-9])|فصل\s*(\d{1,2})""")

        val bySeason = linkedMapOf<String, MutableList<Pair<String, StreamLink>>>()
        for (link in episodeLinks) {
            val source = "${link.url} ${link.label}"
            val seMatch = seRegex.find(source)
            val seasonKey: String
            val episodeKey: String
            if (seMatch != null) {
                val s = seMatch.groupValues[1].toIntOrNull() ?: 0
                val e = seMatch.groupValues[2].toIntOrNull() ?: 0
                seasonKey = "فصل $s"
                episodeKey = "قسمت $e"
            } else {
                val sMatch = sRegex.find(source)
                val s = (sMatch?.groupValues?.get(1)?.ifBlank { sMatch.groupValues[2] })?.toIntOrNull()
                seasonKey = if (s != null) "فصل $s" else "سایر"
                episodeKey = "لینک‌ها"
            }
            bySeason.getOrPut(seasonKey) { mutableListOf() }.add(episodeKey to link)
        }

        if (bySeason.size == 1 && bySeason.keys.first() == "سایر") {
            showLinkPicker(seriesTitle, posterUrl, links)
            return
        }

        val seasons = bySeason.keys.toList()
        val builder = AlertDialog.Builder(this@MainActivity)
            .setTitle("$seriesTitle — انتخاب فصل")
            .setItems(seasons.toTypedArray()) { _, sIdx ->
                val seasonName = seasons[sIdx]
                val pairs = bySeason[seasonName].orEmpty()
                val byEpisode = linkedMapOf<String, MutableList<StreamLink>>()
                for ((ep, link) in pairs) {
                    byEpisode.getOrPut(ep) { mutableListOf() }.add(link)
                }
                if (byEpisode.size == 1 && byEpisode.keys.first() == "لینک‌ها") {
                    showLinkPicker("$seriesTitle • $seasonName", posterUrl, byEpisode.values.first())
                } else {
                    val episodes = byEpisode.keys.toList()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("$seriesTitle • $seasonName — انتخاب قسمت")
                        .setItems(episodes.toTypedArray()) { _, eIdx ->
                            val epName = episodes[eIdx]
                            showLinkPicker("$seriesTitle • $seasonName $epName", posterUrl, byEpisode[epName].orEmpty())
                        }
                        .setNegativeButton("بازگشت") { _, _ -> showSeasonPicker(seriesTitle, posterUrl, links) }
                        .show()
                }
            }
            .setNegativeButton("بستن", null)

        if (trailer != null) {
            builder.setNeutralButton("🎬 پخش تریلر") { _, _ ->
                startActivity(
                    Intent(this@MainActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_URL, trailer.url)
                        .putExtra(PlayerActivity.EXTRA_TITLE, "$seriesTitle — تریلر")
                        .putExtra(PlayerActivity.EXTRA_POSTER, posterUrl)
                )
            }
        }
        builder.show()
    }

    private class MediaAdapter(
        private val isHorizontal: Boolean,
        private val onFocus: ((MediaItem) -> Unit)? = null,
        private val onClick: (MediaItem) -> Unit
    ) : RecyclerView.Adapter<MediaAdapter.VH>() {

        private var items: List<MediaItem> = emptyList()

        fun getItemAt(pos: Int): MediaItem? = items.getOrNull(pos)

        fun submitList(newItems: List<MediaItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val density = ctx.resources.displayMetrics.density
            fun d(v: Int): Int = (v * density).toInt()
            val cardWidth = if (isHorizontal) d(332) else ViewGroup.LayoutParams.MATCH_PARENT
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(6), d(6), d(6), d(6))
                isFocusable = true
                isClickable = true
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#161B26"))
                    cornerRadius = d(12).toFloat()
                }
                layoutParams = RecyclerView.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(d(6), d(5), d(6), d(5))
                }
            }

            val posterHeight = if (isHorizontal) d(180) else d(260)
            val posterFrame = android.widget.FrameLayout(ctx)
            val poster = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                setBackgroundColor(Color.parseColor("#111622"))
            }
            val dubbedBadge = TextView(ctx).apply {
                text = "🎙 دوبله"
                textSize = 10f
                setTextColor(Color.parseColor("#0C0E13"))
                setPadding(d(6), d(2), d(6), d(2))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#B1F441"))
                    cornerRadius = d(6).toFloat()
                }
                visibility = View.GONE
            }
            posterFrame.addView(
                poster,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            posterFrame.addView(
                dubbedBadge,
                android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.START
                ).apply {
                    setMargins(d(6), d(6), d(6), d(6))
                }
            )

            val title = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 6, 0, 2)
            }

            val meta = TextView(ctx).apply {
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 10f
                maxLines = 1
            }

            card.addView(posterFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, posterHeight))
            card.addView(title)
            card.addView(meta)
            return VH(card, poster, dubbedBadge, title, meta)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.titleFa
            holder.dubbedBadge.visibility = if (item.isDubbed) View.VISIBLE else View.GONE
            val ratingText = if (item.rating > 0) "★ ${item.rating}" else ""
            val yearText = if (item.year > 0) "${item.year}" else ""
            holder.meta.text = listOf(yearText, ratingText, item.metaLabel)
                .filter { it.isNotBlank() }
                .joinToString(" • ")

            if (item.posterUrl.isNotBlank()) {
                holder.poster.load(item.posterUrl) {
                    crossfade(true)
                    addHeader("User-Agent", SessionStore.DESKTOP_UA)
                    addHeader("Referer", "${SessionStore(holder.itemView.context).baseUrl}/")
                }
            } else {
                holder.poster.setImageDrawable(null)
            }

            holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                val bg = v.background as? GradientDrawable
                bg?.setStroke(if (hasFocus) 4 else 0, Color.parseColor("#38BDF8"))
                v.scaleX = if (hasFocus) 1.04f else 1f
                v.scaleY = if (hasFocus) 1.04f else 1f
                if (hasFocus) onFocus?.invoke(item)
            }

            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class VH(
            itemView: View,
            val poster: ImageView,
            val dubbedBadge: TextView,
            val title: TextView,
            val meta: TextView
        ) : RecyclerView.ViewHolder(itemView)
    }
}
