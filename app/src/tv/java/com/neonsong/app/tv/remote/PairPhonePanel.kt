package com.neonsong.app.tv.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.tv.RemoteButton
import com.neonsong.app.ui.common.LiquidGlassCard

@Composable
internal fun PairPhonePanel(phone: PhonePairing) {
    val open by phone.armed.collectAsStateWithLifecycle()
    val paired by phone.paired.collectAsStateWithLifecycle()
    val digits by phone.digits.collectAsStateWithLifecycle()
    val address by phone.address.collectAsStateWithLifecycle()
    val sharing by phone.shareLibrary.collectAsStateWithLifecycle()
    val notice by phone.error.collectAsStateWithLifecycle()
    DisposableEffect(phone) { onDispose { phone.cancelPairing() } }
    val first = remember { FocusRequester() }
    LaunchedEffect(open, digits, paired) { first.requestFocus() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LiquidGlassCard(Modifier.fillMaxWidth()) {
            if (digits != null) {
                Text("Check both screens", style = MaterialTheme.typography.headlineSmall)
                Text(digits.orEmpty(), style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.primary)
                Text("Allow control only if the numbers match. This replaces any previously paired phone.")
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    RemoteButton("Reject", Modifier.focusRequester(first)) { phone.answer(false) }
                    RemoteButton("Allow") { phone.answer(true) }
                }
            } else if (open) {
                Text("On your phone, open Neon Song → Settings → TV remote.")
                Text(address ?: "Getting TV address…", style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary)
                Text("Choose this TV or enter its IP address within two minutes.")
                RemoteButton("Cancel", Modifier.focusRequester(first)) { phone.cancelPairing() }
            } else {
                Text(if (paired) "Phone paired" else "Control this TV from your phone",
                    style = MaterialTheme.typography.headlineSmall)
                Text("Use the same Wi-Fi or phone hotspot. Keep Neon Song open on the TV for remote control.")
                if (paired) address?.let { Text("TV address · $it") }
                RemoteButton(if (paired) "Pair another phone" else "Start pairing",
                    Modifier.focusRequester(first)) { phone.start() }
            }
        }
        notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (paired && !open) {
            RemoteButton("Library sync · " + if (sharing) "On" else "Off", Modifier.fillMaxWidth(),
                selected = sharing, detail = "Allow playlists, likes and history until you leave the app") {
                phone.shareLibrary.value = !sharing
            }
            RemoteButton("Disconnect and forget phone") { phone.forget() }
        }
    }
}
