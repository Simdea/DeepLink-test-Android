package com.simdea.deeplinktester.ui.ads

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.simdea.deeplinktester.BuildConfig

@Composable
fun BannerAd(
    modifier: Modifier = Modifier,
    visible: Boolean = true
) {
    if (!visible) return

    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { context ->
            val adView = AdView(context)
            adView.setAdSize(AdSize.BANNER)
            adView.adUnitId = BuildConfig.ADMOB_BANNER_UNIT_ID
            adView.loadAd(AdRequest.Builder().build())
            adView
        }
    )
}
