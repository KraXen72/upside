package io.github.kraxen72.upside.sample

import android.app.Application
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideConfig

class SampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Upside.init(
            this,
            UpsideConfig(
                repo = "friends/sample",
                githubClientId = "sample-client",
                githubClientSecret = "sample-secret",
                notificationIcon = R.drawable.ic_sample_update,
                githubUrl = BuildConfig.FAKE_GITHUB_URL,
                githubApiUrl = BuildConfig.FAKE_GITHUB_URL,
                requiresSignIn = !BuildConfig.PUBLIC_REPO,
            ),
        )
    }
}
