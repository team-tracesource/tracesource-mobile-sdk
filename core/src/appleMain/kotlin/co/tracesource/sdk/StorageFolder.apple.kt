package co.tracesource.sdk

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.numberWithBool

/** The folder at [path], or else one in the app's own support folder. Left out of iCloud and computer backups. */
@OptIn(ExperimentalForeignApi::class)
@InternalTraceSourceApi
public fun appStorageFolder(path: String? = null): StorageFolder {
    val files = NSFileManager.defaultManager
    val folder = if (path != null) NSURL.fileURLWithPath(path, isDirectory = true) else {
        val support = files.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).first() as NSURL
        support.URLByAppendingPathComponent("tracesource-sdk", isDirectory = true) ?: support
    }
    files.createDirectoryAtURL(folder, withIntermediateDirectories = true, attributes = null, error = null)
    folder.setResourceValue(NSNumber.numberWithBool(true), forKey = NSURLIsExcludedFromBackupKey, error = null)
    return StorageFolder(folder.path ?: "")
}
