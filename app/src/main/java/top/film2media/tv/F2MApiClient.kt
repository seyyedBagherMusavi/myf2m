package top.film2media.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class MediaItem(
    val postId: Int,
    val titleFa: String,
    val titleEn: String,
    val type: String,
    val year: Int,
    val rating: Double,
    val metaLabel: String,
    val posterUrl: String,
    val pagePath: String,
    val isDubbed: Boolean,
    val isMembersOnly: Boolean,
    val isKorean: Boolean = false
)

data class StreamLink(
    val label: String,
    val url: String
)

class F2MApiClient(private val sessionStore: SessionStore) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val linkRegex = Regex(
        """<a[^>]+href="(https?://[^"]+?\.(?:mkv|mp4|avi|m3u8)(?:\?[^"]*)?)"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val rawUrlRegex = Regex(
        """https?://[^\s"'<>]+?\.(?:mkv|mp4|avi|m3u8)(?:\?[^\s"'<>]*)?""",
        RegexOption.IGNORE_CASE
    )

    fun fetchMediaLinks(pagePath: String): List<StreamLink> {
        val fullUrl = if (pagePath.startsWith("http")) {
            pagePath
        } else {
            val path = if (pagePath.startsWith("/")) pagePath else "/$pagePath"
            "https://www.tejaratban.top$path"
        }

        val reqBuilder = Request.Builder()
            .url(fullUrl)
            .get()
            .header("User-Agent", SessionStore.DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "fa-IR,fa;q=0.9,en;q=0.8")

        val cookie = sessionStore.sessionCookie
        if (cookie.isNotBlank()) {
            reqBuilder.header("Cookie", cookie)
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val html = resp.body?.string().orEmpty()
            if (html.isBlank()) return emptyList()

            val seen = HashSet<String>()
            val links = ArrayList<StreamLink>()

            for (match in linkRegex.findAll(html)) {
                val url = match.groupValues[1].trim()
                if (!seen.add(url)) continue
                val rawLabel = match.groupValues[2]
                    .replace(Regex("<[^>]*>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val fileName = url.substringAfterLast('/').substringBefore('?')
                val label = when {
                    rawLabel.isNotBlank() && rawLabel.length <= 80 -> "$rawLabel ($fileName)"
                    else -> fileName.ifBlank { url }
                }
                links.add(StreamLink(label = label, url = url))
                if (links.size >= 30) break
            }

            if (links.isEmpty()) {
                for (match in rawUrlRegex.findAll(html)) {
                    val url = match.value.trim()
                    if (!seen.add(url)) continue
                    val fileName = url.substringAfterLast('/').substringBefore('?')
                    links.add(StreamLink(label = fileName.ifBlank { url }, url = url))
                    if (links.size >= 30) break
                }
            }

            return links
        }
    }

    private val cardBlockRegex = Regex(
        """<a[^>]+href="(https?://[^"]+/)"[^>]*class="[^"]*stretched-link[^"]*"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val imgSrcRegex = Regex(
        """<img[^>]+(?:data-splide-lazy|data-src|data-lazy-src|data-original|src)="(https?://[^"]+)"""",
        RegexOption.IGNORE_CASE
    )
    private val titleTagRegex = Regex("""(?:alt|title)="([^"]+)"""", RegexOption.IGNORE_CASE)

    private fun extractPosterUrl(html: String): String {
        val candidates = imgSrcRegex.findAll(html)
            .map { it.groupValues[1].trim() }
            .filter { url ->
                url.startsWith("http") &&
                    !url.startsWith("data:") &&
                    !url.endsWith(".svg", ignoreCase = true) &&
                    !url.contains("placeholder", ignoreCase = true) &&
                    !url.contains("spinner", ignoreCase = true)
            }
        return candidates.firstOrNull {
            it.contains("uploads", ignoreCase = true) ||
                it.contains("intocdn", ignoreCase = true) ||
                it.contains("cover", ignoreCase = true) ||
                it.contains("poster", ignoreCase = true)
        } ?: candidates.firstOrNull().orEmpty()
    }

    fun fetchHomeBanners(): List<MediaItem> {
        val reqBuilder = Request.Builder()
            .url("https://www.tejaratban.top/")
            .get()
            .header("User-Agent", SessionStore.DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "fa-IR,fa;q=0.9,en;q=0.8")

        val cookie = sessionStore.sessionCookie
        if (cookie.isNotBlank()) {
            reqBuilder.header("Cookie", cookie)
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val html = resp.body?.string().orEmpty()
            if (html.isBlank()) return emptyList()

            val sectionStart = html.indexOf("id=\"suggested-movies\"")
            if (sectionStart == -1) return fetchPageItems("https://www.tejaratban.top/")
            val sectionHtml = html.substring(sectionStart).substringBefore("</section>")

            val slides = sectionHtml.split(Regex("""<(?:div|li)[^>]*class="[^"]*splide__slide[^"]*"[^>]*>""", RegexOption.IGNORE_CASE))
            val result = ArrayList<MediaItem>()
            val seen = HashSet<String>()
            val hrefRegex = Regex("""href="(https?://[^"]+/)"""")

            for (i in 1 until slides.size) {
                val slide = slides[i]
                val href = hrefRegex.find(slide)?.groupValues?.get(1)?.trim().orEmpty()
                val poster = extractPosterUrl(slide)
                if (poster.isBlank()) continue
                val dedupeKey = if (href.isNotBlank()) href else poster
                if (!seen.add(dedupeKey)) continue

                val rawTitleCandidates = listOfNotNull(
                    Regex("""<h[1-6][^>]*>(.*?)</h[1-6]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(slide)?.groupValues?.get(1)
                        ?.replace(Regex("<[^>]*>"), " ")
                        ?.replace(Regex("\\s+"), " ")
                        ?.trim(),
                    Regex("""<a[^>]+href="https?://[^"]+/"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .findAll(slide)
                        .map { it.groupValues[1].replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim() }
                        .firstOrNull { it.length >= 2 },
                    Regex("""<img[^>]+alt="([^"]+)"""", RegexOption.IGNORE_CASE)
                        .find(slide)?.groupValues?.get(1)?.trim(),
                    Regex("""(?:alt|title)="([^"]+)"""", RegexOption.IGNORE_CASE)
                        .findAll(slide)
                        .map { it.groupValues[1].trim() }
                        .firstOrNull { t ->
                            t.length >= 2 &&
                                !t.equals("دوبله", ignoreCase = true) &&
                                !t.equals("دوبله فارسی", ignoreCase = true) &&
                                !t.equals("زیرنویس", ignoreCase = true) &&
                                !t.contains("imdb", ignoreCase = true) &&
                                !t.contains("icon", ignoreCase = true) &&
                                !t.contains("logo", ignoreCase = true)
                        }
                )
                val rawTitle = rawTitleCandidates.firstOrNull { it.isNotBlank() }.orEmpty()
                val slugFallback = if (href.isNotBlank()) {
                    href.trimEnd('/').substringAfterLast('/').replace('-', ' ').trim()
                } else ""
                val title = rawTitle
                    .replace("دانلود فیلم ", "")
                    .replace("دانلود سریال ", "")
                    .replace("با لینک مستقیم", "")
                    .replace("با زیرنویس فارسی", "")
                    .replace("دوبله فارسی", "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .ifBlank { slugFallback }
                    .ifBlank { "فیلم پیشنهادی" }
                val isSeries = rawTitle.contains("سریال") || href.contains("/series/")
                val dubbed = slide.contains("دوبله") ||
                    slide.contains("dubbed", ignoreCase = true) ||
                    slide.contains("dubl", ignoreCase = true)
                val ratingMatch = Regex("""<strong>(\d(?:\.\d)?)</strong>\s*/\s*10""").find(slide)
                    ?: Regex("""(?:imdb|IMDb|rating)[^0-9]{0,20}(\d(?:\.\d)?)""").find(slide)
                val parsedRating = ratingMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                val yearMatch = Regex("""icon-calendar[^>]*>.*?</svg>\s*(\d{4})""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(slide)
                val parsedYear = yearMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val path = if (href.isNotBlank()) {
                    try { java.net.URI(href).path ?: "/" } catch (_: Exception) { "/" }
                } else "/"

                val pathPostId = Regex("""/(\d{3,})/""").find(path)?.groupValues?.get(1)?.toIntOrNull()
                val posterFileName = poster.substringAfterLast('/').substringBefore('?').lowercase()
                val lookupQuery = slugFallback
                    .replace(Regex("""^\d+\s*"""), "")
                    .ifBlank { title }
                    .takeIf { it != "فیلم پیشنهادی" && it.length >= 2 }
                    .orEmpty()
                val matched = try {
                    if (lookupQuery.isNotBlank()) {
                        search(query = lookupQuery, limit = 5).firstOrNull { candidate ->
                            (pathPostId != null && candidate.postId == pathPostId) ||
                                (path.length > 2 && candidate.pagePath.trimEnd('/') == path.trimEnd('/')) ||
                                (posterFileName.length > 5 && candidate.posterUrl.lowercase().contains(posterFileName.substringBeforeLast('.')))
                        }
                    } else null
                } catch (_: Exception) {
                    null
                }

                result.add(
                    MediaItem(
                        postId = matched?.postId ?: dedupeKey.hashCode(),
                        titleFa = matched?.titleFa?.takeIf { it.isNotBlank() } ?: title,
                        titleEn = matched?.titleEn?.takeIf { it.isNotBlank() } ?: title,
                        type = matched?.type ?: if (isSeries) "series" else "movie",
                        year = if ((matched?.year ?: 0) > 0) matched!!.year else parsedYear,
                        rating = if ((matched?.rating ?: 0.0) > 0.0) matched!!.rating else parsedRating,
                        metaLabel = matched?.metaLabel?.takeIf { it.isNotBlank() }
                            ?: if (isSeries) "سریال" else "پیشنهادی",
                        posterUrl = poster,
                        pagePath = path,
                        isDubbed = (matched?.isDubbed == true) || dubbed,
                        isMembersOnly = matched?.isMembersOnly ?: false
                    )
                )
            }
            return if (result.isNotEmpty()) result else fetchPageItems("https://www.tejaratban.top/")
        }
    }

    fun fetchPageItems(pageUrl: String): List<MediaItem> {
        val reqBuilder = Request.Builder()
            .url(pageUrl)
            .get()
            .header("User-Agent", SessionStore.DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "fa-IR,fa;q=0.9,en;q=0.8")

        val cookie = sessionStore.sessionCookie
        if (cookie.isNotBlank()) {
            reqBuilder.header("Cookie", cookie)
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val html = resp.body?.string().orEmpty()
            if (html.isBlank()) return emptyList()

            val seen = HashSet<String>()
            val result = ArrayList<MediaItem>()

            // Split directly by <article class="entry" so every card is 100% isolated (no cross-card bleed)
            val articles = html.split(Regex("""<article[^>]*class="[^"]*entry[^"]*"[^>]*>""", RegexOption.IGNORE_CASE))
            if (articles.size > 1) {
                for (idx in 1 until articles.size) {
                    val block = articles[idx].substringBefore("</article>")
                    val linkMatch = cardBlockRegex.find(block) ?: continue
                    val url = linkMatch.groupValues[1].trim()
                    if (url.contains("/genres/") || url.contains("/profile/") || url.contains("/page/")) continue
                    if (!seen.add(url)) continue

                    val insideLink = linkMatch.groupValues[2]
                    val title = insideLink
                        .replace(Regex("<[^>]*>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .ifBlank {
                            titleTagRegex.find(linkMatch.value)?.groupValues?.get(1)?.trim().orEmpty()
                        }
                        .ifBlank { url.trimEnd('/').substringAfterLast('/').replace('-', ' ') }

                    val poster = extractPosterUrl(block)
                    val ratingMatch = Regex("""(?:imdb|IMDb|rating)[^0-9]{0,20}(\d(?:\.\d)?)""").find(block)
                        ?: Regex("""\b([5-9]\.\d)\b""").find(block)
                    val parsedRating = ratingMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                    val dubbed = block.contains("دوبله") ||
                        block.contains("dubbed", ignoreCase = true) ||
                        block.contains("dubl", ignoreCase = true)
                    val korean = block.contains("کره") ||
                        block.contains("korea", ignoreCase = true) ||
                        url.contains("korea", ignoreCase = true)
                    val isSeries = url.contains("/series/")
                    val path = try {
                        java.net.URI(url).path ?: url
                    } catch (_: Exception) {
                        url
                    }

                    result.add(
                        MediaItem(
                            postId = url.hashCode(),
                            titleFa = title,
                            titleEn = title,
                            type = if (isSeries) "series" else "movie",
                            year = 0,
                            rating = parsedRating,
                            metaLabel = if (isSeries) "سریال" else "فیلم",
                            posterUrl = poster,
                            pagePath = path,
                            isDubbed = dubbed,
                            isMembersOnly = false,
                            isKorean = korean
                        )
                    )
                }
                return result
            }

            // Fallback regex if page doesn't use <article class="entry">
            var prevEnd = 0
            for (match in cardBlockRegex.findAll(html)) {
                val url = match.groupValues[1].trim()
                if (url.contains("/genres/") || url.contains("/profile/") || url.contains("/page/")) {
                    prevEnd = match.range.last
                    continue
                }
                if (!seen.add(url)) {
                    prevEnd = match.range.last
                    continue
                }

                // Bound the search window so we never grab the previous card's poster
                val start = maxOf(prevEnd, match.range.first - 800).coerceAtLeast(0)
                val beforeLink = html.substring(start, match.range.first)
                val insideLink = match.groupValues[2]

                val innerText = insideLink
                    .replace(Regex("<[^>]*>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val titleAttr = titleTagRegex.findAll(beforeLink).lastOrNull()?.groupValues?.get(1)?.trim().orEmpty()
                val title = innerText.ifBlank { titleAttr }.ifBlank {
                    url.trimEnd('/').substringAfterLast('/').replace('-', ' ')
                }

                val poster = extractPosterUrl(insideLink).ifBlank {
                    extractPosterUrl(beforeLink)
                }
                val ratingMatch = Regex("""(?:imdb|IMDb|rating)[^0-9]{0,20}(\d(?:\.\d)?)""").find(beforeLink)
                    ?: Regex("""\b([5-9]\.\d)\b""").find(beforeLink)
                val parsedRating = ratingMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                val dubbed = beforeLink.contains("دوبله") || insideLink.contains("دوبله") ||
                    beforeLink.contains("dubbed", ignoreCase = true) ||
                    beforeLink.contains("dubl", ignoreCase = true)
                prevEnd = match.range.last
                val isSeries = url.contains("/series/")
                val path = try {
                    java.net.URI(url).path ?: url
                } catch (_: Exception) {
                    url
                }

                result.add(
                    MediaItem(
                        postId = url.hashCode(),
                        titleFa = title,
                        titleEn = title,
                        type = if (isSeries) "series" else "movie",
                        year = 0,
                        rating = parsedRating,
                        metaLabel = if (isSeries) "سریال" else "فیلم",
                        posterUrl = poster,
                        pagePath = path,
                        isDubbed = dubbed,
                        isMembersOnly = false
                    )
                )
                if (result.size >= 40) break
            }
            return result
        }
    }

    fun search(
        query: String = "",
        type: String? = null,
        dubbedOnly: Boolean = false,
        subtitleOnly: Boolean = false,
        genres: List<String>? = null,
        minYear: String? = null,
        maxYear: String? = null,
        minRating: String? = null,
        sort: String = "modified_at:desc",
        limit: Int = 24
    ): List<MediaItem> {
        val payload = JSONObject().apply {
            put("q", query.trim())
            put("limit", limit)
            put("sort", sort)
            if (!type.isNullOrBlank()) put("type", type)
            if (dubbedOnly) put("dubbled", 1)
            if (subtitleOnly) put("subtitle", 1)
            if (!genres.isNullOrEmpty()) {
                val arr = JSONArray()
                genres.forEach { arr.put(it) }
                put("genres", arr)
            }
            if (!minYear.isNullOrBlank()) put("min_year", minYear)
            if (!maxYear.isNullOrBlank()) put("max_year", maxYear)
            if (!minRating.isNullOrBlank()) put("rating", minRating)
        }

        val reqBuilder = Request.Builder()
            .url(SessionStore.SEARCH_API_URL)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("User-Agent", "Film2MediaTV/1.0")

        val cookie = sessionStore.sessionCookie
        if (cookie.isNotBlank()) {
            reqBuilder.header("Cookie", cookie)
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("خطای سرور: ${resp.code}")
            }
            val body = resp.body?.string() ?: "[]"
            val arr = JSONArray(body)
            val result = ArrayList<MediaItem>(arr.length())
            val seen = HashSet<Int>()

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val postId = obj.optInt("post_id", 0)
                if (postId <= 0 || !seen.add(postId)) continue

                val titleEn = obj.optString("title", "Untitled").trim()
                val titleFa = obj.optString("title_fa", titleEn).ifBlank { titleEn }.trim()
                val rawType = obj.optString("type", "").lowercase()
                val pagePath = obj.optString("url", "/")
                val isSeries = rawType == "series" || pagePath.startsWith("/series/")
                val rawImg = obj.optString("image", "").trim()
                val posterUrl = when {
                    rawImg.startsWith("/wp-content/uploads/") -> "${SessionStore.IMAGE_CDN}$rawImg"
                    rawImg.startsWith("https://intocdn.top") -> rawImg
                    else -> ""
                }

                result.add(
                    MediaItem(
                        postId = postId,
                        titleFa = titleFa,
                        titleEn = titleEn,
                        type = if (isSeries) "series" else "movie",
                        year = obj.optInt("year", 0),
                        rating = obj.optDouble("rating", 0.0),
                        metaLabel = obj.optString("meta_data", if (isSeries) "سریال" else "فیلم"),
                        posterUrl = posterUrl,
                        pagePath = pagePath,
                        isDubbed = obj.optBoolean("is_dubbled", false),
                        isMembersOnly = obj.optInt("is_members_only", 0) == 1
                    )
                )
            }
            return result
        }
    }
}
