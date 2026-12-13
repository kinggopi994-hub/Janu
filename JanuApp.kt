package ai.janu.app

import ai.janu.app.data.*
import ai.janu.app.engine.*
import ai.janu.core.agent.AgentRunner
import ai.janu.core.agent.AutonomyPolicy
import ai.janu.core.agent.SafetyGate
import ai.janu.core.agent.TaskDispatcher
import ai.janu.core.agent.ToolRegistry
import ai.janu.core.model.ModelProvider
import ai.janu.core.schedule.ScheduleService
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class JanuApp : Application() {
    lateinit var services: JanuServices
        private set

    /** True while any JANU screen is visible. Tools use it: Android blocks starting screens from the background. */
    @Volatile var isVisible = false
        private set
    private var started = 0

    override fun onCreate() {
        super.onCreate()
        services = JanuServices(this)
        Notifier.ensureChannels(this)
        services.start()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++; isVisible = true }
            override fun onActivityStopped(a: Activity) { started--; isVisible = started > 0 }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

val Context.services: JanuServices get() = (applicationContext as JanuApp).services
val Context.januApp: JanuApp get() = applicationContext as JanuApp

/** One place that wires the app together. Deliberately simple; swap for DI if the app grows. */
class JanuServices(val app: JanuApp) {
    val db: JanuDatabase = Room.databaseBuilder(app, JanuDatabase::class.java, "janu.db").build()
    val store = RoomTaskStore(db)
    val scheduler = ScheduleService(RoomJobStore(db))
    val secrets = SecretStore(app)
    val settings = SettingsRepo(app)
    val tools = ToolRegistry()

    @Volatile var policy = AutonomyPolicy()
    val runner = AgentRunner(tools, store, SafetyGate { policy })
    val dispatcher = TaskDispatcher(store, runner)

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val planner = LlmPlanner(this)
    val engine = TaskEngine(this)
    val assistant = Assistant(this)

    init { registerTools(this) }

    fun start() {
        appScope.launch { settings.flow.collect { policy = AutonomyPolicy(confirmEveryStep = it.confirmEveryStep) } }
        engine.ensureScheduleTick()
    }

    /** Blocking (reads settings). Call from a background thread. Null = nothing usable configured yet. */
    fun activeProvider(): ModelProvider? {
        val s = runBlocking { settings.flow.first() }
        val key = secrets.get(SecretStore.PROVIDER_KEY)
        return Providers.build(s, key)
    }
}
