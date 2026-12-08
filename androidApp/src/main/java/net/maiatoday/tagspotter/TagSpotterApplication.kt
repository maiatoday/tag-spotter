package net.maiatoday.tagspotter

import android.app.Application
import net.maiatoday.tagspotter.core.database.SpotDatabase
import net.maiatoday.tagspotter.core.database.SpotRepository
import net.maiatoday.tagspotter.core.settings.SettingsRepository
import net.maiatoday.tagspotter.di.secretsModule
import net.maiatoday.tagspotter.di.androidAiModule
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.initialize
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.adk.kt.runners.Runner
import net.maiatoday.tagspotter.appfunctions.AndroidAppFunctionAuthSyncBridge
import net.maiatoday.tagspotter.appfunctions.AndroidAppFunctionIntentFactory
import net.maiatoday.tagspotter.core.a2ui.engine.getJetpackHybridCatalogSchemaJson
import net.maiatoday.tagspotter.core.agent.ChatTitleGenerator
import net.maiatoday.tagspotter.core.agent.createAndroidChatTitleGenerator
import net.maiatoday.tagspotter.core.agent.createAndroidTagAlongRunner
import net.maiatoday.tagspotter.core.domain.domainModule
import net.maiatoday.tagspotter.core.location.LocationProvider
import net.maiatoday.tagspotter.feature.appfunctions.AppFunctionAuthSyncBridge
import net.maiatoday.tagspotter.feature.appfunctions.AppFunctionIntentFactory
import net.maiatoday.tagspotter.feature.main.initKoin
import net.maiatoday.tagspotter.feature.tagalong.di.tagalongModule
import net.maiatoday.tagspotter.feature.tagalong.ui.TagAlongRunnerProvider
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.dsl.module
import org.osmdroid.config.Configuration

val androidAgentModule = module {
    single<Runner> {
        createAndroidTagAlongRunner(
            hybridSpotRepository = get(),
            locationProvider = getOrNull<LocationProvider>(),
            catalogSchemaJson = getJetpackHybridCatalogSchemaJson(context = androidContext())
        )
    }
    single<TagAlongRunnerProvider> {
        val richRunner = get<Runner>()
        val hybridSpotRepository = get<net.maiatoday.tagspotter.core.sync.HybridSpotRepository>()
        val locationProvider = getOrNull<LocationProvider>()
        val lock = Any()
        var plainRunner: Runner? = null

        object : TagAlongRunnerProvider {
            override fun getRunner(): Runner = richRunner

            override fun getRunner(richUiEnabled: Boolean): Runner {
                if (richUiEnabled) return richRunner
                return synchronized(lock) {
                    plainRunner ?: createAndroidTagAlongRunner(
                        hybridSpotRepository = hybridSpotRepository,
                        locationProvider = locationProvider,
                        enableRichUi = false
                    ).also { plainRunner = it }
                }
            }
        }
    }
    single<ChatTitleGenerator> {
        createAndroidChatTitleGenerator()
    }
}

val androidAppFunctionsModule = module {
    single<AppFunctionIntentFactory> {
        AndroidAppFunctionIntentFactory(context = androidContext())
    }
    single<AppFunctionAuthSyncBridge> {
        AndroidAppFunctionAuthSyncBridge(
            spotRepository = get(),
            authService = get(),
            syncManager = get()
        )
    }
}

open class TagSpotterApplication : Application() {

    // Database and repository singletons delegated to Koin so ImportPackWorker,
    // Gallery, and TagAlong share the exact same SpotDatabase instance.
    open val database: SpotDatabase
        get() = GlobalContext.get().get()
    open val repository: SpotRepository
        get() = GlobalContext.get().get()
    open val settingsRepository: SettingsRepository
        get() = GlobalContext.get().get()

    override fun onCreate() {
        super.onCreate()
        
        // Initialize Firebase and App Check
        val firebaseApp = Firebase.initialize(this) ?: FirebaseApp.getInstance()
        val appCheck = FirebaseAppCheck.getInstance()
        if (BuildConfig.DEBUG) {
            if (BuildConfig.APP_CHECK_DEBUG_TOKEN.isNotEmpty()) {
                // Firebase App Check's DebugAppCheckProvider reads the debug secret from
                // SharedPreferences (not System.setProperty). Seed it synchronously before
                // installing DebugAppCheckProviderFactory so local.properties' token is used.
                getSharedPreferences(
                    "com.google.firebase.appcheck.debug.store.${firebaseApp.persistenceKey}",
                    MODE_PRIVATE
                ).edit()
                    .putString(
                        "com.google.firebase.appcheck.debug.DEBUG_SECRET",
                        BuildConfig.APP_CHECK_DEBUG_TOKEN
                    )
                    .commit()
            }
            appCheck.installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
        } else {
            appCheck.installAppCheckProviderFactory(
                PlayIntegrityAppCheckProviderFactory.getInstance()
            )
        }
        
        initKoin(
            listOf(
                secretsModule,
                androidAiModule,
                domainModule,
                androidAgentModule,
                androidAppFunctionsModule,
                tagalongModule
            )
        ).apply {
            androidContext(this@TagSpotterApplication)
        }
        
        // OSMDroid requires a custom user-agent value to load map tiles
        Configuration.getInstance().userAgentValue = packageName
    }
}
