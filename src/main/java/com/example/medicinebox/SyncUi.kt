package com.example.medicinebox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** حوار الموافقة على المزامنة (أول مرة) وحوار تعارض الأدوية (موبايل جديد عليه أدوية) */
@Composable
fun SyncDialogs() {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current

    if (CloudSync.consentNeeded) {
        AlertDialog(
            onDismissRequest = {},   // لازم يختار، مفيش قفل بالضغط بره
            containerColor = k.surface,
            title = { Text(stringResource(R.string.sync_consent_title), color = k.text, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.sync_consent_what), color = k.text, fontSize = 14.sp)
                    Text(stringResource(R.string.sync_consent_who), color = k.text, fontSize = 14.sp)
                    Text(stringResource(R.string.sync_consent_control), color = k.muted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                KTextButton(onClick = { CloudSync.setConsent(ctx, true) }) {
                    Text(stringResource(R.string.sync_consent_yes), color = k.gold, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                KTextButton(onClick = { CloudSync.setConsent(ctx, false) }) {
                    Text(stringResource(R.string.sync_consent_no), color = k.text)
                }
            }
        )
    }

    if (CloudSync.conflict != null) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = k.surface,
            title = { Text(stringResource(R.string.sync_conflict_title), color = k.text, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.sync_conflict_body), color = k.text, fontSize = 14.sp) },
            confirmButton = {
                KTextButton(onClick = { CloudSync.resolveConflict(ctx, useCloud = true) }) {
                    Text(stringResource(R.string.sync_conflict_cloud), color = k.gold, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                KTextButton(onClick = { CloudSync.resolveConflict(ctx, useCloud = false) }) {
                    Text(stringResource(R.string.sync_conflict_phone), color = k.text)
                }
            }
        )
    }
}
