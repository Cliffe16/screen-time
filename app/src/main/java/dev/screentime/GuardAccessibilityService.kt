package dev.screentime

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Optional enhanced protection service:
 * 1) Instant app shield across ALL visible windows (including split-screen, Samsung Pop-up view, and PiP).
 * 2) Tamper guard against force-stopping, clearing data, uninstalling, sleeping, revoking permissions, or changing
 *    date/time in Settings while strict mode is active or a daily limit is reached.
 * 3) Website/URL blocking inside major Android browsers.
 */
class GuardAccessibilityService : AccessibilityService() {

    private var appsCache = Triple(emptySet<String>(), emptySet<String>(), 0L)
    private var essentialCache = emptySet<String>()
    private var usageCache = Pair(emptyMap<String, Long>(), 0L)
    private var lastBlock = Pair("", 0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val visibleWindows = currentAppWindows()
        val visiblePkgs = buildSet {
            event?.packageName?.toString()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            visibleWindows.forEach { (pkg, _) -> add(pkg) }
        } - packageName
        if (visiblePkgs.isEmpty()) return

        val now = Store.now()
        var state = Store.load(this)
        val today = Store.today()
        if (state.opensDay != today) state = Store.update(this) { Rules.rollDay(it, today) }

        if (now.millis - appsCache.third > 60_000L) {
            appsCache = Triple(Store.launcherApps(this), Store.exemptApps(this), now.millis)
            essentialCache = Store.essentialApps(this)
        }
        val needsUsage = state.intentions.values.any { it.dailyMinutesLimit > 0 }
        val refreshInterval = if (visiblePkgs.any { (state.intentions[it]?.dailyMinutesLimit ?: 0) > 0 }) 3_000L else 15_000L
        if (needsUsage && now.millis - usageCache.second > refreshInterval) {
            usageCache = UsageStatsHelper.todayUsageMillis(this) to now.millis
        }
        val usageMap = if (needsUsage) usageCache.first else emptyMap()

        // 1. Tamper guard: Settings / PackageInstaller / Device Care / Date-Time
        if (Rules.isTamperGuardActive(state, now, usageMap)) {
            val candidates = visibleWindows.ifEmpty {
                listOfNotNull(rootInActiveWindow?.let { r -> (r.packageName?.toString() ?: "") to r })
            }
            for ((pkg, root) in candidates) {
                if (pkg.isEmpty() || pkg == packageName) continue
                val texts = collectTexts(root, limit = 80)
                if (Rules.isSettingsTamper(pkg, texts, packageName, getString(R.string.app_name))) {
                    if (allowBlock("strict:$pkg", now.millis)) {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                        launchShield(pkg, Shield.STRICT_LOCK)
                    }
                    return
                }
            }
        }

        // 2. Instant app blocking across ALL visible panes (catches split-screen, pop-up view, PiP)
        val multiPane = visibleWindows.map { it.first }.distinct().size > 1
        for (pkg in visiblePkgs) {
            val shield = Rules.shield(pkg, state, now, appsCache.first, appsCache.second, usageMap, essentialCache)
            if (shield != null) {
                if (allowBlock("app:$pkg", now.millis)) {
                    if (multiPane) performGlobalAction(GLOBAL_ACTION_HOME)
                    launchShield(pkg, shield)
                }
                return
            }
        }

        // 3. Browser URL blocking across all visible browser windows
        if (state.blockedDomains.isNotEmpty()) {
            val browserWindows = visibleWindows.filter { it.first in BROWSER_URL_IDS }.ifEmpty {
                val root = rootInActiveWindow
                val p = event?.packageName?.toString()
                if (root != null && p != null && p in BROWSER_URL_IDS) listOf(p to root) else emptyList()
            }
            for ((pkg, root) in browserWindows) {
                val urlText = extractBrowserUrl(root, pkg) ?: continue
                val matched = Rules.shouldBlockWebsite(urlText, state, now) ?: continue
                if (allowBlock("web:$matched", now.millis)) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    if (multiPane) performGlobalAction(GLOBAL_ACTION_HOME)
                    launchShield(pkg, Shield.WEBSITE, matched)
                }
                return
            }
        }
    }

    override fun onInterrupt() = Unit

    private fun currentAppWindows(): List<Pair<String, AccessibilityNodeInfo>> = runCatching {
        windows.orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { w ->
                val root = w.root ?: return@mapNotNull null
                val pkg = root.packageName?.toString()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                pkg to root
            }
    }.getOrDefault(emptyList())

    private fun allowBlock(key: String, nowMs: Long): Boolean {
        if (BlockActivity.isVisible && lastBlock.first == key && nowMs - lastBlock.second < 1_500L) return false
        if (lastBlock.first == key && nowMs - lastBlock.second < 600L) return false
        lastBlock = key to nowMs
        return true
    }

    private fun launchShield(pkg: String, shield: Shield, domain: String? = null) {
        if (runCatching { startActivity(BlockActivity.intent(this, pkg, shield, domain)) }.isFailure) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun extractBrowserUrl(root: AccessibilityNodeInfo, pkg: String): String? {
        val ids = BROWSER_URL_IDS[pkg].orEmpty()
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            val txt = nodes?.firstOrNull()?.text?.toString()?.trim()
            if (!txt.isNullOrEmpty()) return txt
        }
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
        @Volatile
        private var instance: GuardAccessibilityService? = null

        /** Returns every currently visible interactive application package (main screen, split-screen, pop-up, PiP). */
        fun visibleAppPackages(): Set<String> {
            val svc = instance ?: return emptySet()
            return runCatching {
                svc.windows.orEmpty()
                    .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .mapNotNull { it.root?.packageName?.toString()?.takeIf { p -> p.isNotEmpty() } }
                    .toSet()
            }.getOrDefault(emptySet())
        }

        /** Collapses split-screen or Samsung pop-up windows back to the Home screen when Enhanced Protection is on. */
        fun collapseToHome() {
            val svc = instance ?: return
            runCatching { svc.performGlobalAction(GLOBAL_ACTION_HOME) }.exceptionOrNull()
        }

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
