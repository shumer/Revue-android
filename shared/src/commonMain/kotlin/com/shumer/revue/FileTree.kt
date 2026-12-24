package com.shumer.revue

/** A file or a folder of a repository. */
data class FileNode(
    val path: String,
    val name: String,
    val kind: Kind,
    val size: Int?,
    /** Empty for anything that is not a directory. */
    val children: List<FileNode> = emptyList(),
) {
    enum class Kind { DIRECTORY, FILE, SUBMODULE }
}

object FileTree {
    /** Turns the flat list GitHub returns into nested nodes, directories first, then by name. */
    fun build(entries: List<GitTree.Entry>): List<FileNode> {
        val byParent = entries.groupBy { it.path.substringBeforeLast('/', "") }
        fun nodes(directory: String): List<FileNode> = byParent[directory].orEmpty().map { entry ->
            val kind = when (entry.type) {
                "tree" -> FileNode.Kind.DIRECTORY
                "commit" -> FileNode.Kind.SUBMODULE
                else -> FileNode.Kind.FILE
            }
            FileNode(entry.path, entry.path.substringAfterLast('/'), kind, entry.size, if (kind == FileNode.Kind.DIRECTORY) nodes(entry.path) else emptyList())
        }.sortedWith(compareBy<FileNode> { it.kind != FileNode.Kind.DIRECTORY }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        return nodes("")
    }

    /** What a folder holds. The empty path is the top of the repository. Null when there is no such folder. */
    fun children(path: String, nodes: List<FileNode>): List<FileNode>? =
        if (path.isEmpty()) nodes else node(path, nodes)?.takeIf { it.kind == FileNode.Kind.DIRECTORY }?.children

    /**
     * The files whose path contains every word of the text, case ignored. Those whose name matches come
     * before those that match only by a folder, and the list stops at `limit`.
     */
    fun files(matching: String, nodes: List<FileNode>, limit: Int = 200): List<FileNode> {
        val words = matching.lowercase().split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val byName = mutableListOf<FileNode>()
        val byPath = mutableListOf<FileNode>()
        fun visit(nodes: List<FileNode>) {
            for (node in nodes) {
                if (node.kind == FileNode.Kind.DIRECTORY) {
                    visit(node.children)
                } else if (node.kind == FileNode.Kind.FILE) {
                    val path = node.path.lowercase()
                    if (!words.all { it in path }) continue
                    val name = node.name.lowercase()
                    if (words.all { it in name }) byName += node else byPath += node
                }
            }
        }
        visit(nodes)
        return (byName + byPath).take(limit)
    }

    fun node(path: String, nodes: List<FileNode>): FileNode? {
        for (node in nodes) {
            if (node.path == path) return node
            if (path.startsWith(node.path + "/")) node(path, node.children)?.let { return it }
        }
        return null
    }

    /** The README at the top of the repository, which the Code tab offers first. */
    fun readme(nodes: List<FileNode>): FileNode? = nodes.firstOrNull { it.kind == FileNode.Kind.FILE && it.name.lowercase().startsWith("readme") }
}

/** What the viewer can do with a file. */
sealed interface FileContent {
    data class Text(val text: String) : FileContent
    class Image(val bytes: ByteArray) : FileContent
    data object Binary : FileContent
    data class TooLarge(val size: Int) : FileContent

    companion object {
        /** Files above this size are not downloaded for viewing. */
        const val SIZE_LIMIT = 1_000_000

        /** Pictures Android can draw. */
        private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico")

        fun isViewable(size: Int?): Boolean = (size ?: 0) <= SIZE_LIMIT

        fun isMarkdown(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in setOf("md", "markdown")

        fun classify(bytes: ByteArray, path: String): FileContent {
            if (path.substringAfterLast('.', "").lowercase() in imageExtensions) return Image(bytes)
            // A NUL byte never appears in text a person wants to read.
            if (bytes.any { it == 0.toByte() }) return Binary
            return try {
                Text(bytes.decodeToString(throwOnInvalidSequence = true))
            } catch (e: CharacterCodingException) {
                Binary
            }
        }
    }
}
