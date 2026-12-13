package com.andrerinas.openheadunit.plugin

import android.Manifest
import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.app.ActivityCompat
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.dashcam.DashcamPolicy
import com.andrerinas.openheadunit.dashcam.DashcamService
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.view.DashcamButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Everything optional that ships in the `full` flavor. `core` has no copy of this class, so its
 * [PluginLoader] finds nothing and none of the dashcam code exists in that build at all.
 */
object FullPlugins {
    @JvmStatic
    fun install() {
        PluginRegistry.installOverlay(DashcamOverlayPlugin)
        PluginRegistry.installSettings(DashcamSettingsPlugin)
    }
}

private const val DASHCAM_PERMISSION_REQUEST = 5501

private object DashcamOverlayPlugin : OverlayPlugin {
    private var pendingPlay = false

    override fun permissionRequestCode(): Int = DASHCAM_PERMISSION_REQUEST

    override fun createOverlayButton(context: Context): View? {
        if (!Settings(context).dashcamEnabled) return null
        val button = DashcamButton(context)
        button.onToggle = { play ->
            if (play) DashcamService.play(context) else DashcamService.pause(context)
        }
        button.onSaveNow = { DashcamService.saveNow(context) }
        button.onNeedPermission = {
            (context as? Activity)?.let { activity ->
                pendingPlay = true
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.CAMERA),
                    DASHCAM_PERMISSION_REQUEST,
                )
            }
        }
        val density = context.resources.displayMetrics.density
        val size = (64 * density).toInt()
        val margin = (12 * density).toInt()
        button.layoutParams = FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(margin, margin, margin, margin)
        }
        return button
    }

    override fun onPermissionResult(context: Context, requestCode: Int, granted: Boolean) {
        if (requestCode != DASHCAM_PERMISSION_REQUEST || !granted || !pendingPlay) return
        pendingPlay = false
        DashcamService.play(context)
    }
}

private object DashcamSettingsPlugin : SettingsPlugin {
    override fun entries(context: Context, reload: () -> Unit): List<SettingItem> {
        val settings = Settings(context)
        val enable = SettingItem.SettingEntry(
            stableId = "dashcamEnabled",
            nameResId = R.string.dashcam_enable,
            helpResId = R.string.dashcam_enable_help,
            value = context.getString(if (settings.dashcamEnabled) R.string.enabled else R.string.disabled),
            onClick = {
                settings.dashcamEnabled = !settings.dashcamEnabled
                reload()
            },
        )
        val window = SettingItem.SettingEntry(
            stableId = "dashcamWindow",
            nameResId = R.string.dashcam_window,
            helpResId = R.string.dashcam_window_help,
            value = context.getString(
                R.string.dashcam_seconds_format,
                DashcamPolicy.clampWindow(settings.dashcamRollingWindowSeconds).toString(),
            ),
            onClick = {
                val choices = DashcamPolicy.WINDOW_CHOICES_SECONDS
                val labels = choices.map { context.getString(R.string.dashcam_seconds_format, it.toString()) }.toTypedArray()
                MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
                    .setTitle(R.string.dashcam_window)
                    .setSingleChoiceItems(
                        labels,
                        choices.indexOf(DashcamPolicy.clampWindow(settings.dashcamRollingWindowSeconds)),
                    ) { dialog, which ->
                        settings.dashcamRollingWindowSeconds = choices[which]
                        dialog.dismiss()
                        reload()
                    }
                    .show()
            },
        )
        return listOf(enable, window)
    }
}
