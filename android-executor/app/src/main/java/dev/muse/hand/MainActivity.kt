package dev.muse.hand

import android.Manifest
import android.app.*
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.widget.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

class MainActivity : Activity() {
    private val green = Color.rgb(13, 103, 87)
    private val ink = Color.rgb(22, 43, 42)
    private val red = Color.rgb(155, 48, 30)
    private val paper = Color.rgb(242, 246, 244)
    private lateinit var box: LinearLayout
    private var server = ""
    private var pairing = false
    private var code = ""
    private var tip = ""
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(14).toFloat()
    }
    private fun <T : View> add(v: T, margin: Int = 10): T {
        box.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })
        return v
    }
    private fun line(s: String, size: Int = 15, color: Int = ink): TextView = add(TextView(this).apply {
        text = s
        textSize = size.toFloat()
        setTextColor(color)
        if (size > 18) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(dp(3).toFloat(), 1f)
    })
    private fun button(s: String, color: Int = green, action: () -> Unit) = add(Button(this).apply {
        text = s
        isAllCaps = false
        textSize = 16f
        minHeight = dp(52)
        setTextColor(Color.WHITE)
        background = shape(color)
        filterTouchesWhenObscured = true
        setOnClickListener { action() }
    })
    private fun check(s: String, value: Boolean = false) = add(CheckBox(this).apply {
        text = s
        isChecked = value
        setTextColor(ink)
        minHeight = dp(46)
        filterTouchesWhenObscured = true
    }, 2)
    private fun field(name: String, value: String, secret: Boolean = false) = add(EditText(this).apply {
        hint = name
        inputType = InputType.TYPE_CLASS_TEXT or
            (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
        setSingleLine()
        setText(value)
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(Color.DKGRAY)
        setPadding(dp(15), dp(14), dp(15), dp(14))
        background = shape(Color.WHITE)
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    })

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        server = prefs.getString("base", "").orEmpty()
    }
    override fun onResume() {
        super.onResume()
        Link.refresh = { render() }
        render()
    }
    override fun onPause() {
        Link.refresh = null
        super.onPause()
    }
    override fun onStop() {
        super.onStop()
        box.removeAllViews()
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val scroll = ScrollView(this).apply {
            setBackgroundColor(paper)
            setOnApplyWindowInsetsListener { v, i ->
                val pad = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
                i
            }
        }
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(36))
        }
        scroll.addView(box)
        setContentView(scroll)
        val link = Link.current
        val session = link?.task
        line("MUSE    /    手机助手", 14, green)
        line(session?.job?.title ?: if (link != null) "设备已启动" else "连接你的 Muse", 26)
        if (tip.isNotEmpty()) line(tip, 14, red)
        if (link != null) {
            line(link.state, 16, green)
            if (session != null) taskView(link, session)
            else line("只有你勾选的应用能收到任务。每次执行前需要在这里确认。")
            button("停止连接并接管", red) { link.shutdown() }
            return
        }
        if (!prefs.contains("token")) {
            line("01   /   配对中继", 19)
            line("在运行中继的电脑上生成两分钟有效的配对码。只连接自己信任的服务器。")
            val base = field("https://你的中继域名", server)
            val pin = field("12 位配对码", code, true)
            button(if (pairing) "配对中…" else "配对这台手机") {
                server = base.text.toString().trim()
                code = pin.text.toString().trim().lowercase()
                if (!pairing) pair()
            }.isEnabled = !pairing
            return
        }
        line("已配对  ·  $server", 14, green)
        line("允许操作的应用", 20)
        line("仅选已登录的应用。助手可读取界面、点击限定按钮和填写空白框。消息摘要和可选截图经你预览后发至中继。")
        for ((pkg, target) in targets) {
            val installed = packageManager.getLaunchIntentForPackage(pkg) != null
            val box = check(target.label + (if (installed) "" else "  ·  未安装"), installed && prefs.getBoolean(pkg, false))
            box.isEnabled = installed
            box.setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(pkg, on).apply() }
        }
        val manager = getSystemService(NotificationManager::class.java)
        when {
            !manager.areNotificationsEnabled() -> button("允许任务通知") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
            manager.getNotificationChannel("control")?.importance == 0 -> button("开启任务通知频道") {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            Hand.instance == null -> button("开启「Muse · 单次任务执行」无障碍服务") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            else -> button("启动连接") {
                if (targets.keys.none { prefs.getBoolean(it, false) }) {
                    tip = "请先勾选目标应用"
                    render()
                } else {
                    tip = ""
                    startForegroundService(Intent(this, Link::class.java))
                }
            }
        }
        button("清除本机配对", ink) {
            prefs.edit().clear().apply()
            tip = "请同时在 Muse 端执行 revoke 撤销旧凭据。"
            render()
        }
    }

    private fun taskView(link: Link, t: Session) {
        when (t.phase) {
            "offer" -> {
                line(t.job.summary, 17)
                val opt = if (t.job.kind == "peek")
                    check("仅在本机预览截图，确认后只传截图 SHA-256，不上传图片")
                else if (t.vision && t.job.kind != "draft")
                    check("本次允许截取目标窗口，预览后再决定是否发给本地视觉模型") else null
                if (Hand.instance == null) line("无障碍服务已断开，请停止连接后重新开启。", 15, red)
                else button("仅允许这一次") { link.approve(t, opt?.isChecked == true) }
                button("拒绝任务", ink) { link.finish(t, Plan.End("rejected")) }
            }
            "review" -> {
                val result = t.outcome ?: return
                line("检查回传内容", 20)
                line("若有证件、验证码、密码或隐私信息，请直接丢弃。", 15, red)
                if (result.lines.isNotEmpty()) line(result.lines.joinToString("\n"))
                t.image?.let { bmp ->
                    add(ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true })
                    button(if (t.job.kind == "peek") "回传以上文字和截图哈希（不传图）" else "同意回传以上内容及截图") {
                        link.finish(t, result, true)
                    }
                }
                button(if (result.lines.isEmpty()) "只回传状态" else "只回传文字摘要", ink) { link.finish(t, result) }
                button("丢弃并接管", red) { link.finish(t, Plan.End("takeover")) }
            }
            else -> line("正在执行。点下方按钮可随时终止。")
        }
    }

    private fun pair() {
        val base = runCatching { endpoint(server) }.getOrNull()
        if (base == null || !code.matches(Regex("[a-f0-9]{12}"))) {
            tip = "请检查中继地址及 12 位配对码"
            render()
            return
        }
        pairing = true
        tip = ""
        val payload = JSONObject().put("code", code).toString()
        code = ""
        render()
        val req = Request.Builder().url("$base/phone/pair")
            .post(payload.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done(null)
            override fun onResponse(call: Call, response: Response) = response.use {
                done(runCatching { JSONObject(it.body!!.string()).getString("token") }.getOrNull())
            }
            private fun done(token: String?) {
                runOnUiThread {
                    pairing = false
                    if (token != null && token.length >= 32) {
                        prefs.edit().putString("base", base).putString("token", token).apply()
                        server = base
                    } else tip = "配对失败。请检查网络、证书及配对码是否过期。"
                    render()
                }
            }
        })
    }
}
