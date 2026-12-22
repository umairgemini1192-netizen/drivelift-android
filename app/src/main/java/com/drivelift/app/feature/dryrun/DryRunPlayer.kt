package com.drivelift.app.feature.dryrun

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer

// Dry run of the reuse check: a second player outside ui/DriveVideo.kt. Never merged.
fun dryRunPlayer(context: Context): ExoPlayer = ExoPlayer.Builder(context).build()
