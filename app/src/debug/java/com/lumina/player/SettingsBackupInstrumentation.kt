package com.lumina.player

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import org.json.JSONObject

/** Debug-only: exercises the actual Android SharedPreferences and settings JSON entry points. */
class SettingsBackupInstrumentation : Instrumentation() {
    private var fixtureMode: String? = null
    private var fixtureAccent: String? = null
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        fixtureMode = arguments?.getString("themeFixture")
        fixtureAccent = arguments?.getString("themeAccent")
        start()
    }

    override fun onStart() {
        val ctx = targetContext
        val prefs = ctx.getSharedPreferences("lumina", 0)
        fixtureMode?.let { mode ->
            val applied = prefs.edit().putInt("theme", mode.toInt()).putInt("appearance_accent", fixtureAccent?.toInt() ?: 0)
                .putInt("overlay_accent", 3).putInt("overlay_tint", 0xFF8A2200.toInt())
                .putInt("popup_tint", 0xFF007700.toInt()).putString("popup_foreground", "Dark")
                .putBoolean("overlay_contrast", false).remove("appearance_follow_player").putInt("overlay_seconds", 0).commit()
            check(applied)
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "Theme fixture ready: $mode") })
            return
        }
        val original = prefs.all.toMap()
        val result = runCatching {
            for ((i, order) in VideoOrder.entries.withIndex()) {
                val descending = i % 2 == 0
                val folder = i % luminaFolderSortLabels.size
                check(prefs.edit().putString("library_sort", order.name)
                    .putBoolean("library_sort_desc", descending).putInt("library_folder_sort", folder)
                    .putInt("library_grid_columns", 4).putBoolean("library_compact", true)
                    .putBoolean("library_sizes", false).putBoolean("library_duration", false)
                    .putBoolean("library_resolution", true).putBoolean("library_duration_badge", false)
                    .putBoolean("library_queue", false).putBoolean("library_resume_card", false).commit())
                val exported = proExportSettings(ctx).toString(Charsets.UTF_8)
                val data = JSONObject(exported).getJSONObject("settings").getJSONObject("player")
                check(data.getString("library_sort") == order.name)
                check(data.getBoolean("library_sort_desc") == descending)
                check(data.getInt("library_folder_sort") == folder)
                check(prefs.edit().putString("library_sort", "Name").putBoolean("library_sort_desc", !descending)
                    .putInt("library_folder_sort", (folder + 1) % 5).putInt("library_grid_columns", 2)
                    .putBoolean("library_compact", false).putBoolean("library_sizes", true)
                    .putBoolean("library_duration", true).putBoolean("library_resolution", false)
                    .putBoolean("library_duration_badge", true).putBoolean("library_queue", true)
                    .putBoolean("library_resume_card", true).commit())
                proApplySettings(ctx, proPreviewSettings(ctx, exported))
                check(prefs.getString("library_sort", "") == order.name)
                check(prefs.getBoolean("library_sort_desc", !descending) == descending)
                check(prefs.getInt("library_folder_sort", -1) == folder)
                check(prefs.getInt("library_grid_columns", 0) == 4)
                check(prefs.getBoolean("library_compact", false))
                check(!prefs.getBoolean("library_sizes", true) && !prefs.getBoolean("library_duration", true))
                check(prefs.getBoolean("library_resolution", false) && !prefs.getBoolean("library_duration_badge", true))
                check(!prefs.getBoolean("library_queue", true) && !prefs.getBoolean("library_resume_card", true))
            }
            check(prefs.edit().putInt("pro_gesture_skip_seconds", 30)
                .putBoolean("pro_gesture_double_sides", false)
                .putInt("pro_gesture_hold_millis", 650)
                .putString("pro_gesture_hold_action", "Lock")
                .putInt("pro_gesture_seek_tenths", 17)
                .putInt("library_facet_Shape", 2)
                .putInt("library_facet_Search", 1).commit())
            val settingsWithGestures = proExportSettings(ctx).toString(Charsets.UTF_8)
            check(prefs.edit().putInt("pro_gesture_skip_seconds", 5)
                .putBoolean("pro_gesture_double_sides", true)
                .putInt("pro_gesture_hold_millis", 350)
                .putString("pro_gesture_hold_action", "Off")
                .putInt("pro_gesture_seek_tenths", 5)
                .putInt("library_facet_Shape", 0)
                .putInt("library_facet_Search", 0).commit())
            proApplySettings(ctx, proPreviewSettings(ctx, settingsWithGestures))
            val gestures = readProGestureSettings(ctx)
            check(gestures.skipSeconds == 30 && !gestures.doubleSides && gestures.holdMillis == 650)
            check(gestures.holdAction == ProGestureHold.Lock && gestures.seekSensitivity == 1.7f)
            check(prefs.getInt("library_facet_Shape", 0) == 2 && prefs.getInt("library_facet_Search", 0) == 1)
            val legacy = """{"format":"com.lumina.player.settings","version":1,"settings":{"player":{"library_sort":"Name"}}}"""
            check(prefs.edit().putBoolean("library_sort_desc", false).putInt("library_folder_sort", 3).commit())
            proApplySettings(ctx, proPreviewSettings(ctx, legacy))
            check(prefs.getString("library_sort", "") == "Name")
            check(!prefs.getBoolean("library_sort_desc", true) && prefs.getInt("library_folder_sort", -1) == 3)
            check(prefs.edit().remove("library_sort_desc").commit())
            check(!JSONObject(proExportSettings(ctx).toString(Charsets.UTF_8)).getJSONObject("settings")
                .getJSONObject("player").getBoolean("library_sort_desc"))
            check(runCatching { proPreviewSettings(ctx, legacy.replace("\"Name\"", "\"Invalid\"")) }.isFailure)
            check(prefs.edit().putString("library_sort", "Recent").remove("library_sort_desc").commit())
            val explicit = """{"format":"com.lumina.player.settings","version":1,"settings":{"player":{"library_sort":"Name","library_sort_desc":true}}}"""
            proApplySettings(ctx, proPreviewSettings(ctx, explicit))
            check(prefs.contains("library_sort_desc") && prefs.getBoolean("library_sort_desc", false))

        }
        // The disposable test app returns to its pre-test settings.
        val editor = prefs.edit().clear()
        original.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> Unit
            }
        }
        val restored = editor.commit()
        finish(if (result.isSuccess && restored) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", result.fold({ if (restored) "\nVerified 8 sort backup round trips, direction, folder sort, display options, legacy import and invalid value rejection; gestures and filters restored\n" else "\nRestore failed\n" }, { "\n${it.stackTraceToString()}\n" }))
        })
    }
}
