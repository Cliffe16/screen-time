package dev.screentime

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Optional enhanced protection service:
 * 1) Instant app shield without waiting for the 1s UsageStats poll.
 * 2) Strict-mode guard against force-stopping, uninstalling, or revoking permissions in Settings.
 * 3) Website/URL blocking inside major Android browsers (Chrome, Samsung Internet, Firefox, Brave, Edge, Opera, DuckDuckGo, Vivaldi).
 */
class GuardAccessibilityService : AccessibilityService() {

    private var appsCache = Triple(emptySet<String>(), emptySet<String>(), 0L)
    private var essentialCache = emptySet<String>()
    private var usageCache = Pair(emptyMap<String, Long>(), 0L)
    private var lastBlock = Pair("", 0L)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return

        val now = Store.now()
        var state = Store.load(this)
        val today = Store.today()
        if (state.opensDay != today) state = Store.update(this) { Rules.rollDay(it, today) }

        // 1. Strict-mode Settings / PackageInstaller anti-bypass
        if (Rules.isStrictActive(state, now)) {
            val root = rootInActiveWindow
            if (root != null) {
                val texts = collectTexts(root, limit = 60)
                if (Rules.isSettingsTamper(pkg, texts, packageName, getString(R.string.app_name))) {
                    if (allowBlock("strict:$pkg", now.millis)) {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                        launchShield(pkg, Shield.STRICT_LOCK)
                    }
                    return
                }
            }
        }

        // 2. Instant app blocking
        if (now.millis - appsCache.third > 60_000L) {
            appsCache = Triple(Store.launcherApps(this), Store.exemptApps(this), now.millis)
            essentialCache = Store.essentialApps(this)
        }
        val needsUsage = state.intentions.values.any { it.dailyMinutesLimit > 0 }
        if (needsUsage && now.millis - usageCache.second > 15_000L) {
            usageCache = UsageStatsHelper.todayUsageMillis(this) to now.millis
        }
        val usageMap = if (needsUsage) usageCache.first else emptyMap()
        val shield = Rules.shield(pkg, state, now, appsCache.first, appsCache.second, usageMap, essentialCache)
        if (shield != null) {
            if (allowBlock("app:$pkg", now.millis)) {
                launchShield(pkg, shield)
            }
            return
        }

        // 3. Browser URL blocking
        if (state.blockedDomains.isNotEmpty() && pkg in BROWSER_URL_IDS) {
            val root = rootInActiveWindow ?: return
            val urlText = extractBrowserUrl(root, pkg) ?: return
            val matched = Rules.shouldBlockWebsite(urlText, state, now) ?: return
            if (allowBlock("web:$matched", now.millis)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                launchShield(pkg, Shield.WEBSITE, matched)
            }
        }
    }

    override fun onInterrupt() = Unit

    private fun allowBlock(key: String, nowMs: Long): Boolean {
        if (lastBlock.first == key && nowMs - lastBlock.second < 1_500L) return false
        lastBlock = key to nowMs
        return true
    }

    private fun launchShield(pkg: String, shield: Shield, domain: String? = null) {
        val ignored = runCatching { startActivity(BlockActivity.intent(this, pkg, shield, domain)) }
        ignored.exceptionOrNull()
    }

    private fun extractBrowserUrl(root: AccessibilityNodeInfo, pkg: String): String? {
        val ids = BROWSER_URL_IDS[pkg].orEmpty()
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            val txt = nodes?.firstOrNull()?.text?.toString()?.trim()
            if (!txt.isNullOrEmpty()) return txt
        }
        // Fallback: look for a focused or top-level EditText whose text looks like a domain/URL.
        return findUrlEditText(root, depth = 0)
    }

    private fun findUrlEditText(node: AccessibilityNodeInfo, depth: Int): String? {
        if (depth > 8) return null
        val cls = node.className?.toString() ?: ""
        if (cls.endsWith("EditText")) {
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && Rules.normalizeDomain(t) != null) return t
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findUrlEditText(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun collectTexts(root: AccessibilityNodeInfo, limit: Int): List<String> {
        val out = ArrayList<String>(limit)
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (out.size >= limit || depth > 10) return
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    companion object {
        private val BROWSER_URL_IDS = mapOf(
            "com.android.chrome" to listOf("com.android.chrome:id/url_bar"),
            "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar"),
            "com.sec.android.app.sbrowser" to listOf(
                "com.sec.android.app.sbrowser:id/location_bar_edit_text",
                "com.sec.android.app.sbrowser:id/url_bar",
            ),
            "org.mozilla.firefox" to listOf("org.mozilla.firefox:id/mozac_browser_toolbar_url_view"),
            "com.brave.browser" to listOf("com.brave.browser:id/url_bar"),
            "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
            "com.opera.browser" to listOf("com.opera.browser:id/url_field"),
            "com.duckduckgo.mobile.android" to listOf("com.duckduckgo.mobile.android:id/omnibarTextInput"),
            "com.vivaldi.browser" to listOf("com.vivaldi.browser:id/url_bar"),
        )
    }
}
