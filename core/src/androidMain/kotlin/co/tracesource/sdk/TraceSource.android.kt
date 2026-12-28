package co.tracesource.sdk

import android.content.Context
import java.io.File

/** Keeps offline copies in the app's private folder that Android never backs up. */
public fun TraceSource(context: Context, config: TraceSourceConfig, tokenProvider: TokenProvider): TraceSource =
    TraceSource(
        config,
        StorageFolder(File(context.applicationContext.noBackupFilesDir, "tracesource-sdk").path),
        tokenProvider,
    )
