package ru.wrsassistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class WrsAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var isRunning = false

    // --- НАСТРОЙКИ СКОРОСТИ ---
    private val delayAfterClick = 150L
    private val delayAfterScroll = 300L
    private val delayTransition = 950L

    private val clickedButtons = mutableListOf<Pair<Rect, Long>>()
    private val answeredCards = mutableSetOf<String>()
    private var lastScreenHash = 0
    private var idleScrolls = 0

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!isRunning) {
            isRunning = true
            handler.post(stepRunnable)
        }
    }

    private val stepRunnable = object : Runnable {
        override fun run() {
            try {
                step()
            } catch (e: Exception) {
                Log.e("WRSAssistant", "Error in step", e)
                scheduleNext(delayTransition)
            }
        }
    }

    private fun step() {
        if (!isRunning) return
        val root = rootInActiveWindow ?: run {
            scheduleNext(delayTransition)
            return
        }

        if (isCategoriesScreen(root)) {
            if (findAndClickCategory(root)) {
                Log.d("WRSAssistant", "Выбрана категория")
                resetState()
                scheduleNext(delayTransition)
            } else {
                Log.d("WRSAssistant", "Листаем категории...")
                scrollDown(root)
                scheduleNext(delayAfterScroll)
            }
            return
        }

        if (clickFirstUncheckedYes(root)) {
            Log.d("WRSAssistant", "Нажато 'Да'. Ждем прогрузки рамки...")
            lastScreenHash = 0
            idleScrolls = 0
            scheduleNext(delayAfterClick)
            return
        }

        val currentHash = getScreenHash(root)
        if (currentHash == lastScreenHash) {
            idleScrolls++
        } else {
            idleScrolls = 0
            lastScreenHash = currentHash
        }

        if (idleScrolls >= 2) {
            if (hasPhotoError(root)) {
                Log.d("WRSAssistant", "Требуется фото. Пропускаем категорию.")
                if (findAndClickBackArrow(root)) {
                    resetState()
                    scheduleNext(delayTransition)
                    return
                }
            }

            if (findAndClickTextContains(root, "Сохранить") || findAndClickTextContains(root, "Завершить")) {
                Log.d("WRSAssistant", "Нажата кнопка Сохранить/Завершить")
                resetState()
                scheduleNext(delayTransition)
                return
            }

            Log.d("WRSAssistant", "Достигнут конец. Жмем Назад.")
            if (findAndClickBackArrow(root)) {
                resetState()
                scheduleNext(delayTransition)
                return
            }
            scheduleNext(delayTransition)
            return
        }

        Log.d("WRSAssistant", "Листаем вниз (поиск 'Да')...")
        scrollDown(root)
        scheduleNext(delayAfterScroll)
    }

    private fun resetState() {
        lastScreenHash = 0
        idleScrolls = 0
        clickedButtons.clear()
        answeredCards.clear()
    }

    private fun scheduleNext(delay: Long) {
        handler.removeCallbacks(stepRunnable)
        handler.postDelayed(stepRunnable, delay)
    }

    private fun clickFirstUncheckedYes(node: AccessibilityNodeInfo): Boolean {
        fun traverse(n: AccessibilityNodeInfo): Boolean {
            val text = n.text?.toString()?.trim()?.lowercase()
            val desc = n.contentDescription?.toString()?.trim()?.lowercase()

            if ((text == "да" || desc == "да") && n.isVisibleToUser) {
                if (isNodeCheckedStrict(n)) return false

                val cardText = getCardText(n)
                if (cardText != null && answeredCards.contains(cardText)) return false

                val bounds = Rect()
                n.getBoundsInScreen(bounds)
                val now = System.currentTimeMillis()
                clickedButtons.removeAll { now - it.second > 5000 }
                if (clickedButtons.any { it.first == bounds }) return false

                if (clickNodeOrAncestor(n)) {
                    if (cardText != null) answeredCards.add(cardText)
                    clickedButtons.add(Pair(bounds, now))
                    return true
                }
            }

            for (i in 0 until n.childCount) {
                val child = n.getChild(i) ?: continue
                if (traverse(child)) return true
            }
            return false
        }
        return traverse(node)
    }

    private fun isNodeCheckedStrict(node: AccessibilityNodeInfo): Boolean {
        if (node.isCheckable && node.isChecked) return true
        if (node.isSelected) return true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val state = node.stateDescription?.toString()?.lowercase()
            if (state != null && (state.contains("выбран") || state.contains("checked"))) return true
        }

        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        if (desc.contains("выбран") || desc.contains("checked")) return true

        return false
    }

    private fun getCardText(yesNode: AccessibilityNodeInfo): String? {
        var parent = yesNode.parent
        var depth = 0
        while (parent != null && depth < 7) {
            val texts = mutableListOf<String>()
            collectAllTexts(parent, texts)

            val yesCount = texts.count { it.trim().equals("Да", ignoreCase = true) }
            val noCount = texts.count { it.trim().equals("Нет", ignoreCase = true) }

            if (yesCount == 1 && noCount == 1) {
                val q = texts
                    .filter {
                        !it.trim().equals("Да", ignoreCase = true) &&
                                !it.trim().equals("Нет", ignoreCase = true) &&
                                !it.contains("Комментарий", ignoreCase = true) &&
                                !it.contains("/ 2000", ignoreCase = true) &&
                                !it.contains("необходимо", ignoreCase = true) &&
                                !it.contains("фотографию", ignoreCase = true) &&
                                !it.contains("фото", ignoreCase = true) &&
                                it.length > 5
                    }
                    .joinToString(" ")
                    .replace("\\s+".toRegex(), " ")
                    .trim()
                if (q.isNotEmpty()) return q
            }
            if (yesCount > 1) break

            parent = parent.parent
            depth++
        }
        return null
    }

    private fun collectAllTexts(node: AccessibilityNodeInfo, result: MutableList<String>) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectAllTexts(child, result)
        }
    }

    private fun hasPhotoError(root: AccessibilityNodeInfo): Boolean {
        var found = false
        fun traverse(n: AccessibilityNodeInfo) {
            val text = n.text?.toString()?.lowercase() ?: ""
            if (text.contains("необходимо") || text.contains("добавить фотографию") || text.contains("прикрепите фото")) {
                found = true
            }
            for (i in 0 until n.childCount) {
                val child = n.getChild(i) ?: continue
                traverse(child)
            }
        }
        traverse(root)
        return found
    }

    private fun isCategoriesScreen(root: AccessibilityNodeInfo): Boolean {
        var isCategories = false
        fun traverse(n: AccessibilityNodeInfo) {
            if (n.text?.toString()?.trim() == "Категории") isCategories = true
            for (i in 0 until n.childCount) {
                val child = n.getChild(i) ?: continue
                traverse(child)
            }
        }
        traverse(root)
        return isCategories
    }

    private fun findAndClickCategory(node: AccessibilityNodeInfo): Boolean {
        val text = node.text?.toString() ?: ""
        if (text.contains("Без ответа:", ignoreCase = true) || text.contains("Необходимо ответить", ignoreCase = true)) {
            if (text.contains("Без ответа: 0")) return false
            if (clickNodeOrAncestor(node)) return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (findAndClickCategory(child)) return true
        }
        return false
    }

    private fun findAndClickTextContains(node: AccessibilityNodeInfo, textToFind: String): Boolean {
        val text = node.text?.toString() ?: ""
        val desc = node.contentDescription?.toString() ?: ""
        if ((text.contains(textToFind, ignoreCase = true) || desc.contains(textToFind, ignoreCase = true))
            && node.isVisibleToUser) {
            if (clickNodeOrAncestor(node)) return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (findAndClickTextContains(child, textToFind)) return true
        }
        return false
    }

    private fun findAndClickBackArrow(node: AccessibilityNodeInfo): Boolean {
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        if ((desc.contains("назад") || desc.contains("navigate up") || desc.contains("back")) && node.isClickable) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (findAndClickBackArrow(child)) return true
        }
        return false
    }

    private fun clickNodeOrAncestor(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.isEnabled) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        var parent = node.parent
        var depth = 0
        while (parent != null && depth < 5) {
            if (parent.isClickable && parent.isEnabled) {
                if (parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            parent = parent.parent
            depth++
        }
        return false
    }

    private fun getScreenHash(root: AccessibilityNodeInfo): Int {
        val sb = StringBuilder()
        fun traverse(n: AccessibilityNodeInfo) {
            val text = n.text?.toString() ?: ""
            val desc = n.contentDescription?.toString() ?: ""
            val rect = Rect()
            n.getBoundsInScreen(rect)
            if (text.isNotEmpty() || desc.isNotEmpty()) {
                sb.append(text).append(desc).append(rect.top)
            }
            for (i in 0 until n.childCount) {
                val child = n.getChild(i) ?: continue
                traverse(child)
            }
        }
        traverse(root)
        return sb.toString().hashCode()
    }

    private fun scrollDown(root: AccessibilityNodeInfo): Boolean {
        if (scrollForwardRecursive(root)) return true
        return swipeUpGentle()
    }

    private fun scrollForwardRecursive(node: AccessibilityNodeInfo): Boolean {
        if (node.isScrollable && node.isEnabled) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (scrollForwardRecursive(child)) return true
        }
        return false
    }

    private fun swipeUpGentle(): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val path = Path().apply {
            moveTo(w / 2f, h * 0.70f)
            lineTo(w / 2f, h * 0.40f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 300)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    override fun onInterrupt() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}