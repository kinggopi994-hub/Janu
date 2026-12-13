plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

// Pure Kotlin: no Android dependencies, so the agent logic is tested on any JVM.
tasks.register<JavaExec>("selfTest") {
    group = "verification"
    description = "Runs the JANU core self-tests (fails the build on any failed check)."
    classpath = java.sourceSets.getByName("test").runtimeClasspath
    mainClass.set("ai.janu.core.CoreSelfTestKt")
}
tasks.named("check") { dependsOn("selfTest") }
