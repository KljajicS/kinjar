package app.kinjar.ui.update

import androidx.lifecycle.viewModelScope
import app.kinjar.data.update.UpdateManifest
import app.kinjar.data.update.UpdateSource
import app.kinjar.data.update.UpdateEnvironment
import app.kinjar.data.update.SyncVersionGate
import app.kinjar.data.update.SyncVersionUnconfirmed
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val environment = FakeEnvironment()
    private val source = FakeSource()
    private val models = mutableListOf<UpdateViewModel>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() {
        runTest(dispatcher) { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun model() = UpdateViewModel(source, environment).also { models += it }

    @Test fun `only confirmed current version can sync including after a foreground recheck`() = runTest(dispatcher) {
        val gate = SyncVersionGate(source, environment)
        val vm = UpdateViewModel(source, environment, gate).also { models += it }
        assertThrows(SyncVersionUnconfirmed::class.java) { gate.requireCurrent() }
        source.lookup = { release.copy(versionCode = environment.versionCode) }
        vm.onForeground()
        runCurrent()
        gate.requireCurrent()

        val pending = CompletableDeferred<UpdateManifest>()
        source.lookup = { pending.await() }
        vm.onBackground()
        vm.onForeground()
        runCurrent()
        assertThrows(SyncVersionUnconfirmed::class.java) { gate.requireCurrent() }
        pending.completeExceptionally(IOException())
        runCurrent()
        assertThrows(SyncVersionUnconfirmed::class.java) { gate.requireCurrent() }
        assertFalse(vm.state.value.visible)
    }

    @Test fun `background work detects required update and informs open app before sync`() = runTest(dispatcher) {
        val gate = SyncVersionGate(source, environment)
        val vm = UpdateViewModel(source, environment, gate).also { models += it }
        assertTrue(runCatching { gate.checkBeforeSync() }.exceptionOrNull() is SyncVersionUnconfirmed)
        runCurrent()
        assertTrue(vm.state.value.visible)
        assertEquals(release, vm.state.value.release)
        assertEquals(release, environment.requiredRelease)

        source.lookup = { release.copy(minSdk = environment.sdk + 1) }
        assertTrue(runCatching { gate.checkBeforeSync() }.exceptionOrNull() is SyncVersionUnconfirmed)
        assertThrows(SyncVersionUnconfirmed::class.java) { gate.requireCurrent() }
        runCurrent()
        assertFalse(vm.state.value.visible)
        source.lookup = { release.copy(versionCode = environment.versionCode) }
        gate.checkBeforeSync()
        gate.requireCurrent()
    }

    @Test fun `confirmed update blocks dismissal and stays visible on return`() = runTest(dispatcher) {
        val vm = model()
        vm.onForeground()
        assertFalse(vm.state.value.visible)
        runCurrent()
        assertTrue(vm.state.value.visible)
        assertEquals(release, vm.state.value.release)
        assertEquals(0, source.downloads)
        vm.dismiss()
        vm.onForeground()
        runCurrent()
        assertTrue(vm.state.value.visible)
        assertEquals(1, source.checks)
        vm.onBackground()
        runCurrent()
        vm.onForeground()
        runCurrent()
        assertTrue(vm.state.value.visible)
        assertEquals(2, source.checks)
    }

    @Test fun `automatic current incompatible and failed checks stay hidden`() = runTest(dispatcher) {
        val vm = model()
        for (candidate in listOf(release.copy(versionCode = 13), release.copy(minSdk = 37), null)) {
            source.lookup = { candidate ?: throw IOException() }
            vm.onForeground()
            runCurrent()
            assertFalse(vm.state.value.visible)
            assertNull(vm.state.value.release)
            assertFalse(vm.state.value.busy)
            vm.onBackground()
            runCurrent()
        }
        assertEquals(3, source.checks)
    }

    @Test fun `manual check joins automatic check and exposes failure`() = runTest(dispatcher) {
        val waiting = CompletableDeferred<UpdateManifest>()
        source.lookup = { waiting.await() }
        val vm = model()
        vm.onForeground()
        runCurrent()
        vm.check()
        assertTrue(vm.state.value.visible)
        waiting.completeExceptionally(IOException())
        runCurrent()
        assertEquals(1, source.checks)
        assertEquals(UpdateNotice.CHECK_FAILED, vm.state.value.notice)
    }

    @Test fun `foreground return preserves ready update without another check`() = runTest(dispatcher) {
        val vm = model()
        vm.onForeground()
        runCurrent()
        vm.download()
        runCurrent()
        vm.onBackground()
        runCurrent()
        vm.onForeground()
        runCurrent()
        assertEquals(1, source.checks)
        assertTrue(vm.state.value.ready)
        assertTrue(vm.state.value.visible)
        assertNull(vm.state.value.handoff)
    }

    @Test fun `background cancels automatic check and next opening retries`() = runTest(dispatcher) {
        source.lookup = { awaitCancellation() }
        val vm = model()
        vm.onForeground()
        runCurrent()
        vm.onBackground()
        runCurrent()
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.visible)
        source.lookup = { release }
        vm.onForeground()
        runCurrent()
        assertEquals(2, source.checks)
        assertTrue(vm.state.value.visible)
    }

    @Test fun `creation never checks and explicit checks are not throttled`() = runTest(dispatcher) {
        val vm = model()
        runCurrent()
        assertEquals(0, source.checks)
        assertFalse(vm.state.value.visible)
        vm.check()
        runCurrent()
        assertEquals(1, source.checks)
        vm.check()
        runCurrent()
        assertEquals(2, source.checks)
        val recreated = model()
        runCurrent()
        assertEquals(2, source.checks)
        recreated.check()
        runCurrent()
        assertEquals(3, source.checks)
    }

    @Test fun `repeated request and opening settings share pending check and receive its failure`() = runTest(dispatcher) {
        val waiting = CompletableDeferred<UpdateManifest>()
        source.lookup = { waiting.await() }
        val vm = model()
        vm.check()
        runCurrent()
        vm.check()
        vm.show()
        assertTrue(vm.state.value.visible)
        waiting.completeExceptionally(IOException())
        runCurrent()
        assertEquals(1, source.checks)
        assertEquals(UpdateNotice.CHECK_FAILED, vm.state.value.notice)
        assertFalse(vm.state.value.checking)
    }

    @Test fun `check failures are visible and allow retry`() = runTest(dispatcher) {
        source.lookup = { throw IOException() }
        val vm = model()
        vm.check()
        runCurrent()
        assertTrue(vm.state.value.visible)
        assertEquals(UpdateNotice.CHECK_FAILED, vm.state.value.notice)
        source.lookup = { release }
        vm.check()
        runCurrent()
        assertEquals(release, vm.state.value.release)
        assertNull(vm.state.value.notice)
    }

    @Test fun `closing pending check cancels it and allows retry`() = runTest(dispatcher) {
        source.lookup = { awaitCancellation() }
        val vm = model()
        vm.check()
        runCurrent()
        assertTrue(vm.state.value.checking)
        vm.dismiss()
        runCurrent()
        assertFalse(vm.state.value.visible)
        assertFalse(vm.state.value.checking)
        source.lookup = { release }
        vm.check()
        runCurrent()
        assertEquals(2, source.checks)
        assertEquals(release, vm.state.value.release)
    }

    @Test fun `required update survives offline restart until installed or withdrawn`() = runTest(dispatcher) {
        val vm = model()
        vm.check()
        runCurrent()
        source.lookup = { throw IOException() }
        val reopened = model()
        assertEquals(release, reopened.state.value.release)
        reopened.onForeground()
        runCurrent()
        reopened.dismiss()
        assertTrue(reopened.state.value.visible)
        environment.versionCode = release.versionCode
        assertFalse(model().state.value.visible)
        environment.versionCode--
        source.lookup = { release.copy(versionCode = environment.versionCode) }
        reopened.onBackground()
        reopened.onForeground()
        runCurrent()
        assertFalse(reopened.state.value.visible)
        assertNull(environment.requiredRelease)
    }

    @Test fun `older current and incompatible releases never become install candidates`() = runTest(dispatcher) {
        val vm = model()
        for (code in listOf(12L, 13L)) {
            source.lookup = { release.copy(versionCode = code) }
            vm.check()
            runCurrent()
            assertNull(vm.state.value.release)
            assertEquals(UpdateNotice.CURRENT, vm.state.value.notice)
        }
        source.lookup = { release.copy(minSdk = 37) }
        vm.check()
        runCurrent()
        assertNull(vm.state.value.release)
        assertEquals(UpdateNotice.INCOMPATIBLE, vm.state.value.notice)
        vm.download()
        runCurrent()
        assertEquals(0, source.downloads)
    }

    @Test fun `download is verified again before installer handoff and tampering refuses install`() = runTest(dispatcher) {
        val vm = model()
        vm.check()
        runCurrent()
        vm.download()
        runCurrent()
        assertTrue(vm.state.value.ready)
        assertEquals(1, environment.verifications)
        environment.verification = { throw IllegalArgumentException() }
        vm.install()
        runCurrent()
        assertEquals(2, environment.verifications)
        assertFalse(vm.state.value.ready)
        assertNull(vm.consumeHandoff())
        assertEquals(UpdateNotice.VERIFY_FAILED, vm.state.value.notice)
    }

    @Test fun `settings return never triggers installation and handoff is consumed once`() = runTest(dispatcher) {
        val vm = model()
        vm.check()
        runCurrent()
        vm.download()
        runCurrent()
        vm.install()
        runCurrent()
        assertEquals(source.file, vm.consumeHandoff())
        assertNull(vm.consumeHandoff())
        vm.permissionReturned(false)
        assertEquals(UpdateNotice.PERMISSION_REQUIRED, vm.state.value.notice)
        vm.permissionReturned(true)
        assertNull(vm.state.value.handoff)
        assertTrue(vm.state.value.ready)
        vm.install()
        runCurrent()
        assertEquals(source.file, vm.consumeHandoff())
    }

    @Test fun `background cancels pending download and cannot hand off installer`() = runTest(dispatcher) {
        source.transfer = { awaitCancellation() }
        val vm = model()
        vm.check()
        runCurrent()
        vm.download()
        runCurrent()
        assertTrue(vm.state.value.downloading)
        vm.onBackground()
        runCurrent()
        assertFalse(vm.state.value.busy)
        assertFalse(vm.state.value.ready)
        assertNull(vm.state.value.handoff)
        assertNull(vm.state.value.notice)
    }

    @Test fun `background during verification cancels pending installer handoff`() = runTest(dispatcher) {
        val vm = model()
        vm.check()
        runCurrent()
        vm.download()
        runCurrent()
        environment.verification = { awaitCancellation() }
        vm.install()
        runCurrent()
        vm.onBackground()
        runCurrent()
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.handoff)
    }

    @Test fun `new model never resumes installation from downloaded state`() = runTest(dispatcher) {
        val original = model()
        original.check()
        runCurrent()
        original.download()
        runCurrent()
        assertTrue(original.state.value.ready)
        val recreated = model()
        recreated.permissionReturned(true)
        recreated.check()
        runCurrent()
        recreated.install()
        runCurrent()
        assertFalse(recreated.state.value.ready)
        assertNull(recreated.state.value.handoff)
    }

    @Test fun `debug environment does not request metadata or downloads`() = runTest(dispatcher) {
        environment.enabled = false
        val vm = model()
        vm.onForeground()
        vm.check()
        vm.check()
        vm.show()
        vm.download()
        vm.install()
        runCurrent()
        assertEquals(0, source.checks)
        assertEquals(0, source.downloads)
        assertFalse(vm.state.value.visible)
    }

    private class FakeEnvironment : UpdateEnvironment {
        override var enabled = true
        override var versionCode = 13L
        override var requiredRelease: UpdateManifest? = null
        override val versionName = "0.3.10"
        override val sdk = 36
        var verifications = 0
        var verification: suspend () -> Unit = { }
        override suspend fun verify(file: File, release: UpdateManifest) {
            verifications++
            verification()
        }
    }

    private class FakeSource : UpdateSource {
        var checks = 0
        var downloads = 0
        val file = File("update.apk")
        var lookup: suspend () -> UpdateManifest = { release }
        var transfer: suspend () -> File = { file }
        override suspend fun latest(): UpdateManifest { checks++; return lookup() }
        override suspend fun download(release: UpdateManifest, onProgress: (Long) -> Unit): File {
            downloads++
            onProgress(release.sizeBytes)
            return transfer()
        }
    }

    companion object {
        private val release = UpdateManifest(1, 14, "0.3.11", 26,
            "https://github.com/KljajicS/kinjar/releases/download/v0.3.11/kinjar-release.apk", 1234, "a".repeat(64))
    }
}
