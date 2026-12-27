package com.huabi.lens.ui

/**
 * One in-flight default-target install on the onboarding welcome step, driven
 * by [TargetPackInstaller]'s Compose host callbacks. Rendered as the retro
 * progress window in [OnboardingScreen] instead of the stock Material
 * OverlayProgress dialog.
 */
data class OnboardingInstallProgress(
    val id: Int,
    val title: String = "",
    val message: String = "",
    val percent: Int? = null,
    val indeterminate: Boolean = false,
)

/**
 * Bridges [TargetPackInstaller]'s [PickerProgressHandle] and error callback to
 * the [OnboardingUiState] snapshot that MainActivity pushes into Compose.
 * Mirrors LanguagePickerUiState.beginProgress: a progress handle is tied to
 * one install id, Cancel clears the overlay and signals the installer to stop
 * (its onDismiss cancels the job), and stale handles can no longer touch the
 * state. All calls happen on the main thread, like the installer's own
 * callbacks.
 */
class OnboardingInstallSession(
    private val read: () -> OnboardingUiState,
    private val write: (OnboardingUiState) -> Unit,
) {
    private var nextId = 1
    private var activeCancel: (() -> Unit)? = null

    /** Opens the progress overlay and returns the handle the installer drives. */
    fun beginProgress(
        title: String,
        onDismiss: (DismissReason) -> Unit,
    ): PickerProgressHandle {
        val id = nextId++
        fun cancelCurrent() {
            val current = read()
            if (current.install?.id != id) return
            activeCancel = null
            write(
                current.copy(
                    installing = false,
                    install = null,
                    revision = current.revision + 1,
                ),
            )
            onDismiss(DismissReason.USER)
        }
        activeCancel = { cancelCurrent() }
        write(
            read().copy(
                install = OnboardingInstallProgress(id = id, title = title),
                installError = null,
            ),
        )
        return object : PickerProgressHandle {
            private fun update(transform: (OnboardingInstallProgress) -> OnboardingInstallProgress) {
                val current = read()
                val progress = current.install
                if (progress != null && progress.id == id) {
                    write(current.copy(install = transform(progress)))
                }
            }

            override fun setMessage(message: String) = update { it.copy(message = message) }

            override fun setProgress(percent: Int) = update {
                it.copy(percent = percent.coerceIn(0, 100), indeterminate = false)
            }

            override fun setIndeterminate(indeterminate: Boolean) = update {
                it.copy(indeterminate = indeterminate)
            }

            override fun dismiss() {
                val current = read()
                if (current.install?.id == id) {
                    write(current.copy(install = null))
                }
            }
        }
    }

    /** Cancel button on the progress overlay: closes it and cancels the job. */
    fun cancel() {
        activeCancel?.invoke()
    }

    /** Installer error: close progress and show the retro error window. */
    fun showError(reason: String) {
        val current = read()
        write(
            current.copy(
                installing = false,
                install = null,
                installError = reason.ifBlank { null },
                revision = current.revision + 1,
            ),
        )
    }

    fun dismissError() {
        val current = read()
        if (current.installError != null) {
            write(current.copy(installError = null, revision = current.revision + 1))
        }
    }
}
