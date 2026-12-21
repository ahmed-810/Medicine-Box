package com.example.medicinebox

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * 7.2 — تسجيل الأعراض الجانبية بعد الجرعة.
 * بيانات صحية: بتتخزّن على الجهاز بس (مش بتتزامن مع السحابة ولا بتتبعت لمقدم الرعاية)،
 * وبتظهر في تقرير الدكتور. الشخص هو اللي بيختار الأعراض، والتطبيق مش بيفسّرها.
 */
object SymptomStore {
    /** أسماء الأعراض (ترتيب الأرقام ثابت لأنها متخزنة بالكود) */
    val labels = intArrayOf(
        R.string.sym_0, R.string.sym_1, R.string.sym_2, R.string.sym_3,
        R.string.sym_4, R.string.sym_5, R.string.sym_6, R.string.sym_7
    )

    class Entry(val time: Long, val codes: List<Int>, val meds: String, val note: String)

    private const val MAX = 300

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_symptoms", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Entry> = runCatching {
        val arr = JSONArray(prefs(ctx).getString("list", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val c = o.getJSONArray("c")
            Entry(o.getLong("t"), (0 until c.length()).map { c.getInt(it) }, o.optString("m"), o.optString("n"))
        }
    }.getOrDefault(emptyList())

    fun add(ctx: Context, codes: List<Int>, meds: String, note: String) {
        if (codes.isEmpty() && note.isBlank()) return
        val list = all(ctx).toMutableList()
        list.add(Entry(System.currentTimeMillis(), codes, meds, note.trim().take(200)))
        val trimmed = list.takeLast(MAX)
        val arr = JSONArray()
        trimmed.forEach { e ->
            arr.put(
                JSONObject().put("t", e.time).put("c", JSONArray(e.codes)).put("m", e.meds).put("n", e.note)
            )
        }
        prefs(ctx).edit().putString("list", arr.toString()).apply()
    }

    fun clear(ctx: Context) = prefs(ctx).edit().remove("list").apply()

    /** عدد كل عرض وآخر مرة اتسجّل فيها، لآخر [days] يوم (الأكتر تكرارًا الأول) */
    fun summary(ctx: Context, days: Int = 30): List<Triple<Int, Int, Long>> {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val recent = all(ctx).filter { it.time >= since }
        return recent.flatMap { e -> e.codes.map { it to e.time } }
            .groupBy({ it.first }, { it.second })
            .map { (code, times) -> Triple(code, times.size, times.max()) }
            .sortedByDescending { it.second }
    }
}

@Composable
fun SymptomDialog(medNames: String, onDone: (saved: Boolean) -> Unit) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val picked = remember { mutableStateListOf<Int>() }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text(stringResource(R.string.sx_title), color = k.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(stringResource(R.string.sx_hint), color = k.muted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                SymptomStore.labels.forEachIndexed { i, res ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = i in picked,
                            onCheckedChange = { if (it) picked.add(i) else picked.remove(i); Sfx.toggle(ctx) },
                            colors = CheckboxDefaults.colors(checkedColor = k.accent)
                        )
                        Text(stringResource(res), color = k.text, fontSize = 15.sp)
                    }
                }
                OutlinedTextField(
                    value = note, onValueChange = { note = it.take(200) },
                    label = { Text(stringResource(R.string.sx_note)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.sx_warn), color = k.gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            KTextButton(onClick = {
                SymptomStore.add(ctx, picked.toList(), medNames, note)
                onDone(picked.isNotEmpty() || note.isNotBlank())
            }) { Text(stringResource(R.string.sx_save), color = k.gold) }
        },
        dismissButton = {
            KTextButton(onClick = { onDone(false) }) { Text(stringResource(R.string.dg_cancel), color = k.accent) }
        },
        containerColor = k.surface
    )
}
