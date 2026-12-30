// FILE: test.kt
// FLAKY: Occasionally fails when run as part of the full ./test.sh suite (non-deterministic).
// Passes when run alone. Reproduces on baseline, not introduced by current work. Suspected cause:
// Kotlin compiler test framework state pollution within a shared JVM.
//
// The Koin compiler plugin leaves `@Monitor` untouched (Kotzilla SDK 3.1+ rewrites it): the golden
// IR has no Kotzilla call, and the function runs as written.
import org.koin.core.annotation.Monitor

@Monitor
fun monitoredFunction(): String {
    return "monitored"
}

fun box(): String {
    val monitored = monitoredFunction()
    return if (monitored == "monitored") "OK" else "FAIL: monitored=$monitored"
}
