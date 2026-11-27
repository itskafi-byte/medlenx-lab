package com.medlenx.lab.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.medlenx.lab.ui.components.EnterpriseAuthBackground
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import com.medlenx.lab.ui.shell.BrandTile
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.MedLenXApp
import com.medlenx.lab.data.sync.AvatarCloudSync
import com.medlenx.lab.data.sync.ProfileCloudSync
import com.medlenx.lab.data.local.CompanySelection
import com.medlenx.lab.data.local.OfficerProfileEntity
import kotlinx.coroutines.launch
import com.medlenx.lab.data.sync.HistoryRestoreScheduling
import com.medlenx.lab.data.sync.TrustedMembership
import com.medlenx.lab.data.sync.UploadScheduling
import kotlinx.coroutines.CancellationException
import com.medlenx.lab.ui.shell.BrandLockup
import com.medlenx.lab.ui.theme.Mlx

@Composable
fun AuthGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val auth = remember { TrustedMembership.firebase(context)?.let { FirebaseAuth.getInstance(it) } }
    var uid by remember(auth) { mutableStateOf(auth?.currentUser?.uid) }
    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { uid = it.currentUser?.uid }
        auth?.addAuthStateListener(listener)
        onDispose { auth?.removeAuthStateListener(listener) }
    }
    val currentUid = uid
    remember(currentUid) {
        if (currentUid != null && currentUid != "legacy_user") {
            ProfileCloudSync.startSession(currentUid)
            AvatarCloudSync.startSession(currentUid)
        }
    }
    LaunchedEffect(currentUid) {
        if (currentUid != null && currentUid != "legacy_user") {
            runCatching { UploadScheduling.start(context, currentUid) }
            runCatching { HistoryRestoreScheduling.start(context, currentUid) }
            // The network-constrained worker revalidates membership itself. Install
            // periodic work even when sign-in starts offline so it can recover later.
            val scheduler = (context.applicationContext as MedLenXApp).graph.fieldSyncScheduler
            runCatching { scheduler.schedulePeriodic(context, currentUid) }
            try {
                val membership = TrustedMembership.refreshSession(context, currentUid)
                if (membership != null && auth?.currentUser?.uid == currentUid) {
                    scheduler.enqueueNow(context, currentUid)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline: keep the last server-verified snapshot for this UID.
            }
        }
    }
    LaunchedEffect(currentUid) {
        if (currentUid != null && currentUid != "legacy_user") {
            try { ProfileCloudSync.watch(context.applicationContext, currentUid) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
    }
    LaunchedEffect(currentUid) {
        if (currentUid != null && currentUid != "legacy_user") {
            try { AvatarCloudSync.watch(context.applicationContext, currentUid) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { } // Keep the local selection; retry on the next session.
        }
    }
    DisposableEffect(currentUid) {
        val graph = (context.applicationContext as MedLenXApp).graph
        graph.deviceState.bindUser(currentUid, graph.scope)
        onDispose {
            if (currentUid != null) graph.fieldSyncScheduler.cancel(context, currentUid)
            graph.deviceState.bindUser(null, graph.scope)
        }
    }
    if (currentUid == null) {
        AuthScreen(auth)
    } else if (currentUid == "legacy_user") {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("This account ID is reserved for unassigned legacy data. Contact your administrator.")
            Button(onClick = { auth?.signOut() }) { Text("Sign out") }
        }
    } else {
        val graph = (context.applicationContext as MedLenXApp).graph
        var profile by remember(currentUid) { mutableStateOf<OfficerProfileEntity?>(null) }
        var profileLoaded by remember(currentUid) { mutableStateOf(false) }
        var profileError by remember(currentUid) { mutableStateOf<String?>(null) }
        var saving by remember(currentUid) { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(currentUid) {
            try {
                graph.profileDao.observe(currentUid).collect { profile = it; profileLoaded = true }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { profileError = "Could not read your local profile. Please restart the app."; profileLoaded = true }
        }
        if (!profileLoaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (!CompanySelection.isAssigned(profile?.company) || saving || profileError != null) {
            CompanyOnboardingScreen(graph.database.manufacturerAliasDao(), saving, profileError) { company ->
                saving = true
                profileError = null
                scope.launch {
                    try { ProfileCloudSync.saveCompany(context.applicationContext, currentUid, company) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { profileError = e.message ?: "Connect to the internet to check your cloud profile, then retry." }
                    finally { saving = false }
                }
            }
        } else {
            // A new graph is composed only after onboarding; no back-stack entry can reopen it.
            val owner = remember(currentUid) {
                object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
            }
            DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { content() }
        }
    }
}

@Composable
private fun AuthScreen(auth: FirebaseAuth?) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.White, unfocusedContainerColor = Color(0xFFF8FAFC),
        focusedBorderColor = Color(0xFF2563EB), unfocusedBorderColor = Color(0xFFCBD5E1),
    )
    Box(Modifier.fillMaxSize()) {
        EnterpriseAuthBackground(Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 400.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BrandTile(size = 52.dp, modifier = Modifier.shadow(6.dp, RoundedCornerShape(13.dp), ambientColor = Color(0x332563EB), spotColor = Color(0x332563EB)))
                Column {
                    Text("MedLenX Lab", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
                    Text("PHARMA FIELD INTELLIGENCE", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp, color = Color(0xFF475569))
                }
            }
            Card(modifier = Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(24.dp), ambientColor = Color(0xFF1E3A8A).copy(alpha = 0.10f), spotColor = Color(0xFF1E3A8A).copy(alpha = 0.14f)), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.94f)), border = BorderStroke(1.dp, Color(0xFFDCE4F2)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
            Column(modifier = Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (create) "Create your account" else "Welcome back", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
                Text(if (create) "Create your account for admin workspace onboarding." else "Sign in to access your territory, scans, and team records.", style = MaterialTheme.typography.bodyMedium, color = Mlx.Text500)
                if (auth == null) {
                    Text("Firebase is not configured. Add your Firebase project settings to android/local.properties and rebuild.")
                } else {
                    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) }, shape = RoundedCornerShape(14.dp), colors = fieldColors, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingIcon = { IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "Hide password" else "Show password")
                        } }, visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp), colors = fieldColors, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = {
                        if (email.isBlank()) message = "Enter your email first."
                        else {
                            busy = true
                            auth.sendPasswordResetEmail(email.trim()).addOnCompleteListener {
                                busy = false
                                message = if (it.isSuccessful) "If the address is registered, a reset email will be sent."
                                    else "Could not send a reset email. Check the address and try again."
                            }
                        }
                    }, enabled = !busy, modifier = Modifier.align(Alignment.End)) { Text("Forgot password?") }
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = {
                        if (email.isBlank() || password.isBlank()) {
                            message = "Enter your email and password."
                        } else {
                            busy = true
                            message = ""
                            val task = if (create) auth.createUserWithEmailAndPassword(email.trim(), password)
                                else auth.signInWithEmailAndPassword(email.trim(), password)
                            task.addOnCompleteListener { result ->
                                busy = false
                                if (!result.isSuccessful) message = result.exception?.localizedMessage ?: "Unable to authenticate. Try again."
                            }
                        }
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8), contentColor = Color.White),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp)) {
                        if (busy) CircularProgressIndicator(color = Color.White) else Text(if (create) "Create account" else "Sign In", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { create = !create; message = "" }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(color = Color(0xFF64748B), fontWeight = FontWeight.Medium)) {
                                append(if (create) "Already have an account? " else "New to MedLenX? ")
                            }
                            withStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.SemiBold)) {
                                append(if (create) "Sign in" else "Create an account")
                            }
                        })
                    }

                }
            }
            }
            Row(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
                .border(BorderStroke(1.dp, Color(0xFFDCE4F2)), RoundedCornerShape(14.dp)).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = Mlx.Text500, modifier = Modifier.size(18.dp))
                Text("This device keeps local data shared between sign-ins. Use only on a single-user device.", style = MaterialTheme.typography.bodySmall, color = Mlx.Text500)
            }
        }
        }
    }
}
