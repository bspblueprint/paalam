// Stand-ins for the few AndroidX pieces that can't be downloaded without Google's server.
// Only used to type-check the app's Android code; the real build uses the real libraries.
@file:Suppress("UNUSED_PARAMETER")

package androidx.activity

open class ComponentActivity : android.app.Activity()
fun ComponentActivity.enableEdgeToEdge() {}
