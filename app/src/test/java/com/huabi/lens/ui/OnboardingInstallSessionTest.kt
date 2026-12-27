package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The onboarding install session bridges the installer to Compose state. */
class OnboardingInstallSessionTest {

    private var state = OnboardingUiState()
    private val session = OnboardingInstallSession(
        read = { state },
        write = { state = it },
    )

    @Test fun progressHandleDrivesOverlayStateAndDismissClearsIt() {
        val handle = session.beginProgress("Spanish") {}
        val progress = state.install
        assertEquals("Spanish", progress?.title)
        assertEquals("", progress?.message)

        handle.setMessage("Downloading definitions")
        handle.setProgress(140)
        val updated = state.install
        assertEquals("Downloading definitions", updated?.message)
        assertEquals(100, updated?.percent)
        assertEquals(false, updated?.indeterminate)

        handle.setIndeterminate(true)
        assertEquals(true, state.install?.indeterminate)

        handle.dismiss()
        assertNull(state.install)
    }

    @Test fun cancelClearsProgressAndReportsUserDismissal() {
        state = state.copy(installing = true)
        var reason: DismissReason? = null
        val handle = session.beginProgress("Spanish") { reason = it }
        val revisionBefore = state.revision

        session.cancel()

        assertEquals(DismissReason.USER, reason)
        assertNull(state.install)
        assertEquals(false, state.installing)
        assertEquals(revisionBefore + 1, state.revision)

        // A late callback from the cancelled install must not resurrect it.
        handle.setMessage("late")
        handle.setProgress(20)
        assertNull(state.install)
    }

    @Test fun errorShowsRetroRetryStateAndDismissClearsOnlyTheError() {
        state = state.copy(installing = true)
        val handle = session.beginProgress("Spanish") {}
        handle.setMessage("Downloading definitions")

        session.showError("No connection")

        assertNull(state.install)
        assertEquals(false, state.installing)
        assertEquals("No connection", state.installError)

        // Installer's onFinished calls refreshReadiness (clears installing);
        // the error window must stay visible until the user picks an action.
        state = state.copy(installing = false, revision = state.revision + 1)
        assertEquals("No connection", state.installError)

        session.dismissError()
        assertNull(state.installError)
    }

    @Test fun blankErrorReasonDoesNotOpenAnErrorWindow() {
        session.showError("   ")
        assertNull(state.installError)
    }

    @Test fun retryClearsErrorBeforeStartingFreshProgress() {
        session.showError("No connection")
        session.dismissError()
        val handle = session.beginProgress("Japanese") {}
        assertNull(state.installError)
        assertEquals("Japanese", state.install?.title)
        assertEquals(1, state.install?.id)
        handle.dismiss()
    }
}
