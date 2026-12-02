// FILE: test.kt
// The Koin compiler plugin leaves a `@Monitor` class untouched (Kotzilla SDK 3.1+ rewrites it): the
// golden IR has no Kotzilla call, and every function runs as written.
import org.koin.core.annotation.Monitor

@Monitor
class MonitoredService {
    fun getValue(): Int = 42
    fun getMessage(): String = "hello"
}

fun box(): String {
    val service = MonitoredService()
    val value = service.getValue()
    val message = service.getMessage()
    return if (value == 42 && message == "hello") "OK" else "FAIL: value=$value message=$message"
}
