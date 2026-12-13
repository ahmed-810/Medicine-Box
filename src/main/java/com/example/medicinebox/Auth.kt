package com.example.medicinebox

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.tasks.await

/**
 * الحسابات (المرحلة 5). التسجيل اختياري: لو المستخدم داس Skip بيفضل شغال بدون حساب.
 * لو ملف google-services.json مش موجود وقت البناء (Firebase مش متفعّل)،
 * التطبيق بيشتغل زي الأول بالظبط من غير شاشة دخول.
 */
object AuthConfig {
    /** زرار Apple محتاج حساب Apple Developer وإعداد في Firebase. خليه true بعد ما تجهزه. */
    const val APPLE_ENABLED = false
}

/** هل المستخدم اختار (دخل أو داس Skip)؟ */
object AuthStore {
    private const val PREFS = "khafagy_auth"
    private const val KEY_SKIPPED = "skipped"

    var skipped by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        skipped = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SKIPPED, false)
    }

    fun setSkipped(ctx: Context, v: Boolean) {
        skipped = v
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SKIPPED, v).apply()
    }
}

/** نتيجة محاولة دخول: نجاح أو رقم رسالة الخطأ. */
sealed class AuthResult {
    object Ok : AuthResult()
    class Fail(val msg: Int) : AuthResult()
}

/** دخول بحساب جوجل لسه ما اتسجلش (لازم إنشاء حساب الأول) */
private class NotRegisteredException : Exception()

object AuthRepo {

    /** Firebase متفعّل فعلًا في الـ build ده؟ */
    fun available(ctx: Context): Boolean =
        runCatching { FirebaseApp.getApps(ctx.applicationContext).isNotEmpty() }.getOrDefault(false)

    private fun auth(): FirebaseAuth = FirebaseAuth.getInstance()

    /** الحالة الحالية، بتتحدّث بعد أي دخول أو خروج */
    var email by mutableStateOf<String?>(null)
        private set
    var signedIn by mutableStateOf(false)
        private set

    fun refresh(ctx: Context) {
        if (!available(ctx)) { signedIn = false; email = null; return }
        val u = auth().currentUser
        signedIn = u != null
        email = u?.email
    }

    fun signOut(ctx: Context) {
        CloudSync.onSignedOut()
        if (available(ctx)) auth().signOut()
        refresh(ctx)
    }

    private fun mapError(e: Throwable): AuthResult.Fail {
        val code = (e as? FirebaseAuthException)?.errorCode
        val msg = when {
            e is FirebaseNetworkException -> R.string.auth_err_network
            e is NotRegisteredException -> R.string.auth_err_not_registered
            e is FirebaseAuthRecentLoginRequiredException -> R.string.auth_err_recent
            e is FirebaseAuthWeakPasswordException -> R.string.auth_err_weak
            code == "ERROR_INVALID_EMAIL" -> R.string.auth_err_email
            code == "ERROR_EMAIL_ALREADY_IN_USE" -> R.string.auth_err_exists
            code == "ERROR_USER_NOT_FOUND" -> R.string.auth_err_not_registered
            code == "ERROR_WRONG_PASSWORD" || code == "ERROR_INVALID_CREDENTIAL" -> R.string.auth_err_wrong
            code == "ERROR_TOO_MANY_REQUESTS" -> R.string.auth_err_many
            else -> R.string.auth_err_generic
        }
        return AuthResult.Fail(msg)
    }

    private suspend fun run(ctx: Context, block: suspend () -> Unit): AuthResult =
        try {
            block()
            refresh(ctx)
            AuthResult.Ok
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            mapError(e)
        }

    suspend fun signIn(ctx: Context, email: String, password: String): AuthResult =
        run(ctx) { auth().signInWithEmailAndPassword(email.trim(), password).await() }

    suspend fun signUp(ctx: Context, email: String, password: String): AuthResult =
        run(ctx) { auth().createUserWithEmailAndPassword(email.trim(), password).await() }

    suspend fun resetPassword(ctx: Context, email: String): AuthResult =
        run(ctx) { auth().sendPasswordResetEmail(email.trim()).await() }

    /** بيطلب توكن جوجل من Credential Manager. الـ web client id بيتولّد من google-services.json */
    private suspend fun googleToken(activity: Activity): String? {
        val ctx = activity.applicationContext
        val id = ctx.resources.getIdentifier("default_web_client_id", "string", ctx.packageName)
        if (id == 0) return null
        val option = GetSignInWithGoogleOption.Builder(ctx.getString(id)).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val cred = CredentialManager.create(activity).getCredential(activity, request).credential
        if (cred is CustomCredential &&
            cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return GoogleIdTokenCredential.createFrom(cred.data).idToken
        }
        error("unsupported credential")
    }

    /**
     * Google. لو [allowCreate] = false (شاشة تسجيل الدخول) والحساب جديد، بنمسحه ونقول
     * للمستخدم يعمل إنشاء حساب الأول، عشان جوجل بيعمل حساب تلقائي لو مش موجود.
     */
    suspend fun google(activity: Activity, allowCreate: Boolean): AuthResult {
        val ctx = activity.applicationContext
        if (ctx.resources.getIdentifier("default_web_client_id", "string", ctx.packageName) == 0) {
            return AuthResult.Fail(R.string.auth_err_google_setup)
        }
        return run(ctx) {
            val token = googleToken(activity) ?: error("no token")
            val res = auth().signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
            if (!allowCreate && res.additionalUserInfo?.isNewUser == true) {
                runCatching { res.user?.delete()?.await() }
                auth().signOut()
                throw NotRegisteredException()
            }
        }
    }

    /** الحساب فيه باسوورد (إيميل)؟ بنحتاجه عشان تأكيد الحذف */
    fun hasPassword(ctx: Context): Boolean =
        available(ctx) && auth().currentUser?.providerData?.any { it.providerId == "password" } == true

    /** حذف الحساب نهائيًا من Firebase. بيعيد التحقق الأول (إجراء أمان مطلوب من Firebase) */
    suspend fun deleteAccount(activity: Activity, password: String?): AuthResult {
        val ctx = activity.applicationContext
        return run(ctx) {
            val user = auth().currentUser ?: error("no user")
            val providers = user.providerData.map { it.providerId }
            if ("password" in providers) {
                val mail = user.email ?: error("no email")
                user.reauthenticate(EmailAuthProvider.getCredential(mail, password.orEmpty())).await()
            } else if ("google.com" in providers) {
                val token = googleToken(activity) ?: error("no token")
                user.reauthenticate(GoogleAuthProvider.getCredential(token, null)).await()
            }
            // نمسح بياناتنا من السحابة الأول (القواعد محتاجة الحساب لسه موجود)، وبعدين الحساب نفسه
            CloudSync.wipe(ctx)
            user.delete().await()
            CloudSync.onSignedOut()
        }
    }

    /** Apple عن طريق Firebase (محتاج إعداد Apple Developer، شوف README) */
    suspend fun apple(activity: Activity): AuthResult =
        run(activity.applicationContext) {
            val provider = OAuthProvider.newBuilder("apple.com").build()
            auth().startActivityForSignInWithProvider(activity, provider).await()
        }
}

/** بيجيب الـ Activity من الـ Context حتى لو متلفّف (اللغة بتلفّه) */
fun Context.unwrapActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
