package com.gus.pyroigniter

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import android.content.Intent
import com.gus.pyroigniter.ui.IgniterApp
import com.gus.pyroigniter.ui.SplashScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm: IgniterViewModel by viewModels()
    private val store by lazy { StoreHooks(applicationContext) }

    private val requiredPermissions: Array<String> =
        if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            if (res.values.all { it }) vm.scan()
            else Toast.makeText(this, "Bluetooth permission is required", Toast.LENGTH_LONG).show()
        }

    private fun hasPermissions() = requiredPermissions.all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        lifecycleScope.launch {
            vm.toasts.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_SHORT).show() }
        }
        lifecycleScope.launch {
            vm.armedEvents.collect {
                val v = getSystemService(Vibrator::class.java)
                v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120, 80, 120), -1))
            }
        }

        val firstLaunch = savedInstanceState == null
        setContent {
          // The app starts underneath; the splash sits on top for a moment on a fresh launch (tap to skip).
          var splash by rememberSaveable { mutableStateOf(firstLaunch) }
          Box(Modifier.fillMaxSize()) {
            IgniterApp(
                vm = vm,
                store = store,
                onScan = { if (hasPermissions()) vm.scan() else permLauncher.launch(requiredPermissions) },
                onShare = { name, json ->
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_SUBJECT, "PyroIgniter show: $name")
                        putExtra(Intent.EXTRA_TEXT, json)
                    }
                    startActivity(Intent.createChooser(send, "Export show"))
                },
            )
            if (splash) SplashScreen { splash = false }
          }
        }
    }

    // Every time the app is opened (or brought back), look for a newer version.
    override fun onStart() {
        super.onStart()
        store.onStart()
    }

    override fun onResume() {
        super.onResume()
        store.onResume()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the screen (home button, lock, incoming call) always disarms.
        vm.onBackground()
    }
}
