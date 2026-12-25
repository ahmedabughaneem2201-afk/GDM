// Adapted from MPV67 L8 v6.1 CX086 for ADM Glass, 2026-12-14. See LICENSE.
/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.abdallahaler.admglass.design

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.kyant.backdrop.BackdropEffectScope

internal val LocalGlassEconomy = compositionLocalOf { false }
internal val LocalAdaptiveScene = compositionLocalOf { false }

internal fun useEconomy(enabled: Boolean, lowRam: Boolean, saving: Boolean, heat: Int) =
  enabled && (lowRam || saving || heat >= 2)

@Composable
internal fun rememberGlassEconomy(enabled: Boolean): Boolean {
  if (!enabled) return false
  val context = LocalContext.current.applicationContext
  val power = context.getSystemService(PowerManager::class.java) ?: return false
  val lowRam = remember(context) { context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true }
  var saving by remember(power) { mutableStateOf(power.isPowerSaveMode) }
  var heat by remember { mutableIntStateOf(0) }
  DisposableEffect(power) {
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(c: Context, i: Intent) { saving = power.isPowerSaveMode }
    }
    ContextCompat.registerReceiver(context,receiver,IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),ContextCompat.RECEIVER_NOT_EXPORTED)
    val cleanup = if (Build.VERSION.SDK_INT >= 29) {
      runCatching { watchHeat(power) { heat = it } }.getOrNull()
    } else null
    onDispose { context.unregisterReceiver(receiver); cleanup?.invoke() }
  }
  return useEconomy(enabled,lowRam,saving,heat)
}

@androidx.annotation.RequiresApi(29)
private fun watchHeat(power: PowerManager, change: (Int) -> Unit): () -> Unit {
  val listener = PowerManager.OnThermalStatusChangedListener { change(it) }
  power.addThermalStatusListener(listener)
  return { power.removeThermalStatusListener(listener) }
}

// This pass works on the already filtered backdrop, never on text or on the actual movie.
// Limit bright highlights behind white controls while preserving local hue in dark scenes.
@androidx.annotation.RequiresApi(33)
internal object AdaptiveScene {
  private val effect by lazy {
    runCatching {
      val shader = android.graphics.RuntimeShader("""
        uniform shader scene;
        half4 main(float2 p) {
          half4 c = scene.eval(p);
          half y = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
          half bright = smoothstep(0.30, 0.94, y);
          half3 tone = mix(c.rgb, half3(y), 0.09 * bright);
          tone = tone * (1.0 - 0.39 * bright) + half3(0.025,0.031,0.045) * (1.0 - bright) * c.a;
          return half4(min(tone, half3(c.a)), c.a);
        }
      """.trimIndent())
      android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"scene")
    }.getOrNull()
  }

  fun apply(scope: BackdropEffectScope) {
    val filter = effect ?: return
    val input = scope.renderEffect?.asAndroidRenderEffect()
    scope.renderEffect = (if (input == null) filter else android.graphics.RenderEffect.createChainEffect(filter,input)).asComposeRenderEffect()
  }
}
