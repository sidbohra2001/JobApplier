package com.jobapplier

import android.app.Application
import com.jobapplier.core.data.JobMatcher
import com.jobapplier.core.data.JobRepository
import com.jobapplier.core.data.SecureKeyStore
import com.jobapplier.core.data.SettingsStore
import com.jobapplier.core.database.JobApplierDatabase
import com.jobapplier.core.network.CareerBoardsClient
import com.jobapplier.core.network.GeminiClient

class AppContainer(val application: Application) {
    val keyStore = SecureKeyStore(application)
    val settingsStore = SettingsStore(application)
    val database = JobApplierDatabase.build(application)
    val careerBoardsClient = CareerBoardsClient()
    val geminiClient = GeminiClient()
    val matcher = JobMatcher(geminiClient)
    val jobRepository = JobRepository(
        jobDao = database.jobDao(),
        careerSiteDao = database.careerSiteDao(),
        coverLetterDao = database.coverLetterDao(),
        careerBoardsClient = careerBoardsClient,
        geminiClient = geminiClient,
        matcher = matcher
    )

    fun readBundledCareerSitesJson(): String =
        runCatching {
            application.assets.open("default_career_sites.json").bufferedReader().use { it.readText() }
        }.getOrDefault("[]")
}

class JobApplierApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
