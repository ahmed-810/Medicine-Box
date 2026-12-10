package com.example.medicinebox

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// ======================= بيانات الأدوية =======================

/** instruction: 0 بدون، 1 قبل الأكل، 2 بعد الأكل. slot: -1 غير مربوط، أو رقم الخانة 0..3 */
data class Medicine(
    val id: Long,
    val name: String,
    val dose: String = "",
    val instruction: Int = 0,
    val slot: Int = -1,
    val pillsLeft: Int = 0,
    val perDose: Int = 1,
    val lowDays: Int = 3
)

object MedStore {

    val items = mutableStateListOf<Medicine>()
    private var loaded = false

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_meds", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true

        val raw = prefs(ctx).getString("list", null) ?: return

        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(
                    Medicine(
                        id = o.getLong("id"),
                        name = o.getString("name"),
                        dose = o.optString("dose", ""),
                        instruction = o.optInt("instruction", 0),
                        slot = o.optInt("slot", -1),
                        pillsLeft = o.optInt("pillsLeft", 0),
                        perDose = o.optInt("perDose", 1).coerceAtLeast(1),
                        lowDays = o.optInt("lowDays", 3)
                    )
                )
            }
        }
    }

    private fun persist(ctx: Context) {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id).put("name", m.name).put("dose", m.dose)
                    .put("instruction", m.instruction).put("slot", m.slot)
                    .put("pillsLeft", m.pillsLeft).put("perDose", m.perDose)
                    .put("lowDays", m.lowDays)
            )
        }
        prefs(ctx).edit().putString("list", arr.toString()).apply()
    }

    fun upsert(ctx: Context, m: Medicine) {
        val i = items.indexOfFirst { it.id == m.id }
        if (i >= 0) items[i] = m else items.add(m)
        persist(ctx)
    }

    fun delete(ctx: Context, id: Long) {
        items.removeAll { it.id == id }
        persist(ctx)
    }

    /** كل الأدوية المربوطة بخانة (0..3) */
    fun forSlot(slot: Int): List<Medicine> = items.filter { it.slot == slot }

    fun namesForSlot(slot: Int): String =
        forSlot(slot).joinToString(" • ") { it.name }

    /** بيتنادى لما الصندوق يبلّغ إن الجرعة اتاخدت: بينقّص الحبوب وبيبعت تنبيه لو قربت تخلص */
    fun onTaken(ctx: Context, doseNumber: Int) {
        val slot = doseNumber - 1
        var changed = false

        forSlot(slot).forEach { m ->
            val left = (m.pillsLeft - m.perDose).coerceAtLeast(0)
            if (left != m.pillsLeft) {
                val updated = m.copy(pillsLeft = left)
                val i = items.indexOfFirst { it.id == m.id }
                if (i >= 0) items[i] = updated
                changed = true
                checkLowStock(ctx, updated)
            }
        }

        if (changed) persist(ctx)
    }

    private fun checkLowStock(ctx: Context, m: Medicine) {
        if (m.slot < 0) return

        val daysLeft = m.pillsLeft / m.perDose
        val today = System.currentTimeMillis() / 86_400_000L
        val key = "notified_" + m.id
        val p = prefs(ctx)

        if (m.pillsLeft <= 0) {
            if (p.getLong(key, -1L) != today) {
                p.edit().putLong(key, today).apply()
                Notifier.notifyAlert(
                    ctx, 3200 + (m.id % 800).toInt(),
                    ctx.tr(R.string.low_stock_title),
                    ctx.tr(R.string.out_stock_text, m.name)
                )
            }
        } else if (daysLeft <= m.lowDays && p.getLong(key, -1L) != today) {
            p.edit().putLong(key, today).apply()
            Notifier.notifyAlert(
                ctx, 3200 + (m.id % 800).toInt(),
                ctx.tr(R.string.low_stock_title),
                ctx.tr(R.string.low_stock_text, m.name, daysLeft.toString())
            )
        }
    }
}

// ======================= شاشة أدويتي =======================

