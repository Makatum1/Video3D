package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.graphics.Bitmap
import android.os.Looper
import com.example.data.MapStylePreset
import com.example.data.SamplePuigCampana
import com.example.ui.components.PuigCampanaMapAssets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `main activity launches without crash`() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    shadowOf(Looper.getMainLooper()).idle()
    assertTrue(!controller.get().isFinishing)
    controller.pause().stop().destroy()
  }

  @Test
  fun `puig campana dem and offline satellite map load without black output`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dem = SamplePuigCampana.loadDemGrid(context)
    assertTrue("Expected valid Puig Campana DEM grid", dem != null && dem.cols == 48 && dem.rows == 36)
    val route = SamplePuigCampana.buildSampleRoute()
    assertTrue("Expected sample route inside bundled map bounds", SamplePuigCampana.containsRoute(route))
    val assets = PuigCampanaMapAssets.load(context, MapStylePreset.SATELLITE, dem)
    assertTrue("Expected satellite map asset loaded", assets != null)
    val outBmp = Bitmap.createBitmap(120, 213, Bitmap.Config.ARGB_8888)
    val fb = IntArray(120 * 213)
    val yb = IntArray(120)
    assets!!.renderTerrainFrame(
      outBitmap = outBmp,
      frameBuf = fb,
      yBuffer = yb,
      camX = assets.worldW * 0.5f,
      camY = assets.worldH * 0.72f,
      camZ = 310f,
      headingRad = (-Math.PI / 2.0).toFloat(),
      horizonRatio = 0.11f,
      fovScale = 120f * 1.277f,
      zScale = 0.14f,
    )
    val samplePixel = fb[120 * 140 + 60]
    assertTrue("Expected non-black rendered terrain pixel", (samplePixel and 0x00FFFFFF) != 0)
  }

  @Test
  fun `puig campana active point stays visible above bottom panel across tall screen`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dem = SamplePuigCampana.loadDemGrid(context)
    val assets = PuigCampanaMapAssets.load(context, MapStylePreset.SATELLITE, dem)!!
    val rw = 360
    val rh = 640
    val screenW = 1080f
    val screenH = 2400f
    val zScale = 0.14f
    val followDist = 350f
    val horizonRatio = 0.08f
    val fovScaleRatio = 1.04f
    val focusX = assets.toMapX(-0.19583)
    val focusY = assets.toMapY(38.59722)
    val focusEle = assets.sampleElevationMeters(38.59722, -0.19583)
    val headingRad = (-Math.PI / 2.0).toFloat()
    val camGroundEle = assets.sampleElevationAtMapXY(
      focusX - kotlin.math.cos(headingRad) * followDist,
      focusY - kotlin.math.sin(headingRad) * followDist,
    )
    for (deg in listOf(0, 45, 90, 135, 180, 225, 270, 315)) {
      val rad = Math.toRadians(deg.toDouble()).toFloat()
      val camX = focusX - kotlin.math.cos(rad) * followDist
      val camY = focusY - kotlin.math.sin(rad) * followDist
      val camZ = kotlin.math.max(focusEle * zScale + followDist * 0.585f, camGroundEle * zScale + 65f)
      val proj = assets.projectToScreen(
        mx = focusX,
        my = focusY,
        eleM = focusEle + 2f,
        camX = camX,
        camY = camY,
        camZ = camZ,
        headingRad = rad,
        horizonRatio = horizonRatio,
        fovScaleRatio = fovScaleRatio,
        zScale = zScale,
        bufW = rw,
        bufH = rh,
        screenW = screenW,
        screenH = screenH,
      )
      assertTrue("Expected projected active point non-null at $deg deg", proj != null)
      val normY = proj!!.second / screenH
      assertTrue("Expected marker vertically centered at $deg deg (got $normY)", normY in 0.35f..0.55f)
      assertTrue("Expected marker horizontally centered at $deg deg (got ${proj.first / screenW})", (proj.first / screenW) in 0.48f..0.52f)
    }
  }
}
