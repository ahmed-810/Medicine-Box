package com.example.medicinebox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 8.17 — قراءة الروشتة بالكاميرا/المعرض كمسودة.
 * ML Kit بيقرأ النص على الموبايل، وبنطابق الأسماء مع قاعدة الأدوية المصرية.
 * مفيش حاجة بتتحفظ من نفسها: إنت اللي بتراجع وتختار، والأدوية بتتضاف من غير ميعاد لحد ما تحدده.
 * القراءة ممكن تغلط في خط اليد، فراجع كل اسم.
 */
@Composable
fun RxDialog(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val hits = remember { mutableStateListOf<DrugHit>() }
    val picked = remember { mutableStateListOf<Int>() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                DrugDb.load(ctx)
                val text = BoxReader.readText(ctx, uri)
                DrugDb.matchText(ctx, text, 12)
            }
            hits.clear(); hits.addAll(found)
            picked.clear()
            busy = false; done = true
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = k.surface,
        title = { Text(stringResource(R.string.rx_title), color = k.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.rx_hint), color = k.muted, fontSize = 13.sp)
                if (!done) {
                    PrimaryButton(
                        text = stringResource(if (busy) R.string.rx_reading else R.string.rx_pick),
                        onClick = { if (!busy) picker.launch("image/*") },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (hits.isEmpty()) {
                    Text(stringResource(R.string.rx_none), color = k.gold, fontSize = 14.sp)
                } else {
                    hits.forEachIndexed { i, h ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = i in picked,
                                onCheckedChange = { if (it) picked.add(i) else picked.remove(i); Sfx.toggle(ctx) },
                                colors = CheckboxDefaults.colors(checkedColor = k.accent)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(h.nameEn.ifBlank { h.nameAr }, color = k.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                if (h.sci.isNotBlank()) Text(h.sci, color = k.muted, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.rx_review), color = k.gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            if (done && hits.isNotEmpty()) KTextButton(onClick = {
                val base = System.currentTimeMillis()
                picked.sorted().forEachIndexed { n, i ->
                    val h = hits[i]
                    MedStore.upsert(ctx, Medicine(id = base + n, name = h.nameEn.ifBlank { h.nameAr }, ingredient = h.sci))
                }
                Sfx.saved(ctx)
                onClose()
            }) { Text(stringResource(R.string.rx_add), color = k.gold, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            KTextButton(onClick = onClose) { Text(stringResource(R.string.auth_cancel), color = k.text) }
        }
    )
}
