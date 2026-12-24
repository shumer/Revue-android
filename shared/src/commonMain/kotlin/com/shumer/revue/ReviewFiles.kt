package com.shumer.revue

import kotlin.uuid.Uuid
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A file changed by a pull request. */
@Serializable
data class PullRequestFile(
    val filename: String,
    /** added, removed, modified, renamed, copied, changed or unchanged. */
    val status: String,
    val additions: Int = 0,
    val deletions: Int = 0,
    /** The unified diff. GitHub leaves it out for binary files, plain renames and very large changes. */
    val patch: String? = null,
    @SerialName("previous_filename") val previousFilename: String? = null,
)

/** How many files one page of the list holds. A patch can be large, so the pages are small. */
const val FILES_PER_PAGE = 30

/** One page of the files a pull request changes. GitHub returns at most 3000 files in total. */
suspend fun GitHubClient.files(ref: PullRequestRef, page: Int): Page<PullRequestFile> =
    list("repos/${ref.repository}/pulls/${ref.number}/files", page = page, perPage = FILES_PER_PAGE, itemSerializer = PullRequestFile.serializer())

/** A place in a diff a comment can be attached to. */
data class DiffAnchor(val line: Int, val side: DiffSide)

/** A changed file with its diff parsed once. */
class ReviewFile(val file: PullRequestFile) {
    val path: String get() = file.filename
    val lines: List<DiffLine> = file.patch?.let(DiffParser::parse).orEmpty()

    /** Every place of this diff that can take a comment. */
    val anchors: Set<DiffAnchor> = lines.mapNotNull { it.anchor }.toSet()

    /** The file name without its folder, and the folder, so a list can show the name whole. */
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', missingDelimiterValue = "")
}

/** A comment on a line written here and not sent yet. It goes out with the review. */
data class PendingComment(val id: Uuid, val path: String, val anchor: DiffAnchor, val body: String)
