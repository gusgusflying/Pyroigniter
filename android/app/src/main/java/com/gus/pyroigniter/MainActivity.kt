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
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm: IgniterViewModel by viewModels()
    private val updater by lazy { com.gus.pyroigniter.update.AppUpdater(applicationContext) }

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

        setContent {
            IgniterApp(
                vm = vm,
                updater = updater,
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
        }
    }

    // Every time the app is opened (or brought back), look for a newer version.
    override fun onStart() {
        super.onStart()
        updater.check()
    }

    override fun onResume() {
        super.onResume()
        updater.onResume()               // back from "Install unknown apps"
    }

    override fun onStop() {
        super.onStop()
        // Leaving the screen (home button, lock, incoming call) always disarms.
        vm.onBackground()
    }
}
