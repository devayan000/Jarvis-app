package com.jarvis.assistant.automation.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarvis.assistant.automation.contacts.ContactResolver

/**
 * Everything JARVIS needs to touch the phone itself: torch, screen brightness,
 * media volume, launching apps, opening links, dialling and saving contacts.
 */
class PhoneControlManager(
    private val context: Context,
    private val contactResolver: ContactResolver
) {

    private companion object {
        const val TAG = "PhoneControl"
        const val MAX_URLS = 5
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun setFlashlight(enabled: Boolean): String {
        return try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            if (manager == null) return "Torch is unavailable on this device."
            val id = manager.cameraIdList.firstOrNull { cameraId ->
                manager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (id == null) return "This device has no flash."
            manager.setTorchMode(id, enabled)
            if (enabled) "Flashlight on." else "Flashlight off."
        } catch (e: Exception) {
            Log.w(TAG, "Torch failed: " + e.message)
            "Torch control failed."
        }
    }

    fun adjustBrightness(increase: Boolean): String {
        val step = 15
        val target = if (increase) currentBrightnessPercent() + step else currentBrightnessPercent() - step
        return setBrightnessPercent(target)
    }

    fun setBrightnessPercent(level: Number): String {
        val percent = level.toInt().coerceIn(5, 100)
        if (!Settings.System.canWrite(context)) return "Brightness needs the modify-settings permission."
        return try {
            val value = (percent * 255 / 100).coerceIn(1, 255)
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            "Brightness set to " + percent + " percent."
        } catch (e: Exception) {
            Log.w(TAG, "Brightness failed: " + e.message)
            "Could not change the brightness."
        }
    }

    private fun currentBrightnessPercent(): Int {
        return try {
            val value = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            (value * 100 / 255).coerceIn(5, 100)
        } catch (e: Exception) {
            50
        }
    }

    private fun audioManager(): AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun adjustVolume(increase: Boolean): String {
        val manager = audioManager() ?: return "Volume control is unavailable."
        return try {
            manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (increase) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI
            )
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val percent = manager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
            "Volume " + (if (increase) "up to " else "down to ") + percent + " percent."
        } catch (e: Exception) {
            Log.w(TAG, "Volume failed: " + e.message)
            "Could not change the volume."
        }
    }

    fun setVolumePercent(level: Number): String {
        val manager = audioManager() ?: return "Volume control is unavailable."
        return try {
            val target = level.toInt().coerceIn(0, 100)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val value = (target * max / 100).coerceIn(0, max)
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, value, AudioManager.FLAG_SHOW_UI)
            "Volume set to " + target + " percent."
        } catch (e: Exception) {
            Log.w(TAG, "Volume failed: " + e.message)
            "Could not change the volume."
        }
    }

    fun openApp(packageName: String): String {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (intent == null) return "I could not find that app, Sir."
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Opening it now."
        } catch (e: Exception) {
            Log.w(TAG, "Open app failed: " + e.message)
            "I could not open that app."
        }
    }

    fun openMultipleUrls(urls: List<String>): String {
        val cleaned = urls.filter { it.isNotBlank() }.map { it.trim() }.take(MAX_URLS)
        if (cleaned.isEmpty()) return "No links to open."
        var opened = 0
        for (url in cleaned) {
            val full = if (url.startsWith("http")) url else "https://" + url
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(full)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                opened++
            } catch (e: Exception) {
                Log.w(TAG, "Open url failed: " + e.message)
            }
        }
        return if (opened == 0) "I could not open those links." else "Opened " + opened + " link(s)."
    }

    fun makePhoneCall(contactOrNumber: String): String {
        val digits = contactOrNumber.replace(Regex("[^0-9+]"), "")
        val number = if (digits.length >= 5) digits else lookupNumber(contactOrNumber)
        if (number.isNullOrBlank()) return "No number found for " + contactOrNumber + "."
        return try {
            val action = if (granted(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
            context.startActivity(Intent(action, Uri.parse("tel:" + number)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Calling " + contactOrNumber + "."
        } catch (e: Exception) {
            Log.w(TAG, "Call failed: " + e.message)
            "I could not place that call."
        }
    }

    fun acceptIncomingCall(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return "Answering calls needs Android 8 or newer."
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return "Answering calls needs phone permission."
        return try {
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            telecom?.acceptRingingCall()
            "Picking up the call."
        } catch (e: Exception) {
            Log.w(TAG, "Accept call failed: " + e.message)
            "I could not answer that call."
        }
    }

    fun saveContactAlias(name: String, number: String): String {
        if (name.isBlank() || number.isBlank()) return "I need both a name and a number."
        return try {
            val intent = Intent(Intent.ACTION_INSERT)
            intent.type = ContactsContract.Contacts.CONTENT_TYPE
            intent.putExtra(ContactsContract.Intents.Insert.NAME, name)
            intent.putExtra(ContactsContract.Intents.Insert.PHONE, number)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Save " + name + " from the screen that just opened."
        } catch (e: Exception) {
            Log.w(TAG, "Save contact failed: " + e.message)
            "I could not open the contact editor."
        }
    }

    fun searchWeb(query: String): String {
        return try {
            val url = "https://www.google.com/search?q=" + Uri.encode(query)
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Searching " + query + "."
        } catch (e: Exception) {
            Log.w(TAG, "Search failed: " + e.message)
            "I could not run that search."
        }
    }

    private fun lookupNumber(query: String): String? {
        val clean = query.trim()
        if (clean.isBlank()) return null
        return try {
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                arrayOf("%" + clean + "%"),
                null
            )
            cursor?.use {
                if (!it.moveToFirst()) return null
                val number = it.getString(0) ?: ""
                if (number.isBlank()) null else number.replace(Regex("[^0-9+]"), "")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Contact lookup failed: " + e.message)
            null
        }
    }
}
