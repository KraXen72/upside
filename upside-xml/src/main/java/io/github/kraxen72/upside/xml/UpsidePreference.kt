package io.github.kraxen72.upside.xml

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.AttributeSet
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import com.google.android.material.appbar.MaterialToolbar
import io.github.kraxen72.upside.R
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideTexts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * One "Updates" row that opens [UpsideSettingsActivity]. Its summary shows the update status,
 * or asks the user to sign in.
 */
public class UpsidePreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : Preference(context, attrs) {
    private var scope: CoroutineScope? = null

    init {
        if (title.isNullOrEmpty()) title = context.getString(R.string.upside_title)
        isPersistent = false
        intent = Intent(context, UpsideSettingsActivity::class.java)
    }

    override fun onAttachedToHierarchy(preferenceManager: PreferenceManager) {
        super.onAttachedToHierarchy(preferenceManager)
        if (!Upside.isInitialized) {
            isVisible = false
            return
        }

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        newScope.launch {
            Upside.state.collect { state ->
                summary = when {
                    !state.isConfigured -> context.getString(R.string.upside_not_configured)
                    state.needsSignIn -> context.getString(R.string.upside_sign_in_banner)
                    state.error != null -> UpsideTexts.error(context, state.error!!)
                    else -> UpsideTexts.status(context, state).orEmpty()
                }
            }
        }
    }

    override fun onDetached() {
        scope?.cancel()
        scope = null
        super.onDetached()
    }
}

/** A preference screen with only Upside's settings. */
public class UpsidePreferenceFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val screen = preferenceManager.createPreferenceScreen(requireContext())
        // the screen's toolbar already says "Updates"
        screen.addPreference(UpsidePreferenceCategory(requireContext()).apply { title = null })
        preferenceScreen = screen
    }
}

/**
 * Shows [UpsidePreferenceFragment] with a toolbar. It uses the app's theme; override the
 * activity's `android:theme` in the app manifest to pick another one.
 */
public class UpsideSettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (supportActionBar == null) {
            setContentView(io.github.kraxen72.upside.xml.R.layout.upside_settings_activity)
            setSupportActionBar(findViewById<MaterialToolbar>(io.github.kraxen72.upside.xml.R.id.upside_toolbar))
        } else {
            setContentView(io.github.kraxen72.upside.xml.R.layout.upside_settings_container)
        }
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = getString(R.string.upside_title)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(io.github.kraxen72.upside.xml.R.id.upside_settings_container, UpsidePreferenceFragment())
                .commit()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
