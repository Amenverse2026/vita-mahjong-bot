package com.vitamahjong.bot.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vitamahjong.bot.data.BotStateBus
import com.vitamahjong.bot.databinding.ActivityMainBinding
import com.vitamahjong.bot.service.BotForegroundService
import com.vitamahjong.bot.service.MahjongAccessibilityService
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val intent = Intent(this, BotForegroundService::class.java).apply {
                    action = BotForegroundService.ACTION_INIT_PROJECTION
                    putExtra(BotForegroundService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(BotForegroundService.EXTRA_PROJECTION_DATA, result.data)
                }
                ContextCompat.startForegroundService(this, intent)
                Toast.makeText(this, "Overlay launched! Open Vita Mahjong.", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        binding.btnOverlayPermission.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "Overlay permission already granted", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnAccessibilityPermission.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnScreenCapture.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Please grant Overlay permission first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }

        binding.btnStart.setOnClickListener {
            val intent = Intent(this, BotForegroundService::class.java).apply {
                action = BotForegroundService.ACTION_START_BOT
            }
            ContextCompat.startForegroundService(this, intent)
        }

        binding.btnStop.setOnClickListener {
            val intent = Intent(this, BotForegroundService::class.java).apply {
                action = BotForegroundService.ACTION_STOP_BOT
            }
            startService(intent)
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        lifecycleScope.launch {
            BotStateBus.runtimeState.collectLatest { state ->
                binding.tvStatus.text = "Status: ${state.status.name} — ${state.statusMessage}"
                binding.tvMetrics.text =
                    "Pairs cleared: ${state.pairsCleared}  |  Tiles: ${state.tilesDetected}  |  Free: ${state.selectableCount}"
                if (state.lastError != null) {
                    binding.tvError.visibility = View.VISIBLE
                    binding.tvError.text = state.lastError
                } else {
                    binding.tvError.visibility = View.GONE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = MahjongAccessibilityService.isConnected()

        binding.btnOverlayPermission.text =
            if (overlayOk) "✓ Overlay Permission Granted" else "Grant Overlay Permission"
        binding.btnAccessibilityPermission.text =
            if (a11yOk) "✓ Accessibility Service Enabled" else "Enable Accessibility Service"
    }
}
