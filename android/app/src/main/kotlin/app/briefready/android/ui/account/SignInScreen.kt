package app.briefready.android.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.briefready.android.ui.LocalContainer
import app.briefready.android.ui.components.ErrorCard
import app.briefready.android.ui.components.friendlyMessage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignInScreen(onDone: () -> Unit) {
    val container = LocalContainer.current
    val vm: SignInViewModel = viewModel(factory = viewModelFactory { initializer { SignInViewModel(container) } })
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.done) { if (state.done) onDone() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.creating) "Create account" else "Sign in") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (vm.googleAvailable) {
                OutlinedButton(onClick = { vm.signInWithGoogle(context) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Continue with Google")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f))
                    Text("or", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                    HorizontalDivider(Modifier.weight(1f))
                }
            }
            if (state.usingCode) {
                CodeSignInFields(state, vm)
            } else {
                Text(
                    if (state.creating) "Your account works here and on the web." else "Use the same email and password as BriefReady on the web.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.notice?.let { app.briefready.android.ui.components.NoteCard(it) }
                if (state.creating) {
                    OutlinedTextField(
                        value = state.name,
                        onValueChange = vm::setName,
                        label = { Text("Your name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = state.email,
                    onValueChange = vm::setEmail,
                    label = { Text("Email") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.password,
                    onValueChange = vm::setPassword,
                    label = { Text("Password") },
                    supportingText = if (state.creating) ({ Text("At least 10 characters") }) else null,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                state.error?.let { ErrorCard(friendlyMessage(it)) }
                Button(onClick = vm::submit, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            state.creating && state.busy -> "Creating account"
                            state.creating -> "Create account"
                            state.busy -> "Signing in"
                            else -> "Sign in"
                        },
                    )
                }
                TextButton(onClick = { vm.setCreating(!state.creating) }) {
                    Text(if (state.creating) "Have an account? Sign in" else "No account? Create one")
                }
                if (state.codeAvailable) {
                    TextButton(onClick = { vm.setUsingCode(true) }) { Text("Email me a sign-in code instead") }
                }
            }
            Text(
                "Server: ${vm.serverLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Sign in with a one-time code from the email, no password. */
@Composable
private fun CodeSignInFields(state: SignInState, vm: SignInViewModel) {
    val sentTo = state.codeSentTo
    if (sentTo == null) {
        Text(
            "We'll email you a code. New here? This makes your account too.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.email,
            onValueChange = vm::setEmail,
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { vm.sendCode() }),
            modifier = Modifier.fillMaxWidth(),
        )
        state.error?.let { ErrorCard(friendlyMessage(it)) }
        Button(onClick = vm::sendCode, enabled = state.canSendCode, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.busy) "Sending code" else "Email me a code")
        }
    } else {
        Text(
            "We sent a code to $sentTo. It works for a few minutes.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.code,
            onValueChange = vm::setCode,
            label = { Text("Code") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { vm.verifyCode() }),
            modifier = Modifier.fillMaxWidth(),
        )
        state.error?.let { ErrorCard(friendlyMessage(it)) }
        Button(onClick = vm::verifyCode, enabled = state.canVerifyCode, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.busy) "Signing in" else "Sign in")
        }
        Row {
            TextButton(onClick = vm::sendCode, enabled = !state.busy) { Text("Send a new code") }
            TextButton(onClick = vm::changeCodeEmail, enabled = !state.busy) { Text("Use another email") }
        }
    }
    TextButton(onClick = { vm.setUsingCode(false) }) { Text("Use a password instead") }
}
