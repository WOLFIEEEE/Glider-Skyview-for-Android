package app.glider.agent.access

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.Settings
import app.glider.core.agent.ExecResult
import app.glider.core.commands.DeviceAction

/**
 * Volume, torch and brightness, done directly through Android: no screen to find, no AI, and
 * they work without internet. Each step is big enough to notice (two volume steps, a quarter of
 * the brightness range), because "louder" should sound louder.
 */
object PhoneControls {
    fun run(context: Context, action: DeviceAction): ExecResult = runCatching {
        when (action) {
            DeviceAction.VOLUME_UP -> volume(context, AudioManager.ADJUST_RAISE)
            DeviceAction.VOLUME_DOWN -> volume(context, AudioManager.ADJUST_LOWER)
            DeviceAction.TORCH_ON -> torch(context, true)
            DeviceAction.TORCH_OFF -> torch(context, false)
            DeviceAction.BRIGHTER -> brightness(context, +64)
            DeviceAction.DIMMER -> brightness(context, -64)
        }
    }.getOrElse { ExecResult.fail("Android refused: ${it.message}") }

    private fun volume(context: Context, direction: Int): ExecResult {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio.isVolumeFixed) return ExecResult.fail("this phone's volume cannot be changed by apps")
        repeat(2) { i -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, if (i == 1) AudioManager.FLAG_SHOW_UI else 0) }
        return ExecResult.OK
    }

    private fun torch(context: Context, on: Boolean): ExecResult {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { id ->
            val c = cameras.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return ExecResult.fail("this phone has no torch")
        cameras.setTorchMode(id, on)
        return ExecResult.OK
    }

    /** True once the user let Glider change brightness ("Modify system settings"). */
    fun canChangeBrightness(context: Context) = Settings.System.canWrite(context)

    private fun brightness(context: Context, delta: Int): ExecResult {
        if (!canChangeBrightness(context)) {
            return ExecResult.fail("to change brightness, allow it in Glider's Settings › Voice and shortcuts › Brightness by voice")
        }
        val cr = context.contentResolver
        // Automatic brightness would undo the change at once.
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        val now = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (now + delta).coerceIn(10, 255))
        return ExecResult.OK
    }
}
