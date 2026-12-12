package com.argopost.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import java.io.File
import java.net.URI

private const val MAX_CAPTURE_BYTES = 24L * 1024 * 1024
private const val MAX_DECODE_PIXELS = 4L * 1024 * 1024
private val labelHints = mapOf(
  DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.CODE_128, BarcodeFormat.QR_CODE),
  DecodeHintType.TRY_HARDER to true,
)

internal fun decodeBookingLabel(cacheDirectory: File, uri: String): List<String> {
  val cameraDirectory = File(cacheDirectory.canonicalFile, "Camera")
  val suppliedUri = URI(uri)
  val suppliedFile = File(suppliedUri)
  val photo = suppliedFile.canonicalFile
  require(
    suppliedUri == suppliedUri.normalize() &&
    cameraDirectory.canonicalFile == cameraDirectory &&
      suppliedFile.parentFile?.canonicalFile == cameraDirectory &&
      photo == File(cameraDirectory, suppliedFile.name) &&
      photo.isFile && photo.length() in 1L..MAX_CAPTURE_BYTES && photo.extension.equals("jpg", ignoreCase = true),
  ) { "An owned camera JPEG is required." }

  val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(photo.path, options)
  require(options.outMimeType == "image/jpeg" && options.outWidth > 0 && options.outHeight > 0) {
    "A readable camera JPEG is required."
  }
  val pixels = options.outWidth.toLong() * options.outHeight
  var sampleSize = 1
  while (pixels / sampleSize / sampleSize > MAX_DECODE_PIXELS) {
    sampleSize *= 2
  }
  options.inSampleSize = sampleSize
  options.inPreferredConfig = Bitmap.Config.ARGB_8888
  options.inJustDecodeBounds = false
  val image = BitmapFactory.decodeFile(photo.path, options) ?: error("Camera JPEG is unavailable.")
  try {
    val width = image.width
    val height = image.height
    val rgba = IntArray(width * height)
    image.getPixels(rgba, 0, width, 0, 0, width, height)
    val binary = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, rgba)))
    return try {
      GenericMultipleBarcodeReader(MultiFormatReader()).decodeMultiple(binary, labelHints)
        .map { it.text }
        .distinct()
    } catch (_: NotFoundException) {
      emptyList()
    }
  } finally {
    image.recycle()
  }
}
