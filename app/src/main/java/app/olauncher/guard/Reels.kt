package app.olauncher.guard

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.TimeZone

/*
 * Bloqueio de vídeos curtos. As regras de detecção (ids e formato das telas) vêm do Scrolless,
 * github.com/duartebarbosadev/Scrolless, Copyright (C) 2026 Scrolless, GPL-3.0-or-later,
 * reescritas de forma reduzida.
 */

enum class ReelsMode { OFF, ALL, LIMIT, INTERVAL }

/** Decisões sem dependência do Android, para testar no computador. */
object ReelsRules {
    fun shouldBlock(mode: ReelsMode, today: Int, limitMin: Int, inWindow: Int, allowMin: Int): Boolean = when (mode) {
        ReelsMode.OFF -> false
        ReelsMode.ALL -> true
        ReelsMode.LIMIT -> today >= limitMin * 60
        ReelsMode.INTERVAL -> inWindow >= allowMin * 60
    }

    /** Começo do intervalo em vigor: o mesmo enquanto não vence, ou [now]. */
    fun windowStart(now: Long, start: Long, every: Long): Long = if (now < start || now - start >= every) now else start

    /** Dia local, contado desde 1970. */
    fun day(now: Long, zone: TimeZone = TimeZone.getDefault()): Long = (now + zone.getOffset(now)) / 86_400_000L
}

object Reels {
    private const val INSTAGRAM = "com.instagram.android"
    private const val INSTAGRAM_LITE = "com.instagram.lite"
    private const val FACEBOOK = "com.facebook.katana"
    private const val FACEBOOK_LITE = "com.facebook.lite"
    private const val X = "com.twitter.android"
    private const val SNAPCHAT = "com.snapchat.android"
    private const val RECYCLER = "androidx.recyclerview.widget.RecyclerView"

    private val youtube = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.kids",
        "app.revanced.android.youtube", "app.morphe.android.youtube",
    )
    private val tiktok = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.ss.android.ugc.aweme")
    private const val TIKTOK_LITE = "com.zhiliaoapp.musically.go"

    val PACKAGES = youtube + tiktok +
        setOf(TIKTOK_LITE, INSTAGRAM, INSTAGRAM_LITE, FACEBOOK, FACEBOOK_LITE, X, SNAPCHAT)

    /** No TikTok o feed é o próprio app: voltar não sai dele, então vai para a tela inicial. */
    fun needsHome(pkg: String) = pkg in tiktok || pkg == TIKTOK_LITE

    /** [activity] é a classe da última janela aberta pelo app. */
    fun onScreen(root: AccessibilityNodeInfo, pkg: String, activity: String, stories: Boolean, dm: Boolean): Boolean {
        fun has(id: String) = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").any { it.isVisibleToUser }
        val screen = Rect().also(root::getBoundsInScreen)

        fun AccessibilityNodeInfo.bounds() = Rect().also(::getBoundsInScreen)
        fun AccessibilityNodeInfo.big(width: Float, height: Float) = bounds().let {
            it.width() >= screen.width() * width && it.height() >= screen.height() * height
        }

        return when (pkg) {
            in youtube -> has("reel_player_page_container")
            in tiktok -> has("player_view")
            TIKTOK_LITE -> has("simplayer_api_player_view")
            SNAPCHAT -> has("spotlight_container") || (stories && has("opera_viewer"))
            INSTAGRAM -> {
                val fromDm = dm && has("sender_username_or_fullname") && has("sender_timestamp") &&
                    has("reply_bar_edittext") && !has("suggested_title")
                !fromDm && (has("clips_viewer_view_pager") || (stories && has("reel_viewer_root")))
            }

            X -> find(root) { it.viewIdResourceName == "VideoTab" && it.big(0f, 0.6f) } != null
            FACEBOOK -> (stories && "StoryViewerActivity" in activity) || find(root) { list ->
                list.className == RECYCLER && list.isScrollable && list.big(0.5f, 0.33f) && find(list) {
                    it.className == "android.widget.Button" && it.isLongClickable && !it.isClickable && it.big(0.5f, 0.33f)
                } != null
            } != null

            INSTAGRAM_LITE -> {
                val top = root.findAccessibilityNodeInfosByViewId("$pkg:id/main_layout").firstOrNull()?.bounds()?.top
                top != null && find(root) { list ->
                    list.className == RECYCLER && list.isScrollable && list.bounds().top == top &&
                        find(list) { it.viewIdResourceName == "$pkg:id/video_view" } != null
                } != null
            }

            FACEBOOK_LITE -> find(root) { list ->
                list.className == RECYCLER && list.isScrollable && list.big(0.9f, 0.6f) && find(list) { group ->
                    group.className == "android.view.ViewGroup" && !group.isClickable &&
                        (0 until group.childCount).mapNotNull(group::getChild).any {
                            it.viewIdResourceName == "$pkg:id/video_view" && it.big(0f, 0.6f) &&
                                it.bounds() == group.bounds()
                        }
                } != null
            } != null

            else -> false
        }
    }

    /** Primeiro nó visível que satisfaz [match], olhando no máximo 600. */
    private fun find(root: AccessibilityNodeInfo, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 600) {
            val node = queue.removeFirst()
            if (node !== root && node.isVisibleToUser && match(node)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return null
    }
}
