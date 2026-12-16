package com.example.medicinebox

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * شاشة الدخول: إيميل وباسوورد + Google (و Apple لو متفعّل) + إنشاء حساب + Skip.
 * [onDone] بتتنادى لما المستخدم يدخل أو يداس Skip.
 */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val stag = remember { StaggerState() }

    var creating by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var info by remember { mutableStateOf<Int?>(null) }
    var fails by remember { mutableStateOf(0) }
    var lockUntil by remember { mutableStateOf(0L) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = k.text,
        unfocusedTextColor = k.text,
        focusedContainerColor = k.surface2,
        unfocusedContainerColor = k.surface2,
        focusedBorderColor = k.gold,
        unfocusedBorderColor = k.line,
        focusedLabelColor = k.gold,
        unfocusedLabelColor = k.muted,
        cursorColor = k.gold
    )
    val shape = RoundedCornerShape(14.dp)

    fun finish(r: AuthResult) {
        busy = false
        when (r) {
            is AuthResult.Ok -> { Sfx.success(ctx); onDone() }
            is AuthResult.Fail -> {
                error = r.msg; info = null
                // حماية إضافية من تخمين الباسوورد: بعد 5 محاولات غلط استنى 30 ثانية
                if (r.msg == R.string.auth_err_wrong || r.msg == R.string.auth_err_not_registered) {
                    fails++
                    if (fails >= 5) { lockUntil = System.currentTimeMillis() + 30_000L; fails = 0 }
                }
            }
        }
    }

    fun submit() {
        if (busy) return
        error = null; info = null
        if (System.currentTimeMillis() < lockUntil) { error = R.string.auth_err_wait; return }
        if (email.isBlank() || password.isBlank()) { error = R.string.auth_err_empty; return }
        busy = true
        scope.launch {
            finish(if (creating) AuthRepo.signUp(ctx, email, password) else AuthRepo.signIn(ctx, email, password))
        }
    }

    fun social(block: suspend (android.app.Activity) -> AuthResult) {
        if (busy) return
        val act = ctx.unwrapActivity() ?: return
        error = null; info = null; busy = true
        scope.launch { finish(block(act)) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(k.bg)
            .pointerInput(Unit) { detectTapGestures { } }   // يمنع اللمس وراها
            .smoothEnter()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(Modifier.height(24.dp))

            Staggered(0, stag) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LogoMark(size = 120.dp) } }

            Staggered(1, stag) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(if (creating) R.string.auth_create_title else R.string.auth_welcome),
                        fontSize = 26.sp, fontWeight = FontWeight.Bold, color = k.text, textAlign = TextAlign.Center
                    )
                    Text(
                        stringResource(R.string.auth_sub),
                        fontSize = 13.sp, color = k.muted, textAlign = TextAlign.Center
                    )
                }
            }

            Staggered(2, stag) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text(stringResource(R.string.auth_email)) },
                        singleLine = true,
                        shape = shape,
                        colors = fieldColors,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.auth_password)) },
                        singleLine = true,
                        shape = shape,
                        colors = fieldColors,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let { Text(stringResource(it), color = k.gold, fontSize = 13.sp) }
                    if (!creating && (error == R.string.auth_err_not_registered || error == R.string.auth_err_wrong)) {
                        Text(
                            stringResource(R.string.auth_create_now),
                            color = k.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { creating = true; error = null; info = null }
                        )
                    }
                    info?.let { Text(stringResource(it), color = k.muted, fontSize = 13.sp) }

                    if (!creating) {
                        Text(
                            stringResource(R.string.auth_forgot),
                            color = k.gold, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable(enabled = !busy) {
                                if (email.isBlank()) { error = R.string.auth_err_email; return@clickable }
                                busy = true; error = null
                                scope.launch {
                                    val r = AuthRepo.resetPassword(ctx, email)
                                    busy = false
                                    if (r is AuthResult.Fail) error = r.msg else info = R.string.auth_reset_sent
                                }
                            }
                        )
                    }
                }
            }

            Staggered(3, stag) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(k.accent, RoundedCornerShape(26.dp))
                        .clickable(enabled = !busy) { submit() },
                    contentAlignment = Alignment.Center
                ) {
                    if (busy) CircularProgressIndicator(color = k.onAccent, strokeWidth = 2.dp, modifier = Modifier.height(22.dp))
                    else Text(
                        stringResource(if (creating) R.string.auth_create else R.string.auth_login),
                        color = k.onAccent, fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                }
            }

            Staggered(4, stag) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.auth_or), color = k.muted, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SocialButton("Google", Modifier.weight(1f), R.drawable.ic_google) { social { AuthRepo.google(it, allowCreate = creating) } }
                        if (AuthConfig.APPLE_ENABLED) {
                            SocialButton("Apple", Modifier.weight(1f)) { social { AuthRepo.apple(it) } }
                        }
                    }
                }
            }

            Staggered(5, stag) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(if (creating) R.string.auth_have else R.string.auth_no_account),
                            color = k.muted, fontSize = 13.sp
                        )
                        Text(
                            stringResource(if (creating) R.string.auth_login else R.string.auth_create),
                            color = k.gold, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { creating = !creating; error = null; info = null }
                        )
                    }
                    Text(
                        stringResource(R.string.auth_skip),
                        color = k.text, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(enabled = !busy) { AuthStore.setSkipped(ctx, true); onDone() }
                            .padding(8.dp)
                    )
                    Text(
                        stringResource(R.string.auth_skip_hint),
                        color = k.muted, fontSize = 12.sp, textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun SocialButton(label: String, modifier: Modifier, icon: Int? = null, onClick: () -> Unit) {
    val k = LocalKhafagy.current
    Box(
        modifier
            .height(48.dp)
            .background(k.surface, RoundedCornerShape(24.dp))
            .then(Modifier.clickable { onClick() }),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (icon != null) androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(icon), null, Modifier.size(20.dp))
            Text(label, color = k.text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
        }
    }
}

