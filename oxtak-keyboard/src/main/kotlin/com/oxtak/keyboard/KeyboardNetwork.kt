package com.oxtak.keyboard

import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address

internal const val SESSION_MILLIS = 5 * 60 * 1_000L

@Suppress("DEPRECATION")
internal fun wifiAddress(context: android.content.Context): Inet4Address? {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.allNetworks.asSequence()
        .filter { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        .flatMap { manager.getLinkProperties(it)?.linkAddresses.orEmpty().asSequence() }
        .map { it.address }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
}

internal fun qrImage(value: String, size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size)
    val width = matrix.width
    val pixels = IntArray(width * width) { index ->
        if (matrix[index % width, index / width]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, width, width, Bitmap.Config.ARGB_8888)
}
