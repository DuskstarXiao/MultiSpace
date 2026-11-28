package com.multispace.engine.stub

import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.multispace.engine.hook.TargetAppLoader

/**
 * Placeholder ContentProvider pool (:p0 .. :p9) routing proxied URIs of the form:
 * `content://<clonePkg>.stub.pX/<targetAuthority>/<rest>` to the target app's local ContentProvider.
 */
open class StubProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun dispatch(uri: Uri): Pair<ContentProvider, Uri>? {
        val segments = uri.pathSegments
        if (segments.isEmpty()) return null
        val targetAuth = segments[0]
        val targetProvider = TargetAppLoader.getOrInstallProviderByAuthority(targetAuth) ?: return null
        val restPath = segments.drop(1).joinToString("/")
        val targetUri = Uri.Builder()
            .scheme("content")
            .authority(targetAuth)
            .encodedPath(if (restPath.isEmpty()) "" else "/$restPath")
            .encodedQuery(uri.encodedQuery)
            .build()
        return targetProvider to targetUri
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val (provider, targetUri) = dispatch(uri) ?: return null
        return provider.query(targetUri, projection, selection, selectionArgs, sortOrder)
    }

    override fun getType(uri: Uri): String? {
        val (provider, targetUri) = dispatch(uri) ?: return null
        return provider.getType(targetUri)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val (provider, targetUri) = dispatch(uri) ?: return null
        return provider.insert(targetUri, values)
    }

    override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int {
        val (provider, targetUri) = dispatch(uri) ?: return 0
        return provider.bulkInsert(targetUri, values)
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val (provider, targetUri) = dispatch(uri) ?: return 0
        return provider.delete(targetUri, selection, selectionArgs)
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        val (provider, targetUri) = dispatch(uri) ?: return 0
        return provider.update(targetUri, values, selection, selectionArgs)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val (provider, targetUri) = dispatch(uri) ?: return null
        return provider.openFile(targetUri, mode)
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        val (provider, targetUri) = dispatch(uri) ?: return null
        return provider.openAssetFile(targetUri, mode)
    }

    override fun openTypedAssetFile(uri: Uri, mimeTypeFilter: String, opts: Bundle?): AssetFileDescriptor? {
        val (provider, targetUri) = dispatch(uri) ?: return null
        return provider.openTypedAssetFile(targetUri, mimeTypeFilter, opts)
    }

    override fun applyBatch(operations: ArrayList<ContentProviderOperation>): Array<ContentProviderResult> {
        if (operations.isEmpty()) return emptyArray()
        val first = dispatch(operations[0].uri) ?: return emptyArray()
        return first.first.applyBatch(operations)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val targetAuth = extras?.getString("ms.provider.authority")
        val targetProvider = TargetAppLoader.getOrInstallProviderByAuthority(targetAuth) ?: return null
        return targetProvider.call(method, arg, extras)
    }

    class P0 : StubProvider()
    class P1 : StubProvider()
    class P2 : StubProvider()
    class P3 : StubProvider()
    class P4 : StubProvider()
    class P5 : StubProvider()
    class P6 : StubProvider()
    class P7 : StubProvider()
    class P8 : StubProvider()
    class P9 : StubProvider()
}
