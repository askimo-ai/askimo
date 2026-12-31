/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.util

import java.nio.file.Path
import java.nio.file.Paths

/**
 * Static facade over [AskimoHomeBase] — all shared, desktop, and CLI code calls this object.
 *
 * An [AskimoHomeBase] implementation must be registered once at startup via [register]
 * before any path methods are used:
 *
 *   // desktop-personal (via Koin bridge in Main.kt):
 *   AskimoHome.register(get<AskimoHomeBase>())
 *
 *   // CLI:
 *   AskimoHome.register(PersonalAskimoHome)
 *
 * For tests: use [withTestBase] to redirect paths to a temp directory without
 * touching the registered impl or other threads.
 */
object AskimoHome {

    @Volatile
    private var impl: AskimoHomeBase? = null

    // Thread-local override for testing — does not affect other threads or the registered impl
    private val testBaseOverride = ThreadLocal<AskimoHomeBase?>()

    /**
     * Registers the [AskimoHomeBase] implementation for this edition.
     * Must be called once at startup before any path methods are used.
     */
    fun register(home: AskimoHomeBase) {
        impl = home
    }

    /**
     * Single point of truth - checks test override first, then registered impl.
     * All path methods delegate to this.
     */
    private fun get(): AskimoHomeBase = testBaseOverride.get()
        ?: impl
        ?: error("AskimoHome not registered. Call AskimoHome.register() at startup.")

    // ── Path resolution ──────────────────────────────────────────────────────

    /**
     * Returns the data home directory (e.g. ~/.askimo/personal, or ~/.askimo/pro/{account}
     * in the Pro edition, where it is only available after login).
     * All app data paths resolve under this directory.
     */
    fun base(): Path = get().base()

    /**
     * Returns the edition profile directory (e.g. ~/.askimo/personal, ~/.askimo/pro), which is
     * available before login. Use it only for device-level settings; account data belongs under [base].
     */
    fun profileBase(): Path = get().profileBase()

    fun recipesDir(): Path = base().resolve("recipes")
    fun plansDir(): Path = base().resolve("plans")

    /**
     * Read-only cache of TEAM-scoped plans pulled from the server's sync feed.
     * Never written to by the user — only by [io.askimo.core.plan.repository.PlanDefRepository]'s
     * sync-pull entry points. Mirrors how built-in plans live outside [plansDir].
     */
    fun teamPlansDir(): Path = base().resolve("team-plans")
    fun skillsDir(): Path = base().resolve("skills")
    fun skillsWorkspaceDir(): Path = base().resolve("skills-workspace")
    fun projectsDir(): Path = base().resolve("projects")
    fun attachmentsDir(): Path = base().resolve("attachments")
    fun logsDir(): Path = base().resolve("logs")
    fun encryptionKeyFile(): Path = base().resolve(".key")

    /**
     * Directory for downloaded ML model weights (e.g. whisper.cpp `ggml-*.bin` files used by
     * `VoiceProvider.LOCAL_WHISPER_FFM`). Lives under the profile home so a multi-GB download
     * survives app updates/reinstalls and isn't duplicated inside the (immutable,
     * update-replaced) app bundle.
     */
    fun modelsDir(): Path = base().resolve("models")
    fun whisperModelsDir(): Path = modelsDir().resolve("whisper")

    /**
     * Directory for the downloaded `llama-server` binary (+ its `ggml`/backend shared libraries),
     * used by the built-in local LLM provider. The binary is downloaded on demand (not bundled)
     * because it is large and platform/GPU-variant specific — see
     * `io.askimo.core.providers.llama.LlamaServerDownloader`. Lives under the profile home so it
     * survives app updates/reinstalls.
     */
    fun llamaBinDir(): Path = base().resolve("bin").resolve("llama")

    /**
     * Directory for downloaded `.gguf` model weights used by the built-in local LLM provider.
     * See `io.askimo.core.providers.llama.LlamaModelDownloader`.
     */
    fun llamaModelsDir(): Path = modelsDir().resolve("llama")

    /**
     * Directory for downloaded MLX models (one sub-directory per Hugging Face repo) used by the
     * built-in local LLM provider on Apple Silicon. See `io.askimo.core.providers.mlx.MlxModelDownloader`.
     */
    fun mlxModelsDir(): Path = modelsDir().resolve("mlx")

    fun userHome(): Path = Paths.get(System.getProperty("user.home")).toAbsolutePath().normalize()

    fun expandTilde(raw: String): Path = get().expandTilde(raw)

    // ── Test support ─────────────────────────────────────────────────────────

    /**
     * Temporarily overrides the base directory for the current thread.
     * Returns a [TestBaseScope] that restores the original base when closed.
     *
     * Usage:
     * ```
     * AskimoHome.withTestBase(tempDir).use {
     *     // AskimoHome.base() resolves under tempDir/personal/ on this thread
     * }
     * ```
     */
    fun withTestBase(testBase: Path, profileName: String = "personal"): TestBaseScope {
        val normalizedBase = testBase.toAbsolutePath().normalize()
        val testImpl = object : AskimoHomeBase {
            override val profileDirName = profileName
            override fun rootBase() = normalizedBase
        }
        return withTestBase(testImpl)
    }

    /** Like [withTestBase] but with a custom [home], e.g. one whose `base()` needs a signed-in account. */
    fun withTestBase(home: AskimoHomeBase): TestBaseScope {
        testBaseOverride.set(home)
        return TestBaseScope()
    }

    class TestBaseScope : AutoCloseable {
        override fun close() {
            testBaseOverride.remove()
        }
    }
}
