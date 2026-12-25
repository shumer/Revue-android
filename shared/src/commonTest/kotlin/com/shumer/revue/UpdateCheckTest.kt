package com.shumer.revue

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class UpdateCheckTest {
    private fun release(tag: String = "v0.3.0", draft: Boolean = false, prerelease: Boolean = false, assets: List<String> = listOf("Revue-0.3.0.apk")) =
        Release(id = 1, tagName = tag, htmlUrl = "https://github.com/shumer/Revue-android/releases/tag/$tag", draft = draft, prerelease = prerelease,
            assets = assets.mapIndexed { index, name -> ReleaseAsset(id = 7L + index, name = name, size = 10) })

    private fun releaseJson(tag: String) =
        Reply(body = """{"id": 1, "tag_name": "$tag", "html_url": "https://github.com/shumer/Revue-android/releases/tag/$tag", "draft": false, "prerelease": false,
            "assets": [{"id": 7, "name": "Revue-${tag.removePrefix("v")}.apk", "size": 3}]}""")

    /** The installer of a platform whose builds end in one suffix: ".apk" on Android, ".msi" on Windows. */
    private class Installed(val suffix: String = ".apk", val fails: Boolean = false) : UpdateInstaller {
        val builds = mutableListOf<Pair<String, ByteArray>>()

        override fun isBuild(assetName: String) = assetName.startsWith("Revue-") && assetName.endsWith(suffix)

        override suspend fun install(update: AvailableUpdate, bytes: ByteArray) {
            if (fails) error("No room")
            builds += update.version.toString() to bytes
        }
    }

    private val apk = Installed()::isBuild
    private val msi = Installed(".msi")::isBuild

    private fun store(transport: StubTransport, current: String = "0.2.0", installed: Installed = Installed()) =
        UpdateStore(current, GitHubClient(token = null, transport = transport), installed)

    @Test
    fun versionsCompareByNumber() {
        val nine = assertNotNull(SemanticVersion.parse("0.9"))
        val ten = assertNotNull(SemanticVersion.parse("v0.10"))
        assertTrue(nine < ten && ten > nine)
        assertEquals(SemanticVersion.parse("1.0"), SemanticVersion.parse("1.0.0"))
        assertEquals(SemanticVersion.parse("1.0").hashCode(), SemanticVersion.parse("1.0.0").hashCode())
        for (bad in listOf("", "1..2", "1.x", "-1.2", "+1", "99999999999")) assertNull(SemanticVersion.parse(bad), bad)
        assertEquals("0.10", ten.toString())
    }

    @Test
    fun onlyANewerPublishedReleaseWithABuildCounts() {
        assertEquals("0.3.0", UpdateCheck.available("0.2.0", release(), apk)?.version.toString())
        assertEquals(7L, UpdateCheck.available("0.2.0", release(), apk)?.asset?.id)
        assertNull(UpdateCheck.available("0.3.0", release(), apk))
        assertNull(UpdateCheck.available("0.4.0", release(), apk))
        assertNull(UpdateCheck.available("0.2.0", release(draft = true), apk))
        assertNull(UpdateCheck.available("0.2.0", release(prerelease = true), apk))
        assertNull(UpdateCheck.available("0.2.0", release("nightly"), apk))
        assertNull(UpdateCheck.available("0.2.0", release(assets = listOf("Source.zip", "Revue-0.3.0-macos.zip")), apk))
        assertNull(UpdateCheck.available("dev", release(), apk))
        assertEquals("Revue-0.3.0.apk", UpdateCheck.asset(release(assets = listOf("notes.txt", "Revue-0.3.0.apk")), apk)?.name)
    }

    @Test
    fun eachPlatformTakesOnlyItsOwnBuildOfARelease() {
        // A release with both builds: each side finds its own file.
        val both = release(assets = listOf("Revue-0.3.0.msi", "Revue-0.3.0.apk"))
        assertEquals("Revue-0.3.0.apk", UpdateCheck.available("0.2.0", both, apk)?.asset?.name)
        assertEquals("Revue-0.3.0.msi", UpdateCheck.available("0.2.0", both, msi)?.asset?.name)
        // A release that holds only the other platform's build is not an update here, however new it is.
        assertNull(UpdateCheck.available("0.2.0", release(assets = listOf("Revue-0.3.0.msi")), apk))
        assertNull(UpdateCheck.available("0.2.0", release(assets = listOf("Revue-0.3.0.apk")), msi))
    }

    @Test
    fun aReleaseWithoutThisPlatformsBuildLeavesTheStoreUpToDate() = runTest {
        val transport = StubTransport.replies("/repos/shumer/Revue-android/releases/latest" to releaseJson("v0.3.0"))
        val windows = store(transport, installed = Installed(".msi"))
        windows.check()
        assertTrue(windows.state.value.isChecked)
        assertNull(windows.state.value.available)
        assertNull(windows.state.value.error)
    }

    @Test
    fun aCheckFindsANewerReleaseWithoutAToken() = runTest {
        val transport = StubTransport.replies("/repos/shumer/Revue-android/releases/latest" to releaseJson("v0.3.0"))
        val store = store(transport)
        store.check()
        assertEquals("0.3.0", store.state.value.available?.version.toString())
        assertTrue(store.state.value.isChecked && !store.state.value.isBusy)
        assertNull(transport.requests.single().headers["Authorization"])
    }

    @Test
    fun theSameVersionAndNoReleaseAtAllAreUpToDate() = runTest {
        val same = store(StubTransport.replies("/repos/shumer/Revue-android/releases/latest" to releaseJson("v0.2.0")))
        same.check()
        assertTrue(same.state.value.isChecked)
        assertNull(same.state.value.available)

        val none = store(StubTransport.replies("/repos/shumer/Revue-android/releases/latest" to Reply(status = 404, body = """{"message": "Not Found"}""")))
        none.check()
        assertTrue(none.state.value.isChecked)
        assertNull(none.state.value.error)
    }

    @Test
    fun aCheckThatFailsSaysWhyAndKeepsWhatWasFound() = runTest {
        val transport = StubTransport.sequences(
            "/repos/shumer/Revue-android/releases/latest" to listOf(releaseJson("v0.3.0"), Reply(status = 500, body = """{"message": "Boom"}""")),
        )
        val store = store(transport)
        store.check()
        store.check()
        assertIs<GitHubError.Http>(store.state.value.error)
        assertEquals("0.3.0", store.state.value.available?.version.toString())
        assertFalse(store.state.value.isBusy)
    }

    @Test
    fun installHandsTheBuildToTheInstallerAndKeepsTheOffer() = runTest {
        val installed = Installed()
        val transport = StubTransport.replies(
            "/repos/shumer/Revue-android/releases/latest" to releaseJson("v0.3.0"),
            "/repos/shumer/Revue-android/releases/assets/7" to Reply(bytes = byteArrayOf(1, 2, 3)),
        )
        val store = store(transport, installed = installed)
        store.install()
        assertTrue(installed.builds.isEmpty())
        store.check()
        store.install()
        assertEquals("0.3.0", installed.builds.single().first)
        assertContentEquals(byteArrayOf(1, 2, 3), installed.builds.single().second)
        assertNotNull(store.state.value.available)
        assertFalse(store.state.value.isBusy)
    }

    @Test
    fun aDownloadOrAnInstallerThatFailsSaysWhy() = runTest {
        val refused = store(StubTransport.replies(
            "/repos/shumer/Revue-android/releases/latest" to releaseJson("v0.3.0"),
            "/repos/shumer/Revue-android/releases/assets/7" to Reply(status = 502, body = """{"message": "Bad gateway"}"""),
        ))
        refused.check()
        refused.install()
        assertIs<GitHubError.Http>(refused.state.value.error)

        val broken = store(StubTransport.replies(
            "/repos/shumer/Revue-android/releases/latest" to releaseJson("v0.3.0"),
            "/repos/shumer/Revue-android/releases/assets/7" to Reply(bytes = byteArrayOf(1)),
        ), installed = Installed(fails = true))
        broken.check()
        broken.install()
        assertEquals("No room", broken.state.value.error?.message)
        assertFalse(broken.state.value.isBusy)
    }
}
