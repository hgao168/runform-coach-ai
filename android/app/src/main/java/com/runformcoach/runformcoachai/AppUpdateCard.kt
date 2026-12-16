package com.runformcoach.runformcoachai

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun appUpdateCard() {
    val context = LocalContext.current
    glassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.profile_app_version, BuildConfig.VERSION_NAME),
                color = AppColors.TextSecondary,
                modifier = Modifier.testTag("profile_app_version"),
            )
            Button(
                onClick = { openPlayListing(context) },
                modifier = Modifier.testTag("profile_check_for_updates"),
            ) {
                Text(stringResource(R.string.profile_check_for_updates))
            }
        }
    }
}

private fun openPlayListing(context: Context) {
    val listing = Uri.parse("https://play.google.com/store/apps/details?id=${context.packageName}")
    val viewListing = Intent(Intent.ACTION_VIEW, listing)
    val openPlayStore = Intent(viewListing).setPackage("com.android.vending")
    try {
        context.startActivity(openPlayStore)
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(viewListing)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.profile_update_store_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
}
