package dev.muse.hand

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo as Node

class Hand : AccessibilityService() {
    companion object {
        var instance: Hand? = null
            private set
    }
    private val ui = Handler(Looper.getMainLooper())
    override fun onServiceConnected() { instance = this; Link.refresh?.invoke() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() {
        Link.current?.let { link -> link.task?.let { link.finish(it, Plan.End("takeover")) } }
    }
    override fun onDestroy() {
        instance = null
        ui.removeCallbacksAndMessages(null)
        onInterrupt()
        Link.refresh?.invoke()
        super.onDestroy()
    }

    fun start(link: Link, t: Session) {
        val launch = packageManager.getLaunchIntentForPackage(t.job.app)
            ?: return link.finish(t, Plan.End("unavailable"))
        if (launch.component?.packageName != t.job.app || !link.step(t, "open_app")) return
        try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            schedule(link, t, 1200, 0)
        } catch (_: Exception) {
            link.finish(t, Plan.End("unavailable"))
        }
    }

    private fun schedule(link: Link, t: Session, ms: Long, retry: Int) {
        ui.postDelayed({
            if (link.task === t && t.phase == "running") {
                runCatching { observe(link, t, retry) }.onFailure {
                    link.finish(t, Plan.End("action_failed"))
                }
            }
        }, ms)
    }

    private class Frame {
        val nodes = mutableListOf<Node>()
        val cells = mutableListOf<Cell>()
        var blocked = false
        var truncated = false
        fun walk(node: Node, app: String, parent: Int = -1, depth: Int = 0) {
            if (blocked || truncated) return
            if (depth > 40 || nodes.size >= 500 || node.childCount > 500) {
                truncated = true
                return
            }
            if (node.packageName?.toString() != app) { blocked = true; return }
            val id = nodes.size
            nodes.add(node)
            if (node.isVisibleToUser) {
                val text = node.text?.toString().orEmpty()
                val desc = node.contentDescription?.toString().orEmpty().trim()
                val hint = node.hintText?.toString()?.trim().orEmpty().ifEmpty { desc }
                if (node.isPassword || blockedPage.containsMatchIn(text + desc + hint)) {
                    blocked = true
                    return
                }
                val box = Rect().also { node.getBoundsInScreen(it) }
                val label = if (node.isEditable) text else text.trim().ifEmpty { desc }
                val clickable = node.isClickable && node.isEnabled && !unsafe.containsMatchIn(desc)
                if (!box.isEmpty) cells.add(Cell(id, label, hint, node.isEditable && node.isEnabled,
                    text.isEmpty() || node.isShowingHintText, clickable, node.isSelected,
                    parent, box.top, box.left))
            }
            for (i in 0 until node.childCount) {
                if (blocked || truncated) break
                node.getChild(i)?.let { walk(it, app, id, depth + 1) }
            }
        }
    }

    private fun observe(link: Link, t: Session, retry: Int) {
        if (!link.valid(t)) return link.finish(t, Plan.End("takeover"))
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != t.job.app) {
            if (root == null && retry < 2 && link.step(t, "wait")) {
                schedule(link, t, 600, retry + 1)
                return
            }
            return link.finish(t, Plan.End("wrong_app"))
        }
        val frame = Frame().apply { walk(root, t.job.app) }
        if (frame.blocked) return link.finish(t, Plan.End("sensitive"))
        if (frame.truncated) return link.finish(t, Plan.End("ambiguous"))
        val plan = t.policy.decide(frame.cells)
        if (plan is Plan.End) {
            if (plan.reason in setOf("not_found", "not_verified") && retry < 2) {
                if (link.step(t, "wait")) schedule(link, t, 850, retry + 1)
                return
            }
            if (t.imageRequested && plan.reason in setOf("not_found", "not_verified", "inspected", "observed", "cart_verified")) {
                capture(link, t, root.windowId, plan)
            } else link.review(t, plan, null)
            return
        }
        val cell = when (plan) {
            is Plan.Fill -> plan.cell
            is Plan.Click -> plan.cell
            else -> return
        }
        val node = frame.nodes[cell.id]
        // Re-read the active window and compare the entire decision before acting.
        val live = rootInActiveWindow
        if (live == null || live.windowId != root.windowId || live.packageName?.toString() != t.job.app)
            return link.finish(t, Plan.End("page_changed"))
        val fresh = Frame().apply { walk(live, t.job.app) }
        if (fresh.blocked || fresh.truncated || t.policy.decide(fresh.cells) != plan ||
            fresh.nodes.getOrNull(cell.id) != node || !node.refresh() || !node.isVisibleToUser ||
            node.isPassword || !node.isEnabled || node.packageName?.toString() != t.job.app ||
            (node.text?.toString()?.trim().orEmpty().ifEmpty { node.contentDescription?.toString().orEmpty().trim() }
                    != cell.label && plan is Plan.Click))
            return link.finish(t, Plan.End("page_changed"))
        val success = when (plan) {
            is Plan.Click -> {
                if (!node.isClickable || unsafe.containsMatchIn(node.contentDescription?.toString().orEmpty()))
                    return link.finish(t, Plan.End("page_changed"))
                if (!link.step(t, "tap")) return
                t.policy.stage = plan.next
                node.performAction(Node.ACTION_CLICK)
            }
            is Plan.Fill -> {
                if (!node.isEditable || (!node.isShowingHintText && !node.text.isNullOrEmpty()))
                    return link.finish(t, Plan.End("page_changed"))
                if (!link.step(t, "input_text")) return
                t.policy.stage = plan.next
                node.performAction(Node.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t.job.value)
                })
            }
            else -> false
        }
        if (!success) return link.finish(t, Plan.End("action_failed"))
        schedule(link, t, if (t.policy.stage == "added") 550 else 950, 0)
    }

    private fun capture(link: Link, t: Session, window: Int, result: Plan.End) {
        if (!link.valid(t) || rootInActiveWindow?.windowId != window)
            return link.finish(t, Plan.End("page_changed"))
        takeScreenshotOfWindow(window, mainExecutor, object : TakeScreenshotCallback {
            override fun onFailure(errorCode: Int) { link.review(t, result, null) }
            override fun onSuccess(screenshot: ScreenshotResult) {
                screenshot.hardwareBuffer.use { buffer ->
                    if (!link.valid(t) || rootInActiveWindow?.windowId != window)
                        return link.finish(t, Plan.End("page_changed"))
                    val bitmap = runCatching {
                        val source = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace) ?: return@runCatching null
                        val scale = minOf(1.0, 1280.0 / maxOf(source.width, source.height))
                        val resized = Bitmap.createScaledBitmap(source, (source.width * scale).toInt(),
                            (source.height * scale).toInt(), true)
                        resized.copy(Bitmap.Config.ARGB_8888, false)
                    }.getOrNull()
                    link.review(t, result, bitmap)
                }
            }
        })
    }
}
