package dev.muse.hand

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.os.*
import android.util.Base64
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).pingInterval(10, TimeUnit.SECONDS).build()
val Context.prefs get() = getSharedPreferences("hand", Context.MODE_PRIVATE)
fun endpoint(raw: String): String {
    val url = raw.trim().toHttpUrl()
    require(url.isHttps || url.host == "127.0.0.1")
    require(url.username == "" && url.password == "" && url.encodedPath == "/" &&
        url.query == null && url.fragment == null)
    return url.toString().trimEnd('/')
}

class Session(val id: String, val job: Job, val until: Long, val vision: Boolean) {
    var phase = "offer"
    var imageRequested = false
    var outcome: Plan.End? = null
    var image: Bitmap? = null
    var steps = 0
    val policy = Policy(job)
}

class Link : Service() {
    companion object {
        var current: Link? = null
            private set
        var refresh: (() -> Unit)? = null
        const val STOP = "dev.muse.hand.STOP"
    }
    private val ui = Handler(Looper.getMainLooper())
    private var ws: WebSocket? = null
    private var delay = 2
    private var connected = false
    var task: Session? = null
        private set
    var state = "准备连接"
        private set
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        current = this
        manager.createNotificationChannel(NotificationChannel("control", "任务与接管", NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(1, notice())
    }
    private fun notice(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, Link::class.java).setAction(STOP), flags)
        return Notification.Builder(this, "control").setSmallIcon(R.drawable.hand)
            .setContentTitle("Muse 手机助手").setContentText(state).setContentIntent(open)
            .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(task == null || task?.phase == "running")
            .addAction(Notification.Action.Builder(null, "停止并接管", stop).build()).build()
    }
    private fun show(s: String) {
        state = s
        manager.notify(1, notice())
        refresh?.invoke()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) shutdown() else if (ws == null) connect()
        return START_NOT_STICKY
    }
    fun shutdown() {
        if (current !== this) return
        task?.let { finish(it, Plan.End("takeover")) }
        current = null
        ui.removeCallbacksAndMessages(null)
        ws?.close(1000, "stop")
        ws = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        refresh?.invoke()
    }
    override fun onDestroy() {
        if (current === this) shutdown()
        super.onDestroy()
    }

    private fun connect() {
        if (current !== this || ws != null) return
        val base = prefs.getString("base", null) ?: return shutdown()
        val token = prefs.getString("token", null) ?: return shutdown()
        show("正在连接中继")
        val req = Request.Builder().url(endpoint(base) + "/phone/ws").header("Authorization", "Bearer $token").build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                ui.post { if (ws === webSocket) { connected = true; delay = 2; show("在线 · 等待任务") } }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                ui.post {
                    if (ws === webSocket) runCatching { message(JSONObject(text)) }
                        .onFailure { lost(webSocket) }
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                ui.post { lost(webSocket) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ui.post { lost(webSocket, response?.code == 401) }
            }
        })
    }
    private fun lost(old: WebSocket, invalid: Boolean = false) {
        if (ws !== old) return
        connected = false
        task = null
        ws = null
        old.cancel()
        if (invalid) {
            prefs.edit().remove("token").apply()
            shutdown()
            return
        }
        show("连接中断 · 当前任务已停止，稍后重连")
        ui.postDelayed({ connect() }, delay * 1000L)
        delay = minOf(30, delay * 2)
    }

    private fun message(msg: JSONObject) {
        val id = msg.getString("id")
        if (msg.getString("type") == "stop") {
            if (task?.id == id) { task = null; show("已取消 · 等待任务") }
            return
        }
        require(task == null && msg.getString("type") == "offer" && id.matches(Regex("[a-f0-9]{24}")))
        val job = Job.parse(msg.getJSONObject("task"))
        val ttl = msg.getInt("seconds").coerceIn(1, 180) * 1000L
        val t = Session(id, job, SystemClock.elapsedRealtime() + ttl, msg.getBoolean("vision"))
        task = t
        if (!prefs.getBoolean(job.app, false)) return finish(t, Plan.End("not_allowed"))
        ui.postDelayed({ if (task === t) finish(t, Plan.End("timeout")) }, ttl)
        show("点此确认 · " + job.title)
    }
    private fun send(t: Session, event: JSONObject): Boolean {
        val socket = ws ?: return false
        if (t !== task || !connected) return false
        if (socket.send(event.put("id", t.id).toString())) return true
        lost(socket)
        return false
    }
    fun approve(t: Session, image: Boolean) {
        if (t !== task || t.phase != "offer" || Hand.instance == null) return
        if (!valid(t)) return finish(t, Plan.End("rejected"))
        if (!send(t, JSONObject().put("type", "accept"))) return
        t.imageRequested = image && (t.job.kind == "peek" || (t.vision && t.job.kind != "draft"))
        t.phase = "running"
        show("执行中 · " + t.job.title)
        Hand.instance?.start(this, t)
    }
    fun valid(t: Session) = task === t && connected && current === this &&
        SystemClock.elapsedRealtime() < t.until && prefs.getBoolean(t.job.app, false) &&
        manager.areNotificationsEnabled() && manager.getNotificationChannel("control").importance > 0 &&
        !getSystemService(KeyguardManager::class.java).isDeviceLocked &&
        getSystemService(PowerManager::class.java).isInteractive

    fun step(t: Session, action: String): Boolean {
        if (t.job.kind == "peek" && action != "open_app" && action != "wait") {
            finish(t, Plan.End("not_allowed"))
            return false
        }
        if (!valid(t) || t.phase != "running") {
            finish(t, Plan.End("takeover"))
            return false
        }
        if (t.steps >= 15) { finish(t, Plan.End("step_limit")); return false }
        return send(t, JSONObject().put("type", "step").put("action", action).put("step", ++t.steps))
    }
    fun review(t: Session, result: Plan.End, bitmap: Bitmap?) {
        if (task !== t) return
        if (!valid(t)) return finish(t, Plan.End("takeover"))
        if (bitmap == null && result.lines.isEmpty()) return finish(t, result)
        t.phase = "review"
        t.outcome = result
        t.image = bitmap
        show("点此检查回传内容 · " + t.job.title)
    }
    fun finish(t: Session, result: Plan.End, includeImage: Boolean = false) {
        if (t !== task) return
        val event = JSONObject().put("type", "finish").put("reason", result.reason)
        if (result.lines.isNotEmpty() || includeImage) {
            if (t.phase != "review" || t.outcome !== result || !valid(t)) return finish(t, Plan.End("takeover"))
            event.put("snippets", JSONArray(result.lines))
            if (includeImage) t.image?.let { image ->
                val out = ByteArrayOutputStream()
                if (image.compress(Bitmap.CompressFormat.JPEG, 68, out)) {
                    if (t.job.kind == "peek") {
                        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(out.toByteArray())
                        event.put("screenshot_ref", "sha256:" + hash.joinToString("") { "%02x".format(it) })
                    } else if (out.size() <= 440000) {
                        event.put("jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                    }
                }
            }
        }
        t.image = null
        t.outcome = null
        if (!send(t, event)) return
        task = null
        show(when (result.reason) {
            "observed", "inspected" -> "已提交可见摘要，未回复"
            "cart_verified" -> "已看到加购提示，未结算"
            "draft_verified" -> "草稿已填入，未发送"
            else -> "已暂停，请接管 · " + result.reason
        })
    }
}
