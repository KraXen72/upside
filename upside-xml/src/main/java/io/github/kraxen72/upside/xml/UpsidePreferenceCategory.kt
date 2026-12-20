package io.github.kraxen72.upside.xml

import android.content.Context
import android.util.AttributeSet
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import io.github.kraxen72.upside.CheckMode
import io.github.kraxen72.upside.R
import io.github.kraxen72.upside.UpdateStatus
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideState
import io.github.kraxen72.upside.UpsideTexts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * An "Updates" preference category that fills itself with Upside's settings: sign-in, update
 * status with its next action, account, and check mode. Add it to any preference XML:
 *
 * ```xml
 * <io.github.kraxen72.upside.xml.UpsidePreferenceCategory />
 * ```
 *
 * The rows use the host's preference styling, so they match the rest of the settings, and
 * reserve icon space only when the category does.
 */
public class UpsidePreferenceCategory @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : PreferenceCategory(context, attrs) {
    private var scope: CoroutineScope? = null

    private val signIn = Preference(context).apply {
        key = "upside_sign_in"
        title = context.getString(R.string.upside_sign_in)
        summary = context.getString(R.string.upside_sign_in_banner)
        isPersistent = false
        setOnPreferenceClickListener { Upside.signIn(context); true }
    }

    private val status = Preference(context).apply {
        key = "upside_status"
        isPersistent = false
        setOnPreferenceClickListener { runUpdateAction(); true }
    }

    private val account = Preference(context).apply {
        key = "upside_account"
        summary = context.getString(R.string.upside_sign_out)
        isPersistent = false
        setOnPreferenceClickListener { Upside.signOut(); true }
    }

    private val checkMode = ListPreference(context).apply {
        key = "upside_check_mode"
        title = context.getString(R.string.upside_check_mode)
        dialogTitle = title
        isPersistent = false
        entries = CheckMode.entries.map { UpsideTexts.checkMode(context, it) }.toTypedArray()
        entryValues = CheckMode.entries.map { it.name }.toTypedArray()
        summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        setOnPreferenceChangeListener { _, value ->
            Upside.setCheckMode(CheckMode.valueOf(value as String))
            true
        }
    }

    init {
        if (title.isNullOrEmpty()) title = context.getString(R.string.upside_title)
        isPersistent = false
    }

    override fun onAttachedToHierarchy(preferenceManager: PreferenceManager) {
        super.onAttachedToHierarchy(preferenceManager)
        if (preferenceCount == 0) {
            listOf(signIn, status, account, checkMode).forEach { row ->
                // rows line up with the category's own setting, e.g. app:iconSpaceReserved="false"
                row.isIconSpaceReserved = isIconSpaceReserved
                addPreference(row)
            }
        }
        if (!Upside.isInitialized) {
            isVisible = false
            return
        }

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        newScope.launch { Upside.state.collect(::render) }
    }

    override fun onDetached() {
        scope?.cancel()
        scope = null
        super.onDetached()
    }

    private fun render(state: UpsideState) {
        val signedIn = state.isConfigured && state.isSignedIn
        signIn.isVisible = state.isConfigured && !state.isSignedIn
        signIn.isEnabled = !state.isSigningIn
        signIn.summary = context.getString(
            if (state.isSigningIn) R.string.upside_signing_in else R.string.upside_sign_in_banner,
        )

        status.title = context.getString(R.string.upside_installed_version, state.installedVersionName)
        status.summary = statusSummary(state)
        status.isSelectable = signedIn && state.update !is UpdateStatus.Checking

        account.isVisible = signedIn
        account.title = context.getString(R.string.upside_signed_in_as, state.account.orEmpty())

        checkMode.isVisible = signedIn
        checkMode.value = state.checkMode.name
    }

    private fun statusSummary(state: UpsideState): String {
        if (!state.isConfigured) return context.getString(R.string.upside_not_configured)
        val lines = mutableListOf<String>()
        if (state.isSignedIn) {
            lines += UpsideTexts.status(context, state)
            actionLabel(state)?.let { lines += "→ $it" }
        }
        state.error?.let { lines += UpsideTexts.error(context, it) }
        return lines.joinToString("\n")
    }

    private fun actionLabel(state: UpsideState): String? = when (state.update) {
        UpdateStatus.Idle -> context.getString(R.string.upside_check_now)
        is UpdateStatus.Available -> context.getString(R.string.upside_download)
        is UpdateStatus.Ready -> context.getString(R.string.upside_install)
        else -> null
    }

    private fun runUpdateAction() {
        when (Upside.state.value.update) {
            UpdateStatus.Idle -> Upside.checkNow()
            is UpdateStatus.Available -> Upside.download()
            is UpdateStatus.Ready -> Upside.install(context)
            else -> Unit
        }
    }
}
