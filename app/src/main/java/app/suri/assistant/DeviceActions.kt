package app.suri.assistant

import android.app.SearchManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings

/**
 * Device actions — the APK-native half of the assistant's hands.
 * Routed from AssistantService; every handler returns a spoken reply.
 */
object DeviceActions {
    private var torchOn = false

    private val APPS = mapOf(
        "youtube" to "com.google.android.youtube",
        "whatsapp" to "com.whatsapp",
        "instagram" to "com.instagram.android",
        "chrome" to "com.android.chrome",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "settings" to "com.android.settings",
        "termux" to "com.termux",
        "play store" to "com.android.vending",
        "spotify" to "com.spotify.music",
        "photos" to "com.google.android.apps.photos",
        "telegram" to "org.telegram.messenger",
    )

    fun handle(ctx: Context, raw: String): String {
        val t = raw.lowercase().trim()
        return when {
            "torch" in t || "flash" in t -> torch(ctx, t)
            "volume" in t || ("sound" in t && ("up" in t || "down" in t)) ->
                volume(ctx, t)
            "brightness" in t || "screen light" in t -> brightness(ctx, t)
            "battery" in t || "charge" in t -> battery(ctx)
            "clipboard" in t -> clipboard(ctx)
            t.startsWith("call ") || "phone lagao" in t -> dial(ctx, t)
            "youtube" in t -> youtube(ctx, t)
            t.startsWith("google ") -> google(ctx, t)
            "wifi" in t || "wi-fi" in t -> wifiPanel(ctx)
            "bluetooth" in t -> openSettings(ctx,
                "android.settings.BLUETOOTH_SETTINGS")
            "paste" in t -> paste()
            "go back" in t || t == "back" -> global(
                AssistantAccessibilityService.BACK, "Back ho gaya.")
            "recent apps" in t -> global(
                AssistantAccessibilityService.RECENTS, "Recents khul gaye.")
            "home screen" in t || "app drawer" in t || "drawer" in t -> drawer()
            t.startsWith("open ") || t.startsWith("kholo ")
                || "launch" in t -> openApp(ctx, t)
            else -> askSuri(ctx, raw)
        }
    }

