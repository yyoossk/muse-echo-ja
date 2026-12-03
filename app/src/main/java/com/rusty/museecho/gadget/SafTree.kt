package com.rusty.museecho.gadget

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * The SAF (Storage Access Framework) tree plumbing shared by
 * [ModelBackup] and [PairingExport]: listing a picked folder's
 * children and finding-or-creating child files/directories in it.
 * Both features used to carry identical private copies of these
 * four helpers; they live here once now. The behaviour is exactly
 * what both copies did — same query columns, same MIME types, same
 * error messages.
 */
internal object SafTree {
    data class Child(val docId: String, val name: String, val isDir: Boolean)

    fun children(context: Context, treeUri: Uri, parentDocId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val out = mutableListOf<Child>()
        context.contentResolver.query(
            uri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                out += Child(
                    c.getString(0),
                    c.getString(1) ?: "",
                    c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        }
        return out
    }

    fun docUri(treeUri: Uri, docId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

    /** Find (or create) a child file, deleting any same-named one first so the copy is whole. */
    fun ensureFile(context: Context, treeUri: Uri, parentDocId: String, name: String): Uri {
        children(context, treeUri, parentDocId).firstOrNull { it.name == name && !it.isDir }?.let {
            DocumentsContract.deleteDocument(context.contentResolver, docUri(treeUri, it.docId))
        }
        return DocumentsContract.createDocument(
            context.contentResolver, docUri(treeUri, parentDocId),
            "application/octet-stream", name,
        ) ?: error("ファイルを作れませんでした")
    }

    /** Find (or create) a child directory; returns its document id. */
    fun ensureDir(context: Context, treeUri: Uri, parentDocId: String, name: String): String {
        children(context, treeUri, parentDocId).firstOrNull { it.name == name && it.isDir }?.let { return it.docId }
        val created = DocumentsContract.createDocument(
            context.contentResolver, docUri(treeUri, parentDocId),
            DocumentsContract.Document.MIME_TYPE_DIR, name,
        ) ?: error("フォルダを作れませんでした")
        return DocumentsContract.getDocumentId(created)
    }
}
