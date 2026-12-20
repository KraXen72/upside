package io.github.kraxen72.upside.sample

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kraxen72.upside.compose.UpsideSettingsSection
import io.github.kraxen72.upside.compose.UpsideSignInBanner
import io.github.kraxen72.upside.compose.UpsideUpdateHost
import io.github.kraxen72.upside.xml.UpsideSettingsActivity

/** Shows the Compose UI, and opens the XML settings screen for comparison. */
class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                val snackbars = remember { SnackbarHostState() }
                UpsideUpdateHost(snackbars)
                Scaffold(
                    topBar = { TopAppBar(title = { Text("Upside sample ${BuildConfig.VERSION_NAME}") }) },
                    snackbarHost = { SnackbarHost(snackbars) },
                ) { padding ->
                    Column(Modifier.padding(padding).padding(16.dp)) {
                        UpsideSignInBanner()
                        UpsideSettingsSection()
                        OutlinedButton(onClick = { startActivity(Intent(this@MainActivity, UpsideSettingsActivity::class.java)) }) {
                            Text("XML settings")
                        }
                    }
                }
            }
        }
    }
}
