package io.github.kraxen72.upside.xml

import android.content.Context
import android.util.AttributeSet
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import io.github.kraxen72.upside.R
import io.github.kraxen72.upside.Upside
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "Sign in with GitHub to get updates" row for the top of the app's settings. It hides itself
 * once the user is signed in, and when the build has no GitHub secret.
 */
public class UpsideSignInPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : Preference(context, attrs) {
    private var scope: CoroutineScope? = null

    init {
        title = context.getString(R.string.upside_sign_in_banner)
        isPersistent = false
        isVisible = false
        setOnPreferenceClickListener { Upside.signIn(context); true }
    }

    override fun onAttachedToHierarchy(preferenceManager: PreferenceManager) {
        super.onAttachedToHierarchy(preferenceManager)
        if (!Upside.isInitialized) return

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        newScope.launch {
            Upside.state.collect { state ->
                isVisible = state.isConfigured && !state.isSignedIn
                isEnabled = !state.isSigningIn
                summary = context.getString(if (state.isSigningIn) R.string.upside_signing_in else R.string.upside_sign_in)
            }
        }
    }

    override fun onDetached() {
        scope?.cancel()
        scope = null
        super.onDetached()
    }
}
