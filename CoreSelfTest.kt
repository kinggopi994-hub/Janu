package ai.janu.core

import ai.janu.core.agent.*
import ai.janu.core.lang.*
import ai.janu.core.memory.*
import ai.janu.core.schedule.*
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.exitProcess

private var passed = 0
private val failures = mutableListOf<String>()
private fun check(name: String, cond: Boolean, detail: () -> String = { "" }) {
    if (cond) passed++ else failures += "FAIL: $name ${detail()}"
}

class FakeTool(
    override val name: String,
    override val risk: Risk = Risk.LOW,
    override val externalEffect: Boolean = false,
    private val verifies: Boolean = true,
    private val onRun: () -> Unit = {},
    private val behave: (Int) -> ToolResult = { ToolResult.Success("$name ok") },
) : Tool {
    override val description = name
    val calls = AtomicInteger()
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult { val n = calls.incrementAndGet(); onRun(); return behave(n) }
    override fun verify(args: Map<String, String>, output: String, ctx: ToolContext) = verifies
}

class Env(vararg tools: Tool, policy: AutonomyPolicy = AutonomyPolicy(), maxAttempts: Int = 3) {
    val store = InMemoryTaskStore()
    val registry = ToolRegistry().also { r -> tools.forEach { r.register(it) } }
    val sleeps = mutableListOf<Long>()
    val runner = AgentRunner(registry, store, SafetyGate { policy }, sleeper = { sleeps += it }, maxAttempts = maxAttempts)
    fun add(id: String, vararg toolNames: String, priority: Priority = Priority.NORMAL, dedupe: String? = null, created: Long = 1): AgentTask {
        val steps = toolNames.mapIndexed { i, t -> StepRecord(PlanStep(i, t, emptyMap(), "do $t")) }
        val task = AgentTask(id, id, "goal $id", priority, TaskStatus.PENDING, steps, dedupe, created, created)
        store.insert(task); return task
    }
}

private val ALL = TaskStatus.NON_TERMINAL

