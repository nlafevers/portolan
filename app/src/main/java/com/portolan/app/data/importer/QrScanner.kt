package com.portolan.app.data.importer

import android.app.Activity
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Thrown when the Play services scanner module is not installed and cannot be fetched. */
class ScannerUnavailableException(
    message: String = "The QR scanner needs a connection the first time it is used.",
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Scans one QR code with the Google code scanner, which shows its own camera UI,
 * so the app needs no camera permission.
 */
object QrScanner {

    /**
     * Returns the scanned QR code's raw value, or `null` when the user cancels.
     * Throws [ScannerUnavailableException] when the scanner module is not available.
     */
    suspend fun scan(activity: Activity): String? {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        val task = GmsBarcodeScanning.getClient(activity, options).startScan()
        return try {
            task.await().rawValue
        } catch (e: CancellationException) {
            // A cancelled Task means the user backed out; anything else is
            // coroutine cancellation and must propagate.
            if (task.isCanceled) null else throw e
        } catch (e: MlKitException) {
            when (e.errorCode) {
                MlKitException.CANCELLED,
                MlKitException.CODE_SCANNER_CANCELLED,
                -> null
                MlKitException.UNAVAILABLE,
                MlKitException.CODE_SCANNER_UNAVAILABLE,
                -> throw ScannerUnavailableException(cause = e)
                else -> throw e
            }
        }
    }
}
