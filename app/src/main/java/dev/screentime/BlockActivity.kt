package dev.screentime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/** Full-screen shield shown over a blocked app. Back and "Go home" both leave to the home screen. */
class BlockActivity : Activity() {
    private lateinit var pkg: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goHome() }
        }
        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent)
    }

    @Deprecated("Needed below API 33")
    override fun onBackPressed() = goHome()

    private fun render(intent: Intent) {
        pkg = intent.getStringExtra(EXTRA_PKG) ?: return finish()
        val shield = runCatching { Shield.valueOf(intent.getStringExtra(EXTRA_SHIELD)!!) }.getOrNull() ?: return finish()
        val name = Store.label(this, pkg)
        val state = Store.load(this)

        val message = when (shield) {
            Shield.SESSION -> "$name is blocked during your focus session."
            Shield.SCHEDULE -> "$name is blocked by your schedule."
            Shield.LIMIT_REACHED -> "You've used all of today's opens for $name."
            Shield.INTENTION -> {
                val i = state.intentions.getValue(pkg)
                val left = i.opensPerDay - Rules.opensToday(state, pkg)
                "Do you really want to open $name?\n$left of ${i.opensPerDay} opens left today, ${i.minutesPerOpen} min each."
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
        }
        root.addView(TextView(this).apply {
            text = message
            textSize = 22f
            gravity = Gravity.CENTER
        })
        root.addView(Button(this).apply { text = "Go home"; setOnClickListener { goHome() } })
        if (shield == Shield.INTENTION) {
            root.addView(Button(this).apply { text = "Open anyway"; setOnClickListener { openAnyway() } })
        }
        setContentView(root)
    }

    private fun openAnyway() {
        val granted = Store.update(this) { Rules.useOpen(it, pkg, System.currentTimeMillis()) ?: it }
        if ((granted.passes[pkg] ?: 0L) <= System.currentTimeMillis()) return goHome()
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_SHIELD = "shield"

        fun intent(ctx: Context, pkg: String, shield: Shield): Intent = Intent(ctx, BlockActivity::class.java)
            .putExtra(EXTRA_PKG, pkg)
            .putExtra(EXTRA_SHIELD, shield.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
