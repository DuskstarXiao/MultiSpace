package com.multispace.app.features

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multispace.app.ui.MainActivity

enum class CamouflageMode(val aliasClassName: String, val title: String, val desc: String) {
    DEFAULT("com.multispace.app.AliasDefault", "默认图标 (MultiSpace)", "正常显示多开空间图标"),
    CALCULATOR("com.multispace.app.AliasCalculator", "计算器真伪装", "桌面显示为「计算器」，输入暗号后按 = 解锁进入"),
    NOTES("com.multispace.app.AliasNotes", "极简笔记图标", "将桌面图标与名称替换为「极简笔记」"),
    WEATHER("com.multispace.app.AliasWeather", "今日天气图标", "将桌面图标与名称替换为「今日天气」")
}

object CamouflageManager {
    private const val PREFS = "ms_camo_prefs"
    private const val KEY_MODE = "camo_mode"
    private const val KEY_SECRET = "calc_secret"

    fun getCurrentMode(context: Context): CamouflageMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, CamouflageMode.DEFAULT.name)
        return CamouflageMode.entries.firstOrNull { it.name == name } ?: CamouflageMode.DEFAULT
    }

    fun getSecretCode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SECRET, "123456") ?: "123456"

    fun setSecretCode(context: Context, code: String) {
        if (code.isNotBlank()) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SECRET, code).apply()
        }
    }

    fun applyMode(context: Context, target: CamouflageMode) {
        val pm = context.packageManager
        for (mode in CamouflageMode.entries) {
            val state = if (mode == target) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, mode.aliasClassName),
                state,
                PackageManager.DONT_KILL_APP
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, target.name)
            .apply()
    }
}

/**
 * Fully functional real calculator disguise shell.
 * Typing the secret passcode (default: 123456) and tapping '=' unlocks the real MultiSpace MainActivity.
 */
class FakeCalculatorActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val secretCode = CamouflageManager.getSecretCode(this)

        setContent {
            MaterialTheme {
                var display by remember { mutableStateOf("0") }
                var operand1 by remember { mutableStateOf<Double?>(null) }
                var operator by remember { mutableStateOf<String?>(null) }
                var resetNext by remember { mutableStateOf(false) }

                fun onPress(key: String) {
                    when (key) {
                        "C" -> {
                            display = "0"
                            operand1 = null
                            operator = null
                            resetNext = false
                        }
                        "⌫" -> {
                            display = if (display.length > 1) display.dropLast(1) else "0"
                        }
                        "+", "-", "×", "÷" -> {
                            operand1 = display.toDoubleOrNull() ?: 0.0
                            operator = key
                            resetNext = true
                        }
                        "=" -> {
                            if (display == secretCode) {
                                startActivity(Intent(this@FakeCalculatorActivity, MainActivity::class.java))
                                finish()
                                return
                            }
                            val a = operand1 ?: return
                            val b = display.toDoubleOrNull() ?: 0.0
                            val res = when (operator) {
                                "+" -> a + b
                                "-" -> a - b
                                "×" -> a * b
                                "÷" -> if (b != 0.0) a / b else Double.NaN
                                else -> b
                            }
                            display = if (res.isNaN()) "错误"
                            else if (res == res.toLong().toDouble()) res.toLong().toString()
                            else "%.6f".format(res).trimEnd('0').trimEnd('.')
                            operand1 = null
                            operator = null
                            resetNext = true
                        }
                        else -> {
                            display = when {
                                resetNext || display == "0" -> {
                                    resetNext = false
                                    if (key == ".") "0." else key
                                }
                                key == "." && display.contains(".") -> display
                                else -> display + key
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0B1120))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Text(
                        text = operator?.let { "${operand1?.toString()?.removeSuffix(".0")} $it" } ?: "",
                        color = Color(0xFF64748B),
                        fontSize = 20.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                    )
                    Text(
                        text = display,
                        color = Color.White,
                        fontSize = 54.sp,
                        fontWeight = FontWeight.Light,
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp)
                    )
                    Spacer(Modifier.height(12.dp))

                    val keypad = listOf(
                        listOf("C", "⌫", "÷", "×"),
                        listOf("7", "8", "9", "-"),
                        listOf("4", "5", "6", "+"),
                        listOf("1", "2", "3", "="),
                        listOf("0", ".", "")
                    )
                    keypad.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            row.filter { it.isNotEmpty() }.forEach { label ->
                                val isOp = label in setOf("+", "-", "×", "÷", "=", "C", "⌫")
                                val bg = when (label) {
                                    "=" -> Color(0xFF2563EB)
                                    "C", "⌫" -> Color(0xFF334155)
                                    "+", "-", "×", "÷" -> Color(0xFF1E293B)
                                    else -> Color(0xFF172033)
                                }
                                Button(
                                    onClick = { onPress(label) },
                                    modifier = Modifier
                                        .weight(if (label == "0") 2f else 1f)
                                        .height(72.dp),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = bg,
                                        contentColor = if (isOp) Color(0xFF38BDF8) else Color.White
                                    )
                                ) {
                                    Text(label, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
