package com.example.medicinebox

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * سجل الموافقات (9.8): كل موافقة أو سحب موافقة بتتسجل بتاريخها على الجهاز بس.
 * الأنواع: sync (المزامنة)، caregiver (مقدّم الرعاية)، symptoms (الأعراض الجانبية).
 */
object ConsentLog {
    const val SYNC = "sync"
    const val CAREGIVER = "caregiver"
    const val SYMPTOMS = "symptoms"
    private const val MAX = 100

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("khafagy_consents", Context.MODE_PRIVATE)

    private fun load(ctx: Context): JSONArray =
        runCatching { JSONArray(p(ctx).getString("log", "[]")) }.getOrDefault(JSONArray())

    /** آخر حالة معروفة للنوع ده (true = موافق حاليًا) */
    fun granted(ctx: Context, kind: String): Boolean {
        val a = load(ctx)
        for (i in a.length() - 1 downTo 0) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optString("k") == kind) return o.optBoolean("g")
        }
        return false
    }

    fun record(ctx: Context, kind: String, granted: Boolean) {
        val a = load(ctx)
        a.put(JSONObject().put("k", kind).put("g", granted).put("t", System.currentTimeMillis()))
        val trimmed = JSONArray()
        for (i in maxOf(0, a.length() - MAX) until a.length()) trimmed.put(a.get(i))
        p(ctx).edit().putString("log", trimmed.toString()).apply()
    }

    data class Entry(val kind: String, val granted: Boolean, val time: Long)

    /** الأحدث الأول */
    fun entries(ctx: Context): List<Entry> {
        val a = load(ctx)
        return (a.length() - 1 downTo 0).mapNotNull { i ->
            a.optJSONObject(i)?.let { Entry(it.optString("k"), it.optBoolean("g"), it.optLong("t")) }
        }
    }
}

private fun kindName(kind: String) = when (kind) {
    ConsentLog.SYNC -> R.string.cs_sync
    ConsentLog.CAREGIVER -> R.string.cs_caregiver
    else -> R.string.cs_symptoms
}

/** حوار موافقة صريحة عام: بيشرح إيه البيانات ومين بيشوفها وإزاي تسحب الموافقة */
@Composable
fun ConsentDialog(
    title: Int, what: Int, who: Int, control: Int,
    onResult: (Boolean) -> Unit
) {
    val k = LocalKhafagy.current
    AlertDialog(
        onDismissRequest = { onResult(false) },
        containerColor = k.surface,
        title = { Text(stringResource(title), color = k.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(what), color = k.text, fontSize = 14.sp)
                Text(stringResource(who), color = k.text, fontSize = 14.sp)
                Text(stringResource(control), color = k.muted, fontSize = 13.sp)
            }
        },
        confirmButton = {
            KTextButton(onClick = { onResult(true) }) {
                Text(stringResource(R.string.cs_agree), color = k.gold, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            KTextButton(onClick = { onResult(false) }) {
                Text(stringResource(R.string.cs_decline), color = k.text)
            }
        }
    )
}

/** موافقة مقدّم الرعاية: قبل إنشاء كود دعوة. بيتنادى [onGranted] بعد الموافقة. */
@Composable
fun CaregiverConsent(onResult: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    ConsentDialog(R.string.cgc_title, R.string.cgc_what, R.string.cgc_who, R.string.cgc_control) { yes ->
        ConsentLog.record(ctx, ConsentLog.CAREGIVER, yes)
        onResult(yes)
    }
}

/** تسجيل الأعراض الجانبية: بتسأل عن الموافقة أول مرة بس (أو بعد سحبها) وبعدين بتفتح حوار الأعراض */
@Composable
fun SymptomGate(medNames: String, onDone: (saved: Boolean) -> Unit) {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(ConsentLog.granted(ctx, ConsentLog.SYMPTOMS)) }
    if (ok) {
        SymptomDialog(medNames, onDone)
    } else {
        ConsentDialog(R.string.syc_title, R.string.syc_what, R.string.syc_who, R.string.syc_control) { yes ->
            ConsentLog.record(ctx, ConsentLog.SYMPTOMS, yes)
            if (yes) ok = true else onDone(false)
        }
    }
}

/** شاشة "سجل الموافقات": الحالة الحالية مع إمكانية السحب + تاريخ كل تغيير */
@Composable
fun ConsentCenterDialog(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val df = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = k.surface,
        title = { Text(stringResource(R.string.cs_log_title), color = k.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.cs_note), color = k.muted, fontSize = 12.sp)
                androidx.compose.runtime.key(tick) {
                    // المزامنة بتتحكم فيها من مفتاحها، فبنعرضها للقراءة بس
                    listOf(ConsentLog.SYNC, ConsentLog.CAREGIVER, ConsentLog.SYMPTOMS).forEach { kind ->
                        val on = if (kind == ConsentLog.SYNC) CloudSync.enabled else ConsentLog.granted(ctx, kind)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(kindName(kind)), color = k.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(stringResource(if (on) R.string.cs_on else R.string.cs_off), color = if (on) k.gold else k.muted, fontSize = 12.sp)
                            }
                            if (kind != ConsentLog.SYNC && on) {
                                KTextButton(onClick = { ConsentLog.record(ctx, kind, false); tick++ }) {
                                    Text(stringResource(R.string.cs_withdraw), color = k.gold, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    val list = ConsentLog.entries(ctx)
                    if (list.isEmpty()) {
                        Text(stringResource(R.string.cs_empty), color = k.muted, fontSize = 13.sp)
                    } else {
                        list.take(30).forEach { e ->
                            Text(
                                df.format(java.util.Date(e.time)) + " • " + stringResource(kindName(e.kind)) + " • " +
                                    stringResource(if (e.granted) R.string.cs_ev_yes else R.string.cs_ev_no),
                                color = k.ink2, fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { KTextButton(onClick = onClose) { Text(stringResource(R.string.x_close), color = k.gold, fontWeight = FontWeight.Bold) } }
    )
}
