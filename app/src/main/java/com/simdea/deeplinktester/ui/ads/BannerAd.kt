package com.simdea.deeplinktester.ui.ads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.simdea.deeplinktester.BuildConfig

@Composable
fun BannerAd(
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onRemoveAdsClick: (() -> Unit)? = null
) {
    if (!visible) return

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (onRemoveAdsClick != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Remove Ads",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onRemoveAdsClick)
                )
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { context ->
                val adView = AdView(context)
                adView.setAdSize(AdSize.BANNER)
                adView.adUnitId = BuildConfig.ADMOB_BANNER_UNIT_ID
                adView.loadAd(AdRequest.Builder().build())
                adView
            }
        )
    }
}
