package com.synch.remote.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.synch.remote.drivers.DriverFactory
import com.synch.remote.shared.driver.RemoteKey
import com.synch.remote.ui.PinnedTvStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val KEY_PARAM = ActionParameters.Key<String>("remote_key")

class WidgetKeyActionCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val keyName = parameters[KEY_PARAM] ?: return
        val key = runCatching { RemoteKey.valueOf(keyName) }.getOrNull() ?: return
        val store = PinnedTvStore(context)
        val ip = store.pinnedIp
        if (ip.isBlank()) return

        withContext(Dispatchers.IO) {
            val driver = DriverFactory.create(store.pinnedPlatform, context)
            val secret = store.getPairingSecret(ip)
            driver.connect(ip, secret).onSuccess {
                driver.sendKey(key, false)
                driver.disconnect()
            }
        }
    }
}

class RemoteGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = PinnedTvStore(context)
        val label = if (store.pinnedIp.isBlank()) "Tap App to Pin TV" else "${store.pinnedName} (${store.pinnedIp})"
        provideContent {
            WidgetContent(label)
        }
    }

    @Composable
    private fun WidgetContent(tvLabel: String) {
        val bg = ColorProvider(Color(0xFF0E0E0F))
        val surface = ColorProvider(Color(0xFF1A191B))
        val primary = ColorProvider(Color(0xFFC6C5D0))
        val onPrimary = ColorProvider(Color(0xFF3F4048))
        val danger = ColorProvider(Color(0xFFBB0112))
        val onDanger = ColorProvider(Color(0xFFFFC8C1))
        val fg = ColorProvider(Color(0xFFE7E4E8))

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(bg)
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = tvLabel,
                style = TextStyle(color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(GlanceModifier.height(6.dp))

            Row(modifier = GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                KeyBtn("PWR", RemoteKey.POWER, danger, onDanger)
                Spacer(GlanceModifier.width(6.dp))
                KeyBtn("HOME", RemoteKey.HOME, surface, fg)
                Spacer(GlanceModifier.width(6.dp))
                KeyBtn("BACK", RemoteKey.BACK, surface, fg)
            }

            Spacer(GlanceModifier.height(6.dp))
            KeyBtn("▲", RemoteKey.UP, surface, fg)
            Spacer(GlanceModifier.height(4.dp))
            Row(horizontalAlignment = Alignment.CenterHorizontally) {
                KeyBtn("◀", RemoteKey.LEFT, surface, fg)
                Spacer(GlanceModifier.width(6.dp))
                KeyBtn("OK", RemoteKey.OK, primary, onPrimary)
                Spacer(GlanceModifier.width(6.dp))
                KeyBtn("▶", RemoteKey.RIGHT, surface, fg)
            }
            Spacer(GlanceModifier.height(4.dp))
            KeyBtn("▼", RemoteKey.DOWN, surface, fg)

            Spacer(GlanceModifier.height(6.dp))
            Row(modifier = GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                KeyBtn("VOL-", RemoteKey.VOL_DOWN, surface, fg)
                Spacer(GlanceModifier.width(6.dp))
                KeyBtn("MUTE", RemoteKey.MUTE, surface, fg)
                Spacer(GlanceModifier.width(6.dp))
                KeyBtn("VOL+", RemoteKey.VOL_UP, surface, fg)
            }
        }
    }

    @Composable
    private fun KeyBtn(label: String, key: RemoteKey, bg: ColorProvider, fg: ColorProvider) {
        Button(
            text = label,
            onClick = actionRunCallback<WidgetKeyActionCallback>(
                actionParametersOf(KEY_PARAM to key.name)
            ),
            colors = ButtonDefaults.buttonColors(backgroundColor = bg, contentColor = fg)
        )
    }
}

class RemoteGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RemoteGlanceWidget()
}
