package com.argopost.camera

import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import expo.modules.camera.ExpoCameraView
import expo.modules.camera.PictureOptions
import expo.modules.kotlin.Promise
import expo.modules.kotlin.functions.Queues
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class ArgoPostCameraModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("ArgoPostCamera")

    AsyncFunction("capture") { viewTag: Int, quality: Double, promise: Promise ->
      val view = appContext.findView<View>(viewTag) as? ExpoCameraView
      if (view == null || !view.isAttachedToWindow ||
        view.context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
      ) {
        promise.reject("PHOTO_UNAVAILABLE", "An active camera and permission are required.", null)
        return@AsyncFunction
      }
      if (quality !in 0.0..1.0) {
        promise.reject("PHOTO_REJECTED", "Invalid photo quality.", null)
        return@AsyncFunction
      }

      // Use the mounted view's CameraX capture. Expo's module wrapper can return a simulated still.
      view.takePicture(PictureOptions(quality = quality), promise, appContext.cacheDirectory, runtime)
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("decodeBookingLabel") { uri: String ->
      decodeBookingLabel(appContext.cacheDirectory, uri)
    }
  }
}
