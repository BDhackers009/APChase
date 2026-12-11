package com.bdhackers.aputui

import com.bdhackers.aputui.updates.ManifestFetcher
import com.bdhackers.aputui.updates.RELEASES_BASE_URL
import com.bdhackers.aputui.updates.UpdateController
import com.bdhackers.aputui.updates.UpdateDownloader
import com.bdhackers.aputui.updates.UpdateFailureKind
import com.bdhackers.aputui.updates.UpdateStore
import com.bdhackers.aputui.updates.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateControllerTest {
    @get:Rule
    val tmp: TemporaryFolder = TemporaryFolder()

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    private class FakeStore(
        var now: Long = 1_700_000_000_000L,
        var lastCheck: Long = 0L,
        var dismissed: Long = 0L,
    ) : UpdateStore {
        override fun lastCheckMs(): Long = lastCheck
        override fun stampLastCheck() {
            lastCheck = now
        }
        override fun isAutoCheckDue(): Boolean =
            lastCheck == 0L || now - lastCheck >= UpdateStore.AUTO_CHECK_INTERVAL_MS
        override fun dismissedVersionCode(): Long = dismissed
        override fun dismiss(versionCode: Long) {
            dismissed = versionCode
        }
        override fun clearDismissal() {
            dismissed = 0L
        }
    }

    private class FakeFetcher(
        var json: String? = null,
        var fail: Boolean = false,
        var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
    ) : ManifestFetcher {
        var calls = 0
            private set

        override suspend fun fetchLatestJson(): String {
            calls += 1
            gate?.await()
            if (fail) throw IOException("network down")
            return checkNotNull(json)
        }
    }

    private class FakeDownloader(
        var result: Boolean = true,
        var progressSteps: List<Long> = listOf(500_000L, 1_000_000L),
    ) : UpdateDownloader {
        var calls = 0
            private set
        var lastDest: File? = null
            private set
        var progressObserver: ((Long) -> Unit)? = null

        override fun download(
            url: String,
            expectedSize: Long,
            expectedSha256: String,
            destFile: File,
            onProgress: (Long) -> Unit,
        ): Boolean {
            calls += 1
            lastDest = destFile
            progressSteps.forEach { step ->
                onProgress(step)
                progressObserver?.invoke(step)
            }
            if (result) destFile.writeBytes(byteArrayOf(1))
            return result
        }
    }

    private fun controller(
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        store: FakeStore,
        fetcher: FakeFetcher,
        downloader: FakeDownloader = FakeDownloader(),
        currentVersionCode: Int = 1,
        enabled: Boolean = true,
    ): UpdateController = UpdateController(
        store = store,
        manifestFetcher = fetcher,
        downloader = downloader,
        updateDir = tmp.root,
        currentVersionCode = currentVersionCode,
        updatesEnabled = enabled,
        workDispatcher = StandardTestDispatcher(scheduler),
    )

    private fun manifestJson(
        versionCode: Long = 2L,
        versionName: String = "0.1.1",
        enabled: Boolean? = null,
    ): String {
        val enabledPart = if (enabled == null) "" else ",\"enabled\":$enabled"
        return """{"schema_version":1,"version_code":$versionCode,"version_name":"$versionName",""" +
            """"apk_url":"${RELEASES_BASE_URL}0.1.1/apchase-0.1.1.apk",""" +
            """"sha256":"${"a".repeat(64)}","size_bytes":1000000,"notes":"n"$enabledPart}"""
    }

    @Test
    fun autoCheckWithinThrottleMakesZeroFetches() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore().apply { lastCheck = now }
        val fetcher = FakeFetcher(json = manifestJson())
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()

        assertEquals(0, fetcher.calls)
        assertEquals(UpdateUiState.Idle, vm.state.value)
        assertEquals(1_700_000_000_000L, store.lastCheck)
    }

    @Test
    fun autoCheckAtTwelveHourBoundaryFetchesAndOffers() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore().apply {
            lastCheck = now - UpdateStore.AUTO_CHECK_INTERVAL_MS
        }
        val fetcher = FakeFetcher(json = manifestJson())
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()

        assertEquals(1, fetcher.calls)
        val state = vm.state.value
        assertTrue(state is UpdateUiState.Available)
        assertEquals(2L, (state as UpdateUiState.Available).manifest.versionCode)
        // The attempt stamps the throttle clock.
        assertEquals(store.now, store.lastCheck)
    }

    @Test
    fun throttledSkipDoesNotLatchTheInProcessGuard() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore().apply { lastCheck = now }
        val fetcher = FakeFetcher(json = manifestJson())
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()
        assertEquals(0, fetcher.calls)

        store.now += UpdateStore.AUTO_CHECK_INTERVAL_MS
        vm.checkOnLaunch()
        advanceUntilIdle()

        assertEquals(1, fetcher.calls)
        assertTrue(vm.state.value is UpdateUiState.Available)
    }

    @Test
    fun secondAutoCheckInSameProcessIsGuarded() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val fetcher = FakeFetcher(json = manifestJson())
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()
        assertEquals(1, fetcher.calls)
        assertTrue(vm.state.value is UpdateUiState.Available)

        store.now += UpdateStore.AUTO_CHECK_INTERVAL_MS * 2
        vm.checkOnLaunch()
        advanceUntilIdle()

        assertEquals(1, fetcher.calls)
        assertTrue(vm.state.value is UpdateUiState.Available)
    }

    @Test
    fun autoEqualVersionStaysIdle() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val fetcher = FakeFetcher(json = manifestJson(versionCode = 1L))
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()

        assertEquals(1, fetcher.calls)
        assertEquals(UpdateUiState.Idle, vm.state.value)
    }

    @Test
    fun autoInvalidManifestAndFetchFailureStayIdleSilently() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val fetcher = FakeFetcher(json = "{not json")
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()
        assertEquals(UpdateUiState.Idle, vm.state.value)

        val failingStore = FakeStore()
        val failingFetcher = FakeFetcher(fail = true)
        val failingVm = controller(testScheduler, failingStore, failingFetcher)
        failingVm.checkOnLaunch()
        advanceUntilIdle()
        assertEquals(UpdateUiState.Idle, failingVm.state.value)
    }

    @Test
    fun autoDisabledManifestStaysIdleWithoutOffer() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val fetcher = FakeFetcher(json = manifestJson(enabled = false))
        val vm = controller(testScheduler, store, fetcher)

        vm.checkOnLaunch()
        advanceUntilIdle()

        assertEquals(UpdateUiState.Idle, vm.state.value)
    }

    @Test
    fun manualCheckBypassesThrottleStampsAndShowsUpToDate() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore().apply { lastCheck = now }
        val fetcher = FakeFetcher(json = manifestJson(versionCode = 1L))
        val vm = controller(testScheduler, store, fetcher)

        store.now += 60_000L
        vm.checkManual()
        advanceUntilIdle()

        assertEquals(1, fetcher.calls)
        assertEquals(store.now, store.lastCheck)
        assertEquals(UpdateUiState.UpToDate, vm.state.value)
    }

    @Test
    fun manualInvalidManifestAndFetchFailureSurfaceCheckError() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(json = "{not json"),
        )
        vm.checkManual()
        advanceUntilIdle()
        assertEquals(
            UpdateUiState.Failed(UpdateFailureKind.Check),
            vm.state.value,
        )

        val failingVm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(fail = true),
        )
        failingVm.checkManual()
        advanceUntilIdle()
        assertEquals(
            UpdateUiState.Failed(UpdateFailureKind.Check),
            failingVm.state.value,
        )
    }

    @Test
    fun manualDisabledManifestReturnsToIdleNotAnError() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(json = manifestJson(enabled = false)),
        )

        vm.checkManual()
        advanceUntilIdle()

        assertEquals(UpdateUiState.Idle, vm.state.value)
    }

    @Test
    fun dismissPersistsAndSuppressesAutoButManualReoffers() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val fetcher = FakeFetcher(json = manifestJson())
        val vm = controller(testScheduler, store, fetcher)

        vm.checkManual()
        advanceUntilIdle()
        assertTrue(vm.state.value is UpdateUiState.Available)

        vm.dismiss()
        assertEquals(UpdateUiState.Idle, vm.state.value)
        assertEquals(2L, store.dismissed)

        // Auto path after the throttle window respects the dismissal.
        store.now += UpdateStore.AUTO_CHECK_INTERVAL_MS + 1L
        vm.checkOnLaunch()
        advanceUntilIdle()
        assertEquals(UpdateUiState.Idle, vm.state.value)
        assertEquals(2L, store.dismissed)

        // Manual path clears the dismissal and re-offers the same version.
        vm.checkManual()
        advanceUntilIdle()
        assertEquals(0L, store.dismissed)
        assertTrue(vm.state.value is UpdateUiState.Available)
    }

    @Test
    fun downloadSuccessBecomesReadyToInstall() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val downloader = FakeDownloader(result = true)
        val vm = controller(testScheduler, store, FakeFetcher(json = manifestJson()), downloader)

        var sawDownloading = false
        downloader.progressObserver = {
            if (vm.state.value is UpdateUiState.Downloading) sawDownloading = true
        }

        vm.checkManual()
        advanceUntilIdle()
        vm.download()
        advanceUntilIdle()
        assertTrue(sawDownloading)
        val state = vm.state.value
        assertTrue(state is UpdateUiState.ReadyToInstall)
        val ready = state as UpdateUiState.ReadyToInstall
        assertEquals(2L, ready.manifest.versionCode)
        assertEquals(tmp.root, ready.file.parentFile)
        assertEquals("apchase-update-2.apk", ready.file.name)
        assertEquals(1, downloader.calls)
    }

    @Test
    fun downloadFailureAfterManualCheckSurfacesDownloadError() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(json = manifestJson()),
            FakeDownloader(result = false),
        )

        vm.checkManual()
        advanceUntilIdle()
        vm.download()
        advanceUntilIdle()

        assertEquals(
            UpdateUiState.Failed(UpdateFailureKind.Download),
            vm.state.value,
        )
    }

    @Test
    fun downloadFailureAfterAutoOfferStaysIdle() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(json = manifestJson()),
            FakeDownloader(result = false),
        )

        vm.checkOnLaunch()
        advanceUntilIdle()
        assertTrue(vm.state.value is UpdateUiState.Available)

        vm.download()
        advanceUntilIdle()

        assertEquals(UpdateUiState.Idle, vm.state.value)
    }

    @Test
    fun killSwitchOffNeverFetchesFromAnyEntryPoint() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FakeStore()
        val fetcher = FakeFetcher(json = manifestJson())
        val downloader = FakeDownloader()
        val vm = controller(testScheduler, store, fetcher, downloader, enabled = false)

        vm.checkOnLaunch()
        vm.checkManual()
        vm.download()
        advanceUntilIdle()

        assertEquals(0, fetcher.calls)
        assertEquals(0, downloader.calls)
        assertEquals(UpdateUiState.Idle, vm.state.value)
        assertEquals(0L, store.lastCheck)
    }

    @Test
    fun resetAfterInstallAttemptReturnsReadyStateToIdle() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(json = manifestJson()),
            FakeDownloader(result = true),
        )

        vm.resetAfterInstallAttempt()
        assertEquals(UpdateUiState.Idle, vm.state.value)

        vm.checkManual()
        advanceUntilIdle()
        vm.download()
        advanceUntilIdle()
        assertTrue(vm.state.value is UpdateUiState.ReadyToInstall)

        vm.resetAfterInstallAttempt()
        assertEquals(UpdateUiState.Idle, vm.state.value)
    }

    @Test
    fun checkingStateIsVisibleWhileManualFetchRuns() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val vm = controller(
            testScheduler,
            FakeStore(),
            FakeFetcher(json = manifestJson(), gate = gate),
        )

        vm.checkManual()
        runCurrent()

        val state = vm.state.value
        assertTrue(state is UpdateUiState.Checking)
        assertTrue((state as UpdateUiState.Checking).manual)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value is UpdateUiState.Available)
    }
}