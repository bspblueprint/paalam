package androidx.test.platform.app

object InstrumentationRegistry {
    class I { val targetContext: android.content.Context get() = TODO() }
    fun getInstrumentation(): I = TODO()
}
