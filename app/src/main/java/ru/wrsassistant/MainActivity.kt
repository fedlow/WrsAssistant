package ru.wrsassistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 36)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "WRS Assistant 0.1"
            textSize = 25f
        }
        val info = TextView(this).apply {
            text = "\nПомощник распознаёт экран WRS. Он не выставляет ответы автоматически.\n\n" +
                "После проверки оборудования можно отдельно подтвердить найденный ответ «Да».\n" +
                "Непроверенные пункты оставляйте без ответа."
            textSize = 16f
        }
        val settings = Button(this).apply {
            text = "Открыть специальные возможности"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val note = TextView(this).apply {
            text = "\nВ настройках включите службу «WRS Assistant — помощь при заполнении», " +
                "затем вернитесь в WRS."
            textSize = 14f
        }
        layout.addView(title)
        layout.addView(info)
        layout.addView(settings)
        layout.addView(note)
        setContentView(layout)
    }
}
