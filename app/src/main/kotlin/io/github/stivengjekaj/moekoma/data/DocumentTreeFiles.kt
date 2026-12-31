package io.github.stivengjekaj.moekoma.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import io.github.stivengjekaj.moekoma.core.ComicFiles
import java.io.IOException
import java.io.InputStream

/** A document or a folder in a folder of the Storage Access Framework. */
internal data class TreeChild(val id: String, val name: String, val isFolder: Boolean)

/** The documents and the folders in the folder [parent] of a tree that the user chose. */
internal fun treeChildren(resolver: ContentResolver, tree: Uri, parent: String): List<TreeChild> {
    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
    )
    val children = mutableListOf<TreeChild>()
    resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent), columns, null, null, null)?.use { cursor ->
        while (cursor.moveToNext()) {
            children += TreeChild(cursor.getString(0), cursor.getString(1) ?: "", cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
        }
    }
    return children
}

/** A folder of the device that the user chose with the Storage Access Framework. */
class DocumentTreeFiles(
    private val resolver: ContentResolver,
    private val tree: Uri,
    /** The folder in the tree. With null, it is the root of the tree. */
    private val document: String? = null,
) : ComicFiles {
    override fun forEach(body: (path: String, open: () -> InputStream) -> Unit) {
        walk(document ?: DocumentsContract.getTreeDocumentId(tree), "", body)
    }

    private fun walk(parent: String, prefix: String, body: (path: String, open: () -> InputStream) -> Unit) {
        for ((id, name, isFolder) in treeChildren(resolver, tree, parent)) {
            val path = prefix + name
            if (isFolder) {
                walk(id, "$path/", body)
            } else {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                body(path) { resolver.openInputStream(uri) ?: throw IOException("$name cannot be opened.") }
            }
        }
    }

    /** The name of the folder, for the title of the book. */
    fun name(): String {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.let { return it }
        }
        return id.substringAfterLast(':').substringAfterLast('/').ifEmpty { "Folder" }
    }
}