@Composable
fun MedsScreen(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    var editing by remember { mutableStateOf<Medicine?>(null) }

    BackHandler { onClose() }

    Box(Modifier.fillMaxSize().background(k.bg).statusBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.meds_title),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.action_close), color = k.accent)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (MedStore.items.isEmpty()) {
                    item {
                        Text(stringResource(R.string.meds_empty), color = k.muted, fontSize = 14.sp)
                    }
                }

                items(MedStore.items.toList(), key = { it.id }) { m ->
                    MedCard(m) { editing = m }
                }
            }

            Box(Modifier.padding(16.dp)) {
                PrimaryButton(
                    text = stringResource(R.string.meds_add),
                    onClick = { editing = Medicine(id = System.currentTimeMillis(), name = "") },
                    gold = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    editing?.let { m ->
        MedEditDialog(
            initial = m,
            isNew = MedStore.items.none { it.id == m.id },
            onDismiss = { editing = null },
            onSave = { MedStore.upsert(ctx, it); editing = null },
            onDelete = { MedStore.delete(ctx, m.id); editing = null }
        )
    }
}

@Composable
private fun MedCard(m: Medicine, onClick: () -> Unit) {
    val k = LocalKhafagy.current

    KCard(Modifier.clickable { onClick() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = k.text)
                    val sub = listOfNotNull(
                        m.dose.takeIf { it.isNotBlank() },
                        when (m.instruction) {
                            1 -> stringResource(R.string.instr_before)
                            2 -> stringResource(R.string.instr_after)
                            else -> null
                        }
                    ).joinToString(" • ")
                    if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = k.muted)
                }
            }

            Spacer(Modifier.height(6.dp))

            Text(
                if (m.slot >= 0) stringResource(R.string.dose_n, (m.slot + 1).toString())
                else stringResource(R.string.slot_none),
                fontSize = 13.sp,
                color = k.ink2
            )

            val low = m.slot >= 0 && m.pillsLeft / m.perDose <= m.lowDays
            Text(
                stringResource(R.string.pills_left, m.pillsLeft.toString()),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (low) k.gold else k.text
            )
        }
    }
}

@Composable
private fun MedEditDialog(
    initial: Medicine,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (Medicine) -> Unit,
    onDelete: () -> Unit
) {
    val k = LocalKhafagy.current

    var name by remember { mutableStateOf(initial.name) }
    var dose by remember { mutableStateOf(initial.dose) }
    var pills by remember { mutableStateOf(if (isNew) "" else initial.pillsLeft.toString()) }
    var per by remember { mutableStateOf(initial.perDose.toString()) }
    var low by remember { mutableStateOf(initial.lowDays.toString()) }
    var instr by remember { mutableStateOf(initial.instruction) }
    var slot by remember { mutableStateOf(initial.slot) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = k.text,
        unfocusedTextColor = k.text,
        focusedBorderColor = k.accent,
        unfocusedBorderColor = k.line,
        focusedLabelColor = k.accent,
        unfocusedLabelColor = k.muted,
        cursorColor = k.accent
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = k.surface,
        title = {
            Text(
                stringResource(if (isNew) R.string.meds_add else R.string.meds_edit),
                color = k.text,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(stringResource(R.string.f_name)) },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dose, onValueChange = { dose = it },
                    label = { Text(stringResource(R.string.f_dose)) },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth()
                )

                Text(stringResource(R.string.f_instruction), color = k.ink2, fontSize = 13.sp)
                ChipRow(
                    options = listOf(0, 1, 2),
                    selected = instr,
                    label = {
                        stringResource(
                            when (it) {
                                1 -> R.string.instr_before
                                2 -> R.string.instr_after
                                else -> R.string.instr_none
                            }
                        )
                    }
                ) { instr = it }

                Text(stringResource(R.string.f_slot), color = k.ink2, fontSize = 13.sp)
                ChipRow(
                    options = listOf(-1, 0, 1, 2, 3),
                    selected = slot,
                    label = { if (it < 0) stringResource(R.string.slot_none) else (it + 1).toString() }
                ) { slot = it }

                val num = KeyboardOptions(keyboardType = KeyboardType.Number)
                OutlinedTextField(
                    value = pills, onValueChange = { pills = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.f_pills_left)) },
                    singleLine = true, keyboardOptions = num, colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = per, onValueChange = { per = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.f_per_dose)) },
                    singleLine = true, keyboardOptions = num, colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = low, onValueChange = { low = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.f_low_days)) },
                    singleLine = true, keyboardOptions = num, colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            dose = dose.trim(),
                            instruction = instr,
                            slot = slot,
                            pillsLeft = pills.toIntOrNull() ?: 0,
                            perDose = (per.toIntOrNull() ?: 1).coerceAtLeast(1),
                            lowDays = low.toIntOrNull() ?: 3
                        )
                    )
                }
            ) { Text(stringResource(R.string.action_save), color = k.accent) }
        },
        dismissButton = {
            Row {
                if (!isNew) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.action_delete), color = k.gold)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), color = k.muted)
                }
            }
        }
    )
}

@Composable
private fun ChipRow(
    options: List<Int>,
    selected: Int,
    label: @Composable (Int) -> String,
    onSelect: (Int) -> Unit
) {
    val k = LocalKhafagy.current

    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { v ->
            val on = v == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) k.accent else k.surface2)
                    .clickable { onSelect(v) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    label(v),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) k.onAccent else k.ink2
                )
            }
        }
    }
}
