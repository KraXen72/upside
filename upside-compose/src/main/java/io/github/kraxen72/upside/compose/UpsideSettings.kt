package io.github.kraxen72.upside.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import io.github.kraxen72.upside.CheckMode
import io.github.kraxen72.upside.R
import io.github.kraxen72.upside.UpdateStatus
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideState
import io.github.kraxen72.upside.UpsideTexts

/**
 * Banner asking the user to sign in. Place it at the top of the app's settings; it shows
 * nothing once the user is signed in, when the build has no GitHub secret, or when the app
 * does not require sign-in.
 */
@Composable
public fun UpsideSignInBanner(modifier: Modifier = Modifier) {
    if (!Upside.isInitialized) return
    val state by Upside.state.collectAsState()
    if (!state.needsSignIn) return

    val context = LocalContext.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        SignInRow(
            text = stringResource(R.string.upside_sign_in_banner),
            enabled = !state.isSigningIn,
            onSignIn = { Upside.signIn(context) },
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** [text] with the sign-in button next to it, or below it when the longest word does not fit beside the button. */
@Composable
internal fun SignInRow(
    text: String,
    enabled: Boolean,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
) {
    // FlowRow is experimental in this Compose version, and apps with a newer one could crash on it
    Layout(
        content = {
            Text(text, style = style)
            Button(onClick = onSignIn, enabled = enabled) { Text(stringResource(R.string.upside_sign_in)) }
        },
        modifier = modifier.fillMaxWidth(),
    ) { (textMeasurable, buttonMeasurable), constraints ->
        val gap = 8.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val button = buttonMeasurable.measure(loose)

        val besideButton = loose.offset(horizontal = -(button.width + gap))
        val longestWord = textMeasurable.minIntrinsicWidth(Constraints.Infinity)
        val fitsBeside = longestWord <= besideButton.maxWidth
        val label = textMeasurable.measure(if (fitsBeside) besideButton else loose)

        if (fitsBeside) {
            val width = if (constraints.hasBoundedWidth) constraints.maxWidth else label.width + gap + button.width
            val height = maxOf(label.height, button.height)
            layout(width, height) {
                label.placeRelative(0, (height - label.height) / 2)
                button.placeRelative(width - button.width, (height - button.height) / 2)
            }
        } else {
            layout(maxOf(label.width, button.width, constraints.minWidth), label.height + button.height) {
                label.placeRelative(0, 0)
                button.placeRelative(0, label.height)
            }
        }
    }
}

/**
 * The app's "Updates" settings: installed version, update status with the next action,
 * GitHub account if the app requires sign-in, and check mode. Colors and type come from the host's [MaterialTheme].
 */
@Composable
public fun UpsideSettingsSection(modifier: Modifier = Modifier) {
    if (!Upside.isInitialized) return
    val state by Upside.state.collectAsState()
    UpsideSettingsSection(state, modifier)
}

/** [UpsideSettingsSection] for a given [state], for previews and screenshot tests. */
@Composable
public fun UpsideSettingsSection(state: UpsideState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val itemColors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0f))

    Column(modifier.fillMaxWidth()) {
        val installed = stringResource(R.string.upside_installed_version, state.installedVersionName)
        if (!state.isConfigured) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.upside_title)) },
                supportingContent = { Text("$installed\n${stringResource(R.string.upside_not_configured)}") },
                colors = itemColors,
            )
            return@Column
        }

        ListItem(
            headlineContent = { Text(stringResource(R.string.upside_title)) },
            supportingContent = {
                Column {
                    Text(installed)
                    if (state.canCheck) UpsideTexts.status(context, state)?.let { Text(it) }
                    state.error?.let { error ->
                        Text(UpsideTexts.error(context, error), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            trailingContent = { UpdateAction(state) },
            colors = itemColors,
        )

        if (state.needsSignIn) {
            ListItem(
                headlineContent = {
                    SignInRow(
                        text = stringResource(if (state.isSigningIn) R.string.upside_signing_in else R.string.upside_signed_out),
                        enabled = !state.isSigningIn,
                        onSignIn = { Upside.signIn(context) },
                    )
                },
                colors = itemColors,
            )
            return@Column
        }

        if (state.requiresSignIn) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.upside_signed_in_as, state.account.orEmpty())) },
                trailingContent = {
                    TextButton(onClick = { Upside.signOut() }) { Text(stringResource(R.string.upside_sign_out)) }
                },
                colors = itemColors,
            )
        }

        Text(
            text = stringResource(R.string.upside_check_mode),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        Column(Modifier.selectableGroup()) {
            CheckMode.entries.forEach { mode ->
                CheckModeRow(mode, selected = mode == state.checkMode)
            }
        }
    }
}

/** The one button that moves the update forward from its current state. */
@Composable
private fun UpdateAction(state: UpsideState) {
    if (!state.canCheck) return
    val context = LocalContext.current
    when (state.update) {
        is UpdateStatus.Available -> FilledTonalButton(onClick = { Upside.download() }) {
            Text(stringResource(R.string.upside_download))
        }
        is UpdateStatus.Ready -> Button(onClick = { Upside.install(context) }) {
            Text(stringResource(R.string.upside_install))
        }
        UpdateStatus.Idle -> TextButton(onClick = { Upside.checkNow() }) {
            Text(stringResource(R.string.upside_check_now))
        }
        UpdateStatus.Checking, is UpdateStatus.Downloading, is UpdateStatus.Installing -> Unit
    }
}

@Composable
private fun CheckModeRow(mode: CheckMode, selected: Boolean) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = { Upside.setCheckMode(mode) })
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = UpsideTexts.checkMode(context, mode),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}