/** كارت الحساب في الإعدادات: الإيميل مع خروج وحذف الحساب، أو زرار دخول لو المستخدم عمل Skip */
@Composable
fun AccountCard(onSignIn: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val danger = androidx.compose.ui.graphics.Color(0xFFD64545)

    var confirming by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<Int?>(null) }
    val needsPassword = remember(AuthRepo.signedIn) { AuthRepo.hasPassword(ctx) }

    KCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.auth_account), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = k.text)
            if (AuthRepo.signedIn) {
                Text(AuthRepo.email ?: "", color = k.muted, fontSize = 13.sp)

                // ---------- مزامنة السحابة ----------
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        stringResource(R.string.sync_switch),
                        color = k.text, fontSize = 14.sp, modifier = Modifier.weight(1f)
                    )
                    androidx.compose.material3.Switch(
                        checked = CloudSync.enabled,
                        onCheckedChange = { Sfx.toggle(ctx); CloudSync.setConsent(ctx, it) },
                        colors = androidx.compose.material3.SwitchDefaults.colors(
                            checkedTrackColor = k.gold, checkedThumbColor = k.onGold
                        )
                    )
                }
                if (CloudSync.enabled) {
                    val st = when (CloudSync.status) {
                        CloudSync.Status.SYNCING -> stringResource(R.string.sync_status_syncing)
                        CloudSync.Status.ERROR -> stringResource(R.string.sync_status_error)
                        CloudSync.Status.OK -> stringResource(
                            R.string.sync_status_ok,
                            java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(CloudSync.lastSyncMs))
                        )
                        else -> ""
                    }
                    if (st.isNotEmpty()) Text(st, color = k.muted, fontSize = 12.sp)
                    Text(
                        stringResource(R.string.sync_now),
                        color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                        modifier = Modifier.clickable { CloudSync.syncNow(ctx) }
                    )
                }
                Text(
                    stringResource(R.string.auth_signout),
                    color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.clickable { AuthRepo.signOut(ctx); AuthStore.setSkipped(ctx, true) }
                )
                Text(
                    stringResource(R.string.auth_delete),
                    color = danger, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.clickable { pw = ""; err = null; confirming = true }
                )
            } else {
                Text(stringResource(R.string.auth_not_signed), color = k.muted, fontSize = 13.sp)
                Text(
                    stringResource(R.string.auth_login),
                    color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.clickable { AuthStore.setSkipped(ctx, false); onSignIn() }
                )
            }
        }
    }

    if (confirming) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!busy) confirming = false },
            containerColor = k.surface,
            title = { Text(stringResource(R.string.auth_delete_title), color = danger, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.auth_delete_body), color = k.text, fontSize = 14.sp)
                    if (needsPassword) {
                        OutlinedTextField(
                            value = pw,
                            onValueChange = { pw = it },
                            label = { Text(stringResource(R.string.auth_password)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    err?.let { Text(stringResource(it), color = danger, fontSize = 13.sp) }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = !busy && (!needsPassword || pw.isNotBlank()),
                    onClick = {
                        val act = ctx.unwrapActivity() ?: return@TextButton
                        busy = true; err = null
                        scope.launch {
                            when (val r = AuthRepo.deleteAccount(act, pw)) {
                                is AuthResult.Ok -> {
                                    AuthStore.setSkipped(ctx, true)
                                    confirming = false
                                }
                                is AuthResult.Fail -> err = r.msg
                            }
                            busy = false
                        }
                    }
                ) { Text(stringResource(R.string.auth_delete_confirm), color = danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(enabled = !busy, onClick = { confirming = false }) {
                    Text(stringResource(R.string.auth_cancel), color = k.text)
                }
            }
        )
    }
}
