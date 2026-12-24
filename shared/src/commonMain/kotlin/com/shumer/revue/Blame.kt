package com.shumer.revue

import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A run of lines last changed by the same commit. */
@Serializable
data class BlameRange(
    /** First and last line, starting at 1. */
    val startingLine: Int,
    val endingLine: Int,
    val commit: Commit,
) {
    @Serializable
    data class Commit(
        val oid: String,
        val messageHeadline: String,
        @Serializable(InstantSerializer::class) val committedDate: Instant,
        val author: Author? = null,
    ) {
        val authorName: String get() = author?.user?.login ?: author?.name ?: "Unknown"
    }

    @Serializable
    data class Author(val name: String? = null, val user: User? = null)

    @Serializable
    data class User(val login: String)
}

@Serializable
private class BlameResult(val repository: Repository? = null) {
    @Serializable
    class Repository(val `object`: Object? = null)

    /** `blame` is missing when the ref points at something that is not a commit. */
    @Serializable
    class Object(val blame: Blame? = null)

    @Serializable
    class Blame(val ranges: List<BlameRange>)
}

private const val BLAME_QUERY = """
query(${'$'}owner: String!, ${'$'}name: String!, ${'$'}expression: String!, ${'$'}path: String!) {
  repository(owner: ${'$'}owner, name: ${'$'}name) { object(expression: ${'$'}expression) { ... on Commit {
    blame(path: ${'$'}path) { ranges { startingLine endingLine
      commit { oid messageHeadline committedDate author { name user { login } } } } }
  } } }
}
"""

/** Who last changed each line of a file. Only GraphQL has blame. */
suspend fun GitHubClient.blame(repository: String, ref: String, path: String): List<BlameRange> {
    val (owner, name) = GitHubClient.ownerAndName(repository)
    val variables = buildJsonObject {
        put("owner", owner)
        put("name", name)
        put("expression", ref)
        put("path", path)
    }
    // A repository or a ref the token cannot see comes back as null, not as an error.
    return graphQL(BLAME_QUERY, variables, BlameResult.serializer()).repository?.`object`?.blame?.ranges ?: throw GitHubError.Http(404, null)
}

/** One line of a file with the commit that last changed it. */
data class BlameLine(
    /** The line number, starting at 1. */
    val number: Int,
    val text: String,
    /** Null when GitHub's blame does not cover the line. */
    val commit: BlameRange.Commit?,
    /** True on the first line of a run of lines from one commit; the commit is written out there. */
    val startsRange: Boolean,
)

object BlameLayout {
    /** The lines of a text as the code view numbers them. A final newline does not start a line. */
    fun lines(text: String): List<String> {
        val lines = text.split("\n")
        return if (lines.size > 1 && lines.last().isEmpty()) lines.dropLast(1) else lines
    }

    fun rows(text: String, ranges: List<BlameRange>): List<BlameLine> {
        val lines = lines(text)
        val commits = arrayOfNulls<BlameRange.Commit>(lines.size)
        val starts = mutableSetOf<Int>()
        for (range in ranges) {
            // Blame is for the commit on screen, but never trust the numbers to fit the text.
            val first = maxOf(range.startingLine, 1)
            val last = minOf(range.endingLine, lines.size)
            if (first > last) continue
            starts += first
            for (line in first..last) commits[line - 1] = range.commit
        }
        return lines.mapIndexed { index, line -> BlameLine(index + 1, line, commits[index], (index + 1) in starts) }
    }
}