fun main() {
    // 1. happy path
    run {
        val a = FakeTool("a"); val b = FakeTool("b")
        val e = Env(a, b); e.add("t1", "a", "b")
        val r = e.runner.run("t1")
        check("happy: completed", r.status == TaskStatus.COMPLETED, { r.status.toString() })
        check("happy: progress 1", r.progress == 1f)
        check("happy: result is last output", r.result == "b ok")
        check("happy: each tool once", a.calls.get() == 1 && b.calls.get() == 1)
        check("happy: history logged", e.store.logs("t1").size >= 3)
    }
    // 2. empty plan is a failure, never a success
    run {
        val e = Env(); e.add("t2")
        check("empty plan fails", e.runner.run("t2").status == TaskStatus.FAILED)
    }
    // 3. recoverable failure retries with backoff
    run {
        val flaky = FakeTool("flaky") { n -> if (n < 3) ToolResult.Failure("offline", true) else ToolResult.Success("ok") }
        val e = Env(flaky); e.add("t3", "flaky")
        val r = e.runner.run("t3")
        check("retry: completed after 3 calls", r.status == TaskStatus.COMPLETED && flaky.calls.get() == 3, { "${r.status} ${flaky.calls}" })
        check("retry: exponential backoff", e.sleeps == listOf(1000L, 2000L), { e.sleeps.toString() })
    }
    // 4. retries are bounded; later steps do not run
    run {
        val dead = FakeTool("dead") { ToolResult.Failure("offline", true) }; val after = FakeTool("after")
        val e = Env(dead, after); e.add("t4", "dead", "after")
        val r = e.runner.run("t4")
        check("bounded retry then FAILED", r.status == TaskStatus.FAILED && dead.calls.get() == 3 && after.calls.get() == 0)
        check("failed step recorded", r.steps[0].status == StepStatus.FAILED && r.steps[0].error == "offline")
    }
    // 5. non-recoverable failure: no retry
    run {
        val bad = FakeTool("bad") { ToolResult.Failure("denied", false) }
        val e = Env(bad); e.add("t5", "bad")
        check("no retry on permanent failure", e.runner.run("t5").status == TaskStatus.FAILED && bad.calls.get() == 1)
    }
    // 6. exceptions become failures, not crashes
    run {
        val boom = FakeTool("boom") { throw IllegalStateException("kaboom") }
        val e = Env(boom); e.add("t6", "boom")
        val r = e.runner.run("t6")
        check("exception -> FAILED", r.status == TaskStatus.FAILED && r.statusReason!!.contains("kaboom"))
    }
    // 7. confirmation gate: nothing happens until the user approves, then exactly once
    run {
        val mail = FakeTool("send_email", risk = Risk.CONFIRM, externalEffect = true)
        val e = Env(mail); e.add("t7", "send_email")
        var r = e.runner.run("t7")
        check("gate: waits", r.status == TaskStatus.AWAITING_CONFIRMATION && mail.calls.get() == 0)
        e.runner.approve("t7")
        r = e.runner.run("t7")
        check("gate: runs once after approval", r.status == TaskStatus.COMPLETED && mail.calls.get() == 1)
        r = e.runner.run("t7")
        check("gate: finished task never re-runs", mail.calls.get() == 1)
    }
    // 8. blocked tool never runs
    run {
        val t = FakeTool("blocked", risk = Risk.BLOCKED)
        val e = Env(t); e.add("t8", "blocked")
        check("blocked tool denied", e.runner.run("t8").status == TaskStatus.FAILED && t.calls.get() == 0)
    }
    // 9. "confirm every step" policy
    run {
        val t = FakeTool("low")
        val e = Env(t, policy = AutonomyPolicy(confirmEveryStep = true)); e.add("t9", "low")
        check("policy: even LOW waits", e.runner.run("t9").status == TaskStatus.AWAITING_CONFIRMATION && t.calls.get() == 0)
    }
    // 10. crash recovery: external-effect step in flight is NOT repeated
    run {
        val first = FakeTool("first"); val mail = FakeTool("send_email", risk = Risk.CONFIRM, externalEffect = true)
        val e = Env(first, mail)
        val steps = listOf(
            StepRecord(PlanStep(0, "first", emptyMap(), "d"), StepStatus.COMPLETED, 1, "ok"),
            StepRecord(PlanStep(1, "send_email", emptyMap(), "send it"), StepStatus.STARTED, 1, approved = true),
        )
        e.store.insert(AgentTask("t10", "t", "g", status = TaskStatus.RUNNING, steps = steps, createdAt = 1, updatedAt = 1))
        e.store.recoverInterrupted(2)
        val r = e.runner.run("t10")
        check("recovery: NEEDS_REVIEW", r.status == TaskStatus.NEEDS_REVIEW, { r.status.toString() })
        check("recovery: email not re-sent, done step not repeated", mail.calls.get() == 0 && first.calls.get() == 0)
        // user checked, the email did go out
        e.runner.resolveReview("t10", ReviewResolution.MARK_DONE)
        val r2 = e.runner.run("t10")
        check("review MARK_DONE completes without sending", r2.status == TaskStatus.COMPLETED && mail.calls.get() == 0)
    }
    // 11. crash recovery: safe (no external effect) step is simply re-run
    run {
        val read = FakeTool("read")
        val e = Env(read)
        val steps = listOf(StepRecord(PlanStep(0, "read", emptyMap(), "d"), StepStatus.STARTED, 1))
        e.store.insert(AgentTask("t11", "t", "g", status = TaskStatus.RUNNING, steps = steps, createdAt = 1, updatedAt = 1))
        e.store.recoverInterrupted(2)
        check("recovery: safe step reruns", e.runner.run("t11").status == TaskStatus.COMPLETED && read.calls.get() == 1)
    }
    // 12. review RERUN executes the step
    run {
        val mail = FakeTool("send_email", risk = Risk.CONFIRM, externalEffect = true)
        val e = Env(mail)
        val steps = listOf(StepRecord(PlanStep(0, "send_email", emptyMap(), "d"), StepStatus.STARTED, 1))
        e.store.insert(AgentTask("t12", "t", "g", status = TaskStatus.NEEDS_REVIEW, steps = steps, createdAt = 1, updatedAt = 1))
        e.runner.resolveReview("t12", ReviewResolution.RERUN)
        check("review RERUN runs once", e.runner.run("t12").status == TaskStatus.COMPLETED && mail.calls.get() == 1)
    }
    // 13. user cancel mid-run is never overwritten
    run {
        lateinit var e: Env
        val one = FakeTool("one"); val three = FakeTool("three")
        val two = FakeTool("two", onRun = { e.store.transition("t13", TaskStatus.CANCELLED, "user", ALL, 5) })
        e = Env(one, two, three); e.add("t13", "one", "two", "three")
        val r = e.runner.run("t13")
        check("cancel: stays CANCELLED", r.status == TaskStatus.CANCELLED && e.store.get("t13")!!.status == TaskStatus.CANCELLED, { r.status.toString() })
        check("cancel: later step not run", three.calls.get() == 0)
    }
    // 14. system stop leaves task resumable with progress kept
    run {
        var stop = false
        val a = FakeTool("a", onRun = { stop = true }); val b = FakeTool("b")
        val e = Env(a, b); e.add("t14", "a", "b")
        val r = e.runner.run("t14") { stop }
        check("stop: PENDING with step 1 kept", r.status == TaskStatus.PENDING && r.steps[0].status == StepStatus.COMPLETED && b.calls.get() == 0, { r.status.toString() })
        stop = false
        val r2 = e.runner.run("t14")
        check("stop: resumes without repeating step 1", r2.status == TaskStatus.COMPLETED && a.calls.get() == 1 && b.calls.get() == 1)
    }
    // 15. verification failure on external effect: no automatic retry, not reported as success
    run {
        val pub = FakeTool("publish", risk = Risk.LOW, externalEffect = true, verifies = false)
        val e = Env(pub); e.add("t15", "publish")
        val r = e.runner.run("t15")
        check("verify fail: FAILED, one call", r.status == TaskStatus.FAILED && pub.calls.get() == 1)
    }
    // 16. verification failure on a pure tool may retry
    run {
        val pure = FakeTool("pure", verifies = false)
        val e = Env(pure); e.add("t16", "pure")
        check("verify fail pure: retried then FAILED", e.runner.run("t16").status == TaskStatus.FAILED && pure.calls.get() == 3)
    }
    // 17. retry() resumes from the failed step only
    run {
        val ok = FakeTool("ok"); var allow = false
        val gate = FakeTool("gate") { if (allow) ToolResult.Success("fine") else ToolResult.Failure("nope", false) }
        val e = Env(ok, gate); e.add("t17", "ok", "gate")
        e.runner.run("t17"); allow = true
        e.runner.retry("t17")
        val r = e.runner.run("t17")
        check("retry(): completes, step 1 not repeated", r.status == TaskStatus.COMPLETED && ok.calls.get() == 1 && gate.calls.get() == 2)
    }
    // 17b. later steps can see earlier outputs
    run {
        var seen: List<String> = emptyList()
        val first = FakeTool("first") { ToolResult.Success("summary text") }
        val second = object : Tool {
            override val name = "second"; override val description = "second"
            override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult { seen = ctx.previousOutputs; return ToolResult.Success("translated") }
        }
        val e = Env(first, second); e.add("t17b", "first", "second"); e.runner.run("t17b")
        check("previousOutputs passed to later step", seen == listOf("summary text"), { seen.toString() })
    }
    // 18. dedupe
    run {
        val e = Env(FakeTool("a")); e.add("t18", "a", dedupe = "k")
        val again = e.store.insert(AgentTask("t18b", "x", "g", dedupeKey = "k", createdAt = 2, updatedAt = 2))
        check("dedupe: duplicate refused", again is InsertResult.Duplicate)
        e.store.transition("t18", TaskStatus.CANCELLED, null, ALL, 3)
        check("dedupe: allowed once finished", e.store.insert(AgentTask("t18c", "x", "g", dedupeKey = "k", createdAt = 4, updatedAt = 4)) is InsertResult.Inserted)
    }
    // 19. priority order
    run {
        val e = Env(FakeTool("a"))
        e.add("low", "a", priority = Priority.LOW, created = 1); e.add("norm", "a", created = 2); e.add("high", "a", priority = Priority.HIGH, created = 3)
        val order = e.store.claimNext(3, 9).map { it.id }
        check("priority order", order == listOf("high", "norm", "low"), { order.toString() })
    }
    // 20. dispatcher: concurrent, each task exactly once
    run {
        val counter = AtomicInteger()
        val slow = FakeTool("slow", onRun = { Thread.sleep(30); counter.incrementAndGet() })
        val e = Env(slow)
        repeat(8) { e.add("d$it", "slow", created = it.toLong()) }
        val t0 = System.currentTimeMillis()
        val done = TaskDispatcher(e.store, e.runner).runPending(4)
        val ms = System.currentTimeMillis() - t0
        check("dispatcher: all complete once", done.size == 8 && done.all { it.status == TaskStatus.COMPLETED } && slow.calls.get() == 8)
        check("dispatcher: actually concurrent", ms < 8 * 30, { "$ms ms" })
        check("dispatcher: second pass does nothing", TaskDispatcher(e.store, e.runner).runPending(4).isEmpty())
    }
    // 21. dispatcher survives a crashing task
    run {
        val e = Env(FakeTool("a"))
        e.add("ghost", "missing_tool"); e.add("fine", "a")
        val done = TaskDispatcher(e.store, e.runner).runPending(2)
        check("dispatcher: isolates failures", e.store.get("ghost")!!.status == TaskStatus.FAILED && e.store.get("fine")!!.status == TaskStatus.COMPLETED && done.size == 2)
    }

    // ---- schedule ----
    val ist = ZoneId.of("Asia/Kolkata")
    fun ms(s: String, z: ZoneId = ist) = ZonedDateTime.parse(s).withZoneSameInstant(z).toInstant().toEpochMilli()
    run {
        val after = ms("2026-12-12T08:00:00+05:30")
        check("daily", nextRun(ScheduleRule.Daily(7, 30), after, ist) == ms("2026-12-13T07:30:00+05:30"))
        check("daily later today", nextRun(ScheduleRule.Daily(21, 0), after, ist) == ms("2026-12-12T21:00:00+05:30"))
        check("weekly (Sat -> Mon)", nextRun(ScheduleRule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), 9, 0), after, ist) == ms("2026-12-14T09:00:00+05:30"))
        check("weekly empty -> null", nextRun(ScheduleRule.Weekly(emptySet(), 9, 0), after, ist) == null)
        check("once past -> null", nextRun(ScheduleRule.Once(after - 1), after, ist) == null)
        check("once future", nextRun(ScheduleRule.Once(after + 5), after, ist) == after + 5)
        val start = ms("2026-12-12T00:00:00+05:30")
        check("every 60min", nextRun(ScheduleRule.EveryMinutes(60, start), start + 150 * 60_000, ist) == start + 180 * 60_000)
        val ny = ZoneId.of("America/New_York")
        val gap = nextRun(ScheduleRule.Daily(2, 30), ms("2027-03-13T03:00:00-05:00", ny), ny)
        check("DST gap day still fires, later than 'after'", gap != null && gap > ms("2027-03-13T03:00:00-05:00", ny))
    }
    run {
        val store = InMemoryJobStore(); val svc = ScheduleService(store, ist)
        val t0 = ms("2026-12-12T00:00:00+05:30")
        val due = ms("2026-12-12T07:30:00+05:30")
        store.save(ScheduledJob("j1", "Morning summary", "summarise my day", ScheduleRule.Daily(7, 30), nextRunAt = due))
        val seen = mutableListOf<String>()
        val submitter = TaskSubmitter { _, _, key -> if (key in seen) false else { seen += key; true } }
        check("tick: not due yet", svc.tick(t0, submitter) == 0)
        check("tick: fires once when due", svc.tick(due + 3_600_000, submitter) == 1)
        check("tick: same moment does not double fire", svc.tick(due + 3_600_000, submitter) == 0)
        // phone off for 3 days: one run, not three
        val later = due + 3 * 86_400_000L + 3_600_000
        check("tick: missed days coalesce into one run", svc.tick(later, submitter) == 1 && seen.size == 2)
        check("tick: next slot is in the future", store.all()[0].nextRunAt!! > later)
        svc.pause("j1")
        check("paused job never fires", svc.tick(later + 10 * 86_400_000L, submitter) == 0)
        svc.resume("j1", later); svc.cancel("j1")
        check("cancelled job removed", store.all().isEmpty())
    }
    run {
        val store = InMemoryJobStore(); val svc = ScheduleService(store, ist)
        val at = ms("2026-12-12T10:00:00+05:30")
        store.save(ScheduledJob("once", "t", "g", ScheduleRule.Once(at), nextRunAt = at))
        svc.tick(at + 1, TaskSubmitter { _, _, _ -> true })
        check("one-time job disables itself", !store.all()[0].enabled && store.all()[0].nextRunAt == null)
    }

    // ---- wake phrase ----
    for (ok in listOf("hey janu", "Hey Janu!", "hey jaanu", "hey januu", "hay janu", "hey jhanu", "hey zanu", "hey ja nu", "ok janu", "janu", "హే జాను", "hey janu what's the time"))
        check("wake accepts '$ok'", WakePhrase.match(ok) != null)
    for (no in listOf("hey john", "hey june", "hello there", "janus is a god", "what is janu", "hey sanu", "", "hey"))
        check("wake rejects '$no'", WakePhrase.match(no) == null)
    check("wake extracts command", WakePhrase.match("hey janu set an alarm for six")?.command == "set an alarm for six")
    check("wake extracts Telugu command", WakePhrase.match("హే జాను ఈ రోజు వాతావరణం ఎలా ఉంది")?.command == "ఈ రోజు వాతావరణం ఎలా ఉంది")

    // ---- language ----
    check("lang english", LanguageDetector.detect("What is the capital of France?") == Lang.ENGLISH)
    check("lang telugu script", LanguageDetector.detect("నాకు సహాయం కావాలి") == Lang.TELUGU)
    check("lang roman telugu", LanguageDetector.detect("nenu repu exam ki chadivi vellali") == Lang.TELUGU_ROMAN)
    check("lang tanglish with english", LanguageDetector.detect("ee PDF ni summarize chey please, chala long ga undi") == Lang.TELUGU_ROMAN)
    check("lang mixed script", LanguageDetector.detect("నాకు this document కావాలి") == Lang.MIXED)
    check("lang tts locale", LanguageDetector.speechLocale(Lang.TELUGU) == "te-IN" && LanguageDetector.speechLocale(Lang.ENGLISH) == "en-IN")

    // ---- memory ----
    run {
        val now = 1_800_000_000_000L
        val items = listOf(
            MemoryItem("1", MemoryKind.LEARNING, "Studying Newton's laws of motion for the physics exam on Friday", setOf("physics"), now - 86_400_000, "user said"),
            MemoryItem("2", MemoryKind.PREFERENCE, "Prefers explanations in simple Telugu-English", emptySet(), now - 9 * 86_400_000, "user said"),
            MemoryItem("3", MemoryKind.FACT, "నా పరీక్ష శుక్రవారం ఉంది", emptySet(), now, "user said"),
        )
        check("memory: finds physics", MemoryRetriever.search(items, "help me revise physics", 5, now).firstOrNull()?.item?.id == "1")
        check("memory: finds Telugu word", MemoryRetriever.search(items, "పరీక్ష ఎప్పుడు", 5, now).firstOrNull()?.item?.id == "3")
        check("memory: unrelated query -> nothing (never invents)", MemoryRetriever.search(items, "recipe for biryani", 5, now).isEmpty())
        check("memory: prompt admits when empty", MemoryRetriever.renderForPrompt(emptyList()).contains("nothing relevant"))
    }

    if (failures.isNotEmpty()) { println(failures.joinToString("\n")); println("\n${failures.size} FAILED, $passed passed"); exitProcess(1) }
    println("ALL $passed CHECKS PASSED")
}
