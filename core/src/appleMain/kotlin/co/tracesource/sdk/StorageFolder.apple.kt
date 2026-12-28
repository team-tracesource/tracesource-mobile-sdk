package co.tracesource.sdk

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.numberWithBool

/** The app's own support folder, left out of iCloud and computer backups. */
@OptIn(ExperimentalForeignApi::class)
@InternalTraceSourceApi
public fun appStorageFolder(): StorageFolder {
    val files = NSFileManager.defaultManager
    val support = files.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).first() as NSURL
    val folder = support.URLByAppendingPathComponent("tracesource-sdk", isDirectory = true) ?: support
    files.createDirectoryAtURL(folder, withIntermediateDirectories = true, attributes = null, error = null)
    folder.setResourceValue(NSNumber.numberWithBool(true), forKey = NSURLIsExcludedFromBackupKey, error = null)
    return StorageFolder(folder.path ?: "")
}
