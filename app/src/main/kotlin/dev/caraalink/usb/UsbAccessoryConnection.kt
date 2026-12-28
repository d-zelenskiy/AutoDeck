package dev.caraalink.usb

import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Thin wrapper over [UsbManager.openAccessory] — opens the fd and exposes it
 * as raw streams. CONFIRMED by RE pass 1 (claude/roadmap.md): the phone is
 * the accessory here, matching how the real CarbitLink app's
 * EPSDK.openAccessory() uses this exact API.
 */
class UsbAccessoryConnection private constructor(
    private val pfd: ParcelFileDescriptor,
    val accessory: UsbAccessory,
    val input: FileInputStream,
    val output: FileOutputStream,
) : AutoCloseable {

    // Streams built from a FileDescriptor don't own it, so closing them alone
    // leaves the accessory open until GC -- which kept Android from showing
    // the app chooser on the next plug-in.
    override fun close() {
        runCatching { input.close() }
        runCatching { output.close() }
        runCatching { pfd.close() }
    }

    companion object {
        private const val TAG = "UsbAccessoryConnection"
        private const val CARBIT_MANUFACTURER = "Carbit"
        private const val CARBIT_MODEL = "CarbitDriverOversea"
        private const val QDLINK_MANUFACTURER = "Neusoft"
        private const val QDLINK_MODEL = "QDriveLink"

        fun isQdLink(accessory: UsbAccessory): Boolean =
            accessory.manufacturer == QDLINK_MANUFACTURER && accessory.model == QDLINK_MODEL

        /** The attached supported head unit, if any (not just granted). */
        fun headUnitAccessory(context: Context): UsbAccessory? {
            val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
            @Suppress("DEPRECATION")
            val attached = manager.accessoryList ?: return null
            return attached.firstOrNull { accessory ->
                (accessory.manufacturer == CARBIT_MANUFACTURER && accessory.model == CARBIT_MODEL) || isQdLink(accessory)
            }
        }

        /** True while a supported car head unit is physically attached over USB (not just granted). */
        fun isHeadUnitAttached(context: Context): Boolean = headUnitAccessory(context) != null

        /**
         * Crash seen on real hardware (claude/roadmap.md): UsbManager.openAccessory()
         * THROWS IllegalArgumentException("no accessory attached") -- it does not
         * just return null -- when the accessory has been physically detached
         * since the caller last saw it (e.g. a stale reference reused by a
         * reconnect retry). Catch broadly here so a vanished accessory is a
         * null return, not an uncaught crash.
         */
        fun open(context: Context, accessory: UsbAccessory): UsbAccessoryConnection? {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val pfd = try {
                usbManager.openAccessory(accessory)
            } catch (e: Exception) {
                Log.w(TAG, "openAccessory threw -- treating as not attached", e)
                null
            } ?: return null
            val descriptor = pfd.fileDescriptor
            return UsbAccessoryConnection(pfd, accessory, FileInputStream(descriptor), FileOutputStream(descriptor))
        }
    }
}
