package dev.caraalink.carapp.fauto.notify

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Process

/**
 * Whether an [Icon] supplied by [owner] (the notification's posting package) may be loaded with
 * our identity. Only URI icons are checked: bitmap, resource and data icons carry no URI to
 * scope and pass. A content or resource URI is allowed only when it belongs to [owner], so a
 * notification cannot make us read, with our permissions, what only another app may.
 *
 * Replaces F-Auto's `media.ArtLoader.iconAllowed` so the notify layer has no dependency on the
 * media package; the rules are the same as there.
 */
internal object NotifyIcons {
    fun iconAllowed(context: Context, icon: Icon, owner: String?): Boolean = runCatching {
        when (icon.type) {
            Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> allowed(context, icon.uri, owner)
            else -> true
        }
    }.getOrDefault(false)

    private fun allowed(context: Context, uri: Uri, owner: String?): Boolean = when (uri.scheme) {
        ContentResolver.SCHEME_ANDROID_RESOURCE -> owner != null && uri.authority == owner
        ContentResolver.SCHEME_CONTENT -> owner != null && contentAllowed(context, uri, owner)
        else -> false
    }

    private fun contentAllowed(context: Context, uri: Uri, owner: String): Boolean {
        // an authority may carry a user id prefix ("10@com.example.provider")
        val authority = uri.authority?.substringAfterLast('@') ?: return false
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.resolveContentProvider(authority, 0)
        } ?: return false
        if (info.packageName == context.packageName) return false
        if (info.packageName == owner) return true
        // someone else's provider: only on an explicit grant, not on a permission we hold ourselves
        val perm = info.readPermission
        if (perm != null && context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return false
        return context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
    }
}
