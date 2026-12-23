package com.example.medicinebox

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

// =====================================================================
// صفحة البروفايل: صورتك واسمك وإنجازاتك. كله على جهازك بس.
// =====================================================================

object ProfileStore {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("khafagy_profile", Context.MODE_PRIVATE)
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "profile_photo.jpg")

    /** بيزيد مع أي تغيير عشان الصفحة تتحدّث */
    var version by mutableIntStateOf(0)
        private set

    fun name(ctx: Context): String = p(ctx).getString("name", "") ?: ""
    fun bio(ctx: Context): String = p(ctx).getString("bio", "") ?: ""

    fun set(ctx: Context, name: String, bio: String) {
        p(ctx).edit().putString("name", name.trim().take(30)).putString("bio", bio.trim().take(80)).apply()
        version++
    }

    fun hasPhoto(ctx: Context) = file(ctx).exists()

    fun photo(ctx: Context): Bitmap? = runCatching {
        val f = file(ctx)
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
    }.getOrNull()

    /** بيقصّ الصورة مربعة ويصغّرها (640px) ويحفظها في مساحة التطبيق الخاصة. مش بتتبعت لأي مكان. */
    fun setPhoto(ctx: Context, uri: Uri): Boolean = runCatching {
        val cr = ctx.applicationContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val src = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching false
        val side = minOf(src.width, src.height)
        val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = if (side > 640) Bitmap.createScaledBitmap(square, 640, 640, true) else square
        file(ctx).outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        version++
        true
    }.getOrDefault(false)

    fun clearPhoto(ctx: Context) {
        file(ctx).delete()
        version++
    }
}

private data class Badge(val title: Int, val icon: Int, val earned: Boolean)

