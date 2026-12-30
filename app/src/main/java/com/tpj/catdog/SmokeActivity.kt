package com.tpj.catdog
import android.app.Activity
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
class SmokeActivity : Activity() {
    lateinit var boxes: List<FrameLayout>
    private val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k == null || k.startsWith("w") || k.startsWith("love")) runOnUiThread { draw() } }
    fun draw() { for (b in boxes) { b.removeAllViews(); b.addView(CatWidget.build(this).apply(this, b)) } }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pet = intent.getStringExtra("pet") ?: "cat"
        Prefs.put(this, "me" to "p", "db" to "https://x.invalid", "sp" to "main", "members" to """{"p":{"name":"Patrik","pet":"dog"},"d":{"name":"Dorina","pet":"$pet"}}""",
            "lastFrom" to "d", "lastText" to "Hazafelé beugrasz a piacra?", "lastTime" to System.currentTimeMillis() - 600000L, "wList" to 12, "wNote" to null, "wAnimT" to 0L, "loveT" to 0L, "unread" to 2)
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF7A93A8.toInt()); setPadding(0, (90 * d).toInt(), 0, 0) }
        boxes = listOf(370 to 170, 300 to 150).map { (w, h) -> FrameLayout(this).also { col.addView(it, LinearLayout.LayoutParams((w * d).toInt(), (h * d).toInt()).apply { setMargins((14 * d).toInt(), 0, 0, (20 * d).toInt()) }) } }
        setContentView(col); Prefs.get(this).registerOnSharedPreferenceChangeListener(l); draw()
        if (intent.getBooleanExtra("love", false)) { Love.received(this, "d", "Dorina", "heart", 1); Love.received(this, "d", "Dorina", "heart", 2); draw() }
    }
}