    private fun torch(ctx: Context, t: String): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = (try {
            cm.cameraIdList.firstOrNull { cid ->
                cm.getCameraCharacteristics(cid).get(
                    CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) { null }) ?: return "Torch nahi mila — is phone pe flash nahi hai."
        val off = listOf("off", "band", "bujha").any { it in t }
        val on = listOf("on", "khol", "jala", "chalu").any { it in t }
        val want = when {
            off && !on -> false
            on && !off -> true
            else -> !torchOn
        }
        return try {
            cm.setTorchMode(id, want)
            torchOn = want
            if (want) "Torch on." else "Torch off."
        } catch (e: Exception) {
            "Torch nahi hua — camera busy ho sakta hai."
        }
    }

    private fun volume(ctx: Context, t: String): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        when {
            listOf("mute", "silence").any { it in t } ->
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_MUTE, 0)
            listOf("full", "maximum", "max").any { it in t } -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE, 0)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
            }
            "up" in t || "badha" in t || "tez" in t ->
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE, 0)
            else -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_LOWER, 0)
        }
        val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return "Volume ab %d of %d.".format(now, maxVol)
    }

    private fun brightness(ctx: Context, t: String): String {
        if (!Settings.System.canWrite(ctx)) {
            return "Write Settings permission chahiye — app me allow karo."
        }
        // start from the REAL current brightness, not a guessed constant
        val current = try {
            Settings.System.getInt(ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS)
        } catch (e: Exception) { 128 }
        val want = when {
            listOf("full", "maximum", "max").any { it in t } -> 255
            "up" in t || "badha" in t || "tez" in t ->
                minOf(255, current + 50)
            else -> maxOf(5, current - 50)
        }
        return try {
            // auto-brightness would immediately override a manual value
            Settings.System.putInt(ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(ctx.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS, want)
            "Brightness %d percent.".format(want * 100 / 255)
        } catch (e: Exception) {
            "Write Settings permission chahiye — app me allow karo."
        }
    }

    private fun battery(ctx: Context): String {
        val i = ctx.registerReceiver(null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return "Battery status nahi mila."
        val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 /
            i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val state = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            else -> "on battery"
        }
        return "Battery %d percent, %s." .format(pct, state)
    }

    private fun clipboard(ctx: Context): String {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0)
            clip.getItemAt(0)?.text?.toString() else null
        if (text.isNullOrBlank()) return "Clipboard khali hai " +
            "(ya Android ne background se padhne nahi diya)."
        Bridge.clipboardToTermux(ctx, text)
        val head = text.take(80).replace("\n", " ")
        return "Clipboard: %s… clipboard-in.txt me save bhi kar diya." .format(head)
    }

    private fun dial(ctx: Context, t: String): String {
        val digits = Regex("\\+?\\d[\\d\\s\\-]{6,}").find(t)?.value
            ?.replace(Regex("[\\s\\-]"), "")
        val number = digits ?: t.substringAfter("call").trim()
            .ifEmpty { t.substringAfter("lagao").trim() }
        if (number.isEmpty()) return "Number ya contact bolo."
        Bridge.openUri(ctx, Uri.parse("tel:" + Uri.encode(number)))
        return "Dialer khula hai — %s. Green dabao." .format(number)
    }

    private fun youtube(ctx: Context, t: String): String {
        val query = Regex("(?:search(?: for)?|find|dhundo|dhund)\\s+(.+)$")
            .find(t)?.groupValues?.get(1)?.trim(' ', '?', '.', '!')
        if (query == null) {
            Bridge.openUri(ctx, Uri.parse("https://www.youtube.com"))
            return "YouTube khul gaya."
        }
        Bridge.openUri(ctx, Uri.parse(
            "https://www.youtube.com/results?search_query=" +
                Uri.encode(query)))
        return "YouTube pe search: %s." .format(query)
    }

    private fun google(ctx: Context, t: String): String {
        val query = t.removePrefix("google ").trim(' ', '?', '.', '!')
        Bridge.openUri(ctx, Uri.parse(
            "https://www.google.com/search?q=" + Uri.encode(query)))
        return "Google: %s." .format(query)
    }

    private fun wifiPanel(ctx: Context): String =
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            ctx.startActivity(Intent(
                "android.settings.panel.action.INTERNET_CONNECTIVITY")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Android direct Wi-Fi toggle block karta hai — internet panel " +
                "khol diya, ek tap me switch kar do."
        } else {
            openSettings(ctx, "android.settings.WIFI_SETTINGS")
        }

    private fun openSettings(ctx: Context, action: String): String {
        ctx.startActivity(Intent(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Settings khol diye — wahan se toggle karo."
    }

    private fun openApp(ctx: Context, t: String): String {
        for ((name, pkg) in APPS.entries.sortedByDescending {
            it.key.length
        }) {
            if (name in t) {
                val launch = ctx.packageManager
                    .getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    ctx.startActivity(launch
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return "Opening %s." .format(name)
                }
                return "%s shayad installed nahi hai." .format(name)
            }
        }
        return "Ye app mere list me nahi hai — name thoda alag hoga."
    }

    private fun paste(): String =
        if (AssistantAccessibilityService.pasteIntoFocused())
            "Clipboard paste ho gaya."
        else "Focused text field nahi mila — field kholo, phir bolo."

    private fun drawer(): String {
        AssistantAccessibilityService.performGlobal(
            AssistantAccessibilityService.HOME)
        return "Home khol diya. Drawer ka swipe Android block karta hai — " +
            "apps naam se kholo, main la dunga."
    }

    private fun global(action: Int, reply: String): String {
        val ok = AssistantAccessibilityService.performGlobal(action)
        return if (ok) reply else "Accessibility service off hai — app me enable karo."
    }

    private fun askSuri(ctx: Context, question: String): String {
        Bridge.askSuri(ctx, question)
        return "S.U.R.I. soch raha hai — jawab toast me aayega (3–10 s)."
    }
}