private fun shareText(ctx: Context, text: String) {
    runCatching {
        val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
fun ProfileScreen(state: UiState, vm: MainViewModel, bottomPad: Dp, onOpenSettings: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val stag = remember { StaggerState() }
    val ver = ProfileStore.version
    LaunchedEffect(Unit) { MedStore.init(ctx) }

    var showEdit by remember { mutableStateOf(false) }
    var showConsents by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && ProfileStore.setPhoto(ctx, uri)) Sfx.saved(ctx)
    }

    val photo = remember(ver) { ProfileStore.photo(ctx)?.asImageBitmap() }
    val email = AuthRepo.email
    val emName = EmergencyStore.get(ctx, "name")
    val displayName = ProfileStore.name(ctx).ifBlank { emName }.ifBlank { email?.substringBefore("@").orEmpty() }
        .ifBlank { stringResource(R.string.pf_default_name) }
    val bio = ProfileStore.bio(ctx)

    val week = Insights.week(state.history, 0)
    val streak = Insights.streak(state.history)
    val medsCount = MedStore.items.size
    val blood = EmergencyStore.get(ctx, "blood")
    val cname = EmergencyStore.get(ctx, "cname")
    val cphone = EmergencyStore.get(ctx, "cphone")
    val allergies = EmergencyStore.get(ctx, "allergies")
    val emFilled = blood.isNotBlank() || cname.isNotBlank() || cphone.isNotBlank()

    val badges = listOf(
        Badge(R.string.pf_b_first, R.drawable.ic_pill, medsCount >= 1),
        Badge(R.string.pf_b_s3, R.drawable.ic_heart_pulse, streak >= 3),
        Badge(R.string.pf_b_s7, R.drawable.ic_shield, streak >= 7),
        Badge(R.string.pf_b_s30, R.drawable.ic_clock, streak >= 30),
        Badge(R.string.pf_b_week, R.drawable.ic_check, week.pct == 100 && week.total >= 7),
        Badge(R.string.pf_b_em, R.drawable.ic_users, emFilled),
        Badge(R.string.pf_b_cloud, R.drawable.ic_cloud_up, AuthRepo.signedIn)
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize().smoothEnter(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomPad),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ---------- الهيرو ----------
        item {
            Staggered(0, stag) {
                val ring = rememberInfiniteTransition(label = "ring")
                val angle by ring.animateFloat(
                    initialValue = 0f, targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
                    label = "ringAngle"
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF0A1B42), Color(0xFF16356F))))
                        .padding(horizontal = 16.dp, vertical = 24.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.size(128.dp)
                                    .graphicsLayer { rotationZ = angle }
                                    .background(
                                        Brush.sweepGradient(listOf(k.gold, Color(0xFFFFE9A8), k.gold, Color(0xFF8A6A1E), k.gold)),
                                        CircleShape
                                    )
                            )
                            Box(
                                Modifier.size(118.dp).clip(CircleShape).background(Color(0xFF0A1B42)),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    Modifier.size(110.dp).clip(CircleShape).background(Color(0xFF16356F))
                                        .sfxClickable { picker.launch("image/*") },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (photo != null) {
                                        Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    } else {
                                        Text(
                                            displayName.take(1).uppercase(),
                                            color = k.gold, fontSize = 46.sp, fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            Box(
                                Modifier.align(Alignment.BottomEnd).size(36.dp).clip(CircleShape).background(k.gold)
                                    .sfxClickable { picker.launch("image/*") },
                                contentAlignment = Alignment.Center
                            ) { KIcon(R.drawable.ic_camera, k.onGold, 18.dp) }
                        }
                        Text(displayName, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        if (bio.isNotBlank()) {
                            Text(bio, color = Color(0xFFD3DBEE), fontSize = 14.sp, textAlign = TextAlign.Center)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            HeroChip(
                                stringResource(if (state.connected) R.string.pf_box_on else R.string.pf_box_off),
                                if (state.connected) k.gold else Color(0xFF8E9AB8)
                            )
                            HeroChip(
                                stringResource(if (CloudSync.enabled) R.string.pf_sync_on else R.string.pf_sync_off),
                                if (CloudSync.enabled) k.gold else Color(0xFF8E9AB8)
                            )
                        }
                    }
                }
            }
        }

        // ---------- أزرار سريعة ----------
        item {
            Staggered(1, stag) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionTile(R.drawable.ic_camera, stringResource(R.string.pf_photo), Modifier.weight(1f)) { picker.launch("image/*") }
                    ActionTile(R.drawable.ic_pencil, stringResource(R.string.pf_edit), Modifier.weight(1f)) { showEdit = true }
                    ActionTile(R.drawable.ic_settings, stringResource(R.string.pf_settings), Modifier.weight(1f)) { onOpenSettings() }
                }
            }
        }

        // ---------- إحصائيات ----------
        item {
            Staggered(2, stag) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile(week.pct ?: 0, "%", stringResource(R.string.pf_stat_week), Modifier.weight(1f))
                    StatTile(streak, "", stringResource(R.string.pf_stat_streak), Modifier.weight(1f))
                    StatTile(medsCount, "", stringResource(R.string.pf_stat_meds), Modifier.weight(1f))
                }
            }
        }

        // ---------- بياناتي ----------
        item {
            Staggered(3, stag) {
                KCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        InfoRow(stringResource(R.string.pf_email), email ?: stringResource(R.string.pf_not_signed))
                        if (blood.isNotBlank()) InfoRow(stringResource(R.string.pf_blood), blood)
                        if (allergies.isNotBlank()) InfoRow(stringResource(R.string.pf_allergies), allergies)
                        if (cname.isNotBlank() || cphone.isNotBlank()) {
                            InfoRow(stringResource(R.string.pf_contact), "$cname $cphone".trim())
                        }
                        if (!emFilled) Text(stringResource(R.string.pf_em_hint), color = k.muted, fontSize = 12.sp)
                    }
                }
            }
        }

        // ---------- الأوسمة ----------
        item {
            Staggered(4, stag) {
                KCard {
                    Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.pf_badges), color = k.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.pf_badges_count, badges.count { it.earned }.toString(), badges.size.toString()),
                                color = k.gold, fontSize = 13.sp, fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            badges.forEach { BadgeItem(it) }
                        }
                    }
                }
            }
        }

        // ---------- روابط ----------
        item {
            Staggered(5, stag) {
                KCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            stringResource(R.string.pf_share), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.sfxClickable { shareText(ctx, Insights.summaryText(ctx, state.history)) }
                        )
                        Text(
                            stringResource(R.string.cs_log_link), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.sfxClickable { showConsents = true }
                        )
                        Text(stringResource(R.string.pf_local_note), color = k.muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showConsents) ConsentCenterDialog { showConsents = false }

    if (showEdit) {
        var n by remember { mutableStateOf(ProfileStore.name(ctx)) }
        var b by remember { mutableStateOf(ProfileStore.bio(ctx)) }
        AlertDialog(
            onDismissRequest = { showEdit = false },
            containerColor = k.surface,
            title = { Text(stringResource(R.string.pf_edit), color = k.text, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = n, onValueChange = { n = it.take(30) }, singleLine = true,
                        label = { Text(stringResource(R.string.pf_name)) }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = b, onValueChange = { b = it.take(80) },
                        label = { Text(stringResource(R.string.pf_bio)) }, modifier = Modifier.fillMaxWidth()
                    )
                    if (ProfileStore.hasPhoto(ctx)) {
                        Text(
                            stringResource(R.string.pf_remove_photo), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.sfxClickable { ProfileStore.clearPhoto(ctx) }
                        )
                    }
                }
            },
            confirmButton = {
                KTextButton(onClick = { ProfileStore.set(ctx, n, b); Sfx.saved(ctx); showEdit = false }) {
                    Text(stringResource(R.string.pf_save), color = k.gold, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                KTextButton(onClick = { showEdit = false }) { Text(stringResource(R.string.x_close), color = k.text) }
            }
        )
    }
}

@Composable
private fun HeroChip(text: String, dot: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0x26FFFFFF)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActionTile(icon: Int, label: String, modifier: Modifier, onClick: () -> Unit) {
    val k = LocalKhafagy.current
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(k.surface)
            .border20(k)
            .sfxClickable { onClick() }
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        KIcon(icon, k.gold, 24.dp)
        Text(label, color = k.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Modifier.border20(k: KhafagyColors): Modifier =
    this.then(Modifier.border(BorderStroke(1.dp, k.line), RoundedCornerShape(20.dp)))

@Composable
private fun StatTile(value: Int, suffix: String, label: String, modifier: Modifier) {
    val k = LocalKhafagy.current
    val shown by animateIntAsState(value, tween(900), label = "stat")
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(k.surface)
            .border20(k)
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("$shown$suffix", color = k.gold, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(label, color = k.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val k = LocalKhafagy.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, color = k.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = k.muted, fontSize = 12.sp)
    }
}

@Composable
private fun BadgeItem(b: Badge) {
    val k = LocalKhafagy.current
    Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(58.dp).clip(CircleShape)
                .background(if (b.earned) Brush.linearGradient(listOf(Color(0xFFFFE9A8), k.gold)) else Brush.linearGradient(listOf(k.surface2, k.surface2))),
            contentAlignment = Alignment.Center
        ) {
            KIcon(b.icon, if (b.earned) k.onGold else k.muted, 26.dp)
        }
        Text(
            stringResource(b.title),
            color = if (b.earned) k.text else k.muted,
            fontSize = 11.sp, textAlign = TextAlign.Center, fontWeight = if (b.earned) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
