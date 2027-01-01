package com.tempmail.app

import android.app.Application
import com.tempmail.app.data.local.AppPrefs
import com.tempmail.app.data.local.CredentialStore
import com.tempmail.app.data.local.MailCacheStore
import com.tempmail.app.data.remote.AdminApi
import com.tempmail.app.data.remote.ApiClient
import com.tempmail.app.data.remote.TempMailApi
import com.tempmail.app.data.repo.AdminRepository
import com.tempmail.app.data.repo.MailboxRepository

/**
 * Manual dependency container.
 *
 * A DI framework would add a build-time code generator (and therefore CI risk)
 * for an application with four collaborators, so the graph is assembled here and
 * exposed as plain properties.
 */
class TempMailApp : Application() {

    lateinit var prefs: AppPrefs
        private set
    lateinit var credentials: CredentialStore
        private set
    lateinit var mailCache: MailCacheStore
        private set

    lateinit var apiClient: ApiClient
        private set
    lateinit var tempMailApi: TempMailApi
        private set
    lateinit var adminApi: AdminApi
        private set

    lateinit var mailboxRepository: MailboxRepository
        private set
    lateinit var adminRepository: AdminRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        prefs = AppPrefs(this)
        credentials = CredentialStore(this)
        mailCache = MailCacheStore(this)

        apiClient = ApiClient(language = { prefs.language })
        tempMailApi = TempMailApi(apiClient)
        adminApi = AdminApi(apiClient)

        mailboxRepository = MailboxRepository(
            prefs = prefs,
            credentials = credentials,
            cache = mailCache,
            api = tempMailApi,
        )
        adminRepository = AdminRepository(
            prefs = prefs,
            credentials = credentials,
            adminApi = adminApi,
            userApi = tempMailApi,
        )

        // A pre-filled base URL (set at build time, e.g. by CI) seeds the field
        // the first time the app runs so the user need not type it.
        if (prefs.baseUrl.isBlank() && BuildConfig.DEFAULT_API_BASE_URL.isNotBlank()) {
            prefs.baseUrl = ApiClient.normalizeBaseUrl(BuildConfig.DEFAULT_API_BASE_URL)
        }

        mailboxRepository.loadFromStorage()
    }

    companion object {
        /** Set in [onCreate]; used by the Compose layer to reach the graph. */
        lateinit var instance: TempMailApp
            private set

        fun get(): TempMailApp = instance
    }
}
