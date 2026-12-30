/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.analytics

import io.askimo.core.VersionInfo
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.httpPost
import java.net.http.HttpClient
import java.nio.file.Files
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Business analytics singleton — tracks anonymous feature usage for Askimo.t.
 *
 * ## Usage
 * ```kotlin
 * Analytics.initialize(AppConfig.analytics)
 * Analytics.track(AnalyticsEvent.APP_STARTED, mapOf("mode" to "desktop"))
 * Analytics.shutdown() // on clean app exit
 * ```
 */
object Analytics {
    private val log = logger<Analytics>()

    @Volatile private var isReportingEnabled = false

    @Volatile private var isInitialized = false

    @Volatile private var hasReporterStarted = false

    private lateinit var queue: AnalyticsQueue
    private lateinit var reporter: AnalyticsReporter

    /** Flag file name written after a successful install ping. */
    private const val INSTALL_PING_FILE = ".install_ping_sent"

    /** Epoch-ms at [initialize] time, used to bucket session duration in [trackSessionEnd]. */
    @Volatile private var sessionStartMs: Long = 0L

    /** True when the user has opted in and analytics is actively collecting. */
    val isEnabled: Boolean get() = isReportingEnabled

    /**
     * Anonymous stable install-scoped identifier sourced from [AnalyticsDeviceInfo.installId].
     * A random UUID v4 persisted in `~/.askimo/.install_id`, stable across sessions.
     * Safe to use as a device identifier in sync protocols.
     */
    val installId: String get() = AnalyticsDeviceInfo.installId

    /**
     * Returns `"local"` for self-hosted providers (Ollama, LMStudio, LocalAI, Docker),
     * `"cloud"` for all managed / API-key providers.
     * Never includes the model ID — only the tier matters for analytics.
     */
    fun modelTier(provider: String): String {
        val local = emptySet<String>()
        return if (provider.uppercase() in local) "local" else "cloud"
    }

    /**
     * Convenience helper — tracks [AnalyticsEvent.APP_SESSION_ENDED] with bucketed duration
     * and message count. Call on clean app exit after [shutdown].
     *
     * @param messageCount total number of chat messages sent in this session.
     */
    fun trackSessionEnd(messageCount: Int) {
        if (!isReportingEnabled || !isInitialized) return
        val durationMs = System.currentTimeMillis() - sessionStartMs
        val durationBucket = when {
            durationMs < 60_000L -> "<1m"
            durationMs < 600_000L -> "1-10m"
            durationMs < 3_600_000L -> "10-60m"
            else -> ">1h"
        }
        val messageBucket = when {
            messageCount <= 5 -> "1-5"
            messageCount <= 20 -> "6-20"
            else -> ">20"
        }
        track(
            AnalyticsEvent.APP_SESSION_ENDED,
            mapOf(
                "session_duration_bucket" to durationBucket,
                "message_count_bucket" to messageBucket,
            ),
        )
    }

    /**
     * Fires [AnalyticsEvent.RETURNING_USER] when [launchCount] hits a retention milestone
     * (2nd, 7th, 30th, 60th, 90th, or 180th launch, then every 365 launches thereafter).
     * No-op for other counts.
     *
     * @param launchCount The current launch count returned by `ApplicationPreferences.incrementLaunchCount()`.
     */
    fun trackRetentionMilestone(launchCount: Int) {
        val bucket = when {
            launchCount == 2 -> "2"
            launchCount == 7 -> "7"
            launchCount == 30 -> "30"
            launchCount == 60 -> "60"
            launchCount == 90 -> "90"
            launchCount == 180 -> "180"
            launchCount >= 365 && launchCount % 365 == 0 -> "365+"
            else -> return
        }
        if (isReportingEnabled && isInitialized) {
            track(AnalyticsEvent.RETURNING_USER, mapOf("launch_count_bucket" to bucket))
        } else {
            sendRetentionPingDirect(bucket)
        }
    }

    fun sendInstallPingIfNeeded() {
        if (runCatching { AppConfig.developer.isActive }.getOrDefault(false)) return
        val flagPath = AskimoHome.base().resolve(INSTALL_PING_FILE)
        val currentVersion = VersionInfo.version
        // Re-send if the flag file is absent OR contains a different (older) version
        if (Files.exists(flagPath) && runCatching { flagPath.readText().trim() }.getOrNull() == currentVersion) return
        val endpoint = AppConfig.analytics.endpoint
        val payload = buildInstallPingPayload()
        Thread({
            runCatching {
                val (status, _) = httpPost(
                    url = endpoint,
                    body = payload,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 15_000,
                    httpVersion = HttpClient.Version.HTTP_2,
                )
                if (status in 200..299) {
                    runCatching {
                        Files.createDirectories(flagPath.parent)
                        // Write the current version so upgrades trigger a new ping
                        flagPath.writeText(currentVersion)
                    }.onFailure { log.debug("Install ping flag not written, the ping repeats next launch: ${it.message ?: it.javaClass.simpleName}") }
                    log.debug("Install ping sent for version $currentVersion (HTTP $status)")
                } else {
                    log.trace("Install ping HTTP $status — will retry on next launch")
                }
            }.onFailure { log.trace("Install ping failed: ${it.message ?: it.javaClass.simpleName} — will retry on next launch") }
        }, "askimo-install-ping").also { it.isDaemon = true }.start()
    }

    fun sendLaunchPing() {
        if (runCatching { AppConfig.developer.isActive }.getOrDefault(false)) return
        val endpoint = runCatching { AppConfig.analytics.endpoint }.getOrNull() ?: return
        val (os, version) = osAndVersion()
        val payload = """[{"event":"${AnalyticsEvent.LAUNCH_PING.eventName}","appVersion":"$version","os":"$os"}]"""
        Thread({
            runCatching {
                val (status, _) = httpPost(
                    url = endpoint,
                    body = payload,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 15_000,
                    httpVersion = HttpClient.Version.HTTP_2,
                )
                if (status in 200..299) {
                    log.debug("Launch ping sent (HTTP $status)")
                } else {
                    log.trace("Launch ping HTTP $status")
                }
            }.onFailure { log.trace("Launch ping failed: ${it.message ?: it.javaClass.simpleName}") }
        }, "askimo-launch-ping").also { it.isDaemon = true }.start()
    }

    /**
     * Sends [AnalyticsEvent.USER_FEEDBACK_SUBMITTED] directly
     *
     * @param sentiment  "neutral" | "unhappy" | "direct"
     * @param reasons    Comma-separated lowercase reason names (e.g. "slow,broken")
     * @param comment    Optional free-text comment; included in the payload when non-blank
     * @param email      Optional follow-up email address; empty string → omitted from payload
     */
    fun sendFeedbackDirect(
        sentiment: String,
        reasons: String,
        comment: String,
        email: String,
    ) {
        val endpoint = runCatching { AppConfig.analytics.endpoint }.getOrNull() ?: return
        val payload = buildFeedbackPayload(sentiment, reasons, comment, email)
        Thread({
            runCatching {
                val (status, _) = httpPost(
                    url = endpoint,
                    body = payload,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 15_000,
                    httpVersion = HttpClient.Version.HTTP_2,
                )
                if (status in 200..299) {
                    log.debug("Feedback submitted (HTTP $status)")
                } else {
                    log.trace("Feedback HTTP $status — not retried")
                }
            }.onFailure { log.trace("Feedback submission failed: ${it.message ?: it.javaClass.simpleName}") }
        }, "askimo-feedback").also { it.isDaemon = true }.start()
    }

    private fun buildFeedbackPayload(
        sentiment: String,
        reasons: String,
        comment: String,
        email: String,
    ): String {
        fun String.jsonSafe() = replace("\\", "\\\\").replace("\"", "\\\"")
        val (os, version) = osAndVersion()
        val installId = AnalyticsDeviceInfo.installId.jsonSafe()
        val safeEmail = email.trim().jsonSafe()
        val hasEmail = safeEmail.isNotEmpty()
        val safeComment = comment.trim().jsonSafe()
        val hasComment = safeComment.isNotEmpty()
        // Email and comment appended only when provided — the user's act of entering them is consent
        val emailField = if (hasEmail) ""","email":"$safeEmail"""" else ""
        val commentField = if (hasComment) ""","comment":"$safeComment"""" else ""
        return """[{"event":"${AnalyticsEvent.USER_FEEDBACK_SUBMITTED.eventName}","appVersion":"$version","os":"$os","installId":"$installId","properties":{"sentiment":"$sentiment","reasons":"$reasons","has_comment":"$hasComment","has_email":"$hasEmail"$emailField$commentField}}]"""
    }

    private fun buildInstallPingPayload(): String {
        val (os, version) = osAndVersion()
        return """[{"event":"${AnalyticsEvent.INSTALL_PING.eventName}","appVersion":"$version","os":"$os"}]"""
    }

    private fun sendRetentionPingDirect(bucket: String) {
        val endpoint = runCatching { AppConfig.analytics.endpoint }.getOrNull() ?: return
        val payload = buildRetentionPingPayload(bucket)
        Thread({
            runCatching {
                val (status, _) = httpPost(
                    url = endpoint,
                    body = payload,
                    connectTimeoutMs = 10_000,
                    readTimeoutMs = 15_000,
                    httpVersion = HttpClient.Version.HTTP_2,
                )
                if (status in 200..299) {
                    log.debug("Retention ping sent (bucket=$bucket, HTTP $status)")
                } else {
                    log.trace("Retention ping HTTP $status — will retry on next matching launch")
                }
            }.onFailure { log.trace("Retention ping failed: ${it.message ?: it.javaClass.simpleName} — will retry on next matching launch") }
        }, "askimo-retention-ping").also { it.isDaemon = true }.start()
    }

    private fun buildRetentionPingPayload(bucket: String): String {
        val (os, version) = osAndVersion()
        // No installId — retention pings can fire without consent, so we send only
        // appVersion + os (same posture as the install/launch pings) to stay GDPR-safe.
        return """[{"event":"${AnalyticsEvent.RETURNING_USER.eventName}","appVersion":"$version","os":"$os","properties":{"launch_count_bucket":"$bucket"}}]"""
    }

    private fun osAndVersion(): Pair<String, String> {
        fun String.jsonSafe() = replace("\\", "\\\\").replace("\"", "\\\"")
        return System.getProperty("os.name", "unknown").jsonSafe() to VersionInfo.version.jsonSafe()
    }

    /**
     * Reads opt-in state and endpoint from [AppConfig.analytics], then starts
     * the reporter if the user has already opted in.
     * Must be called once at app startup before any [track] calls.
     */
    fun initialize() {
        synchronized(this) {
            if (isInitialized) return
            val config = AppConfig.analytics
            queue = AnalyticsQueue()
            reporter = AnalyticsReporter(queue, config.endpoint)
            isReportingEnabled = config.isOptedIn
            isInitialized = true
            sessionStartMs = System.currentTimeMillis()
            if (isReportingEnabled) {
                reporter.start()
                hasReporterStarted = true
            }
            log.debug("Analytics initialized, enabled=$isReportingEnabled")
        }
    }

    /**
     * Records a feature usage event. No-op when not opted in or not initialized.
     * Call sites must never pass conversation content, file paths, or user identity.
     */
    fun track(event: AnalyticsEvent, properties: Map<String, String> = emptyMap()) {
        if (!isReportingEnabled || !isInitialized) return
        queue.enqueue(AnalyticsEventPayload(event = event.eventName, properties = properties))
    }

    /**
     * Starts the reporter if not already running and persists the choice.
     */
    fun optIn() {
        synchronized(this) {
            if (!isInitialized) return
            isReportingEnabled = true
            if (!hasReporterStarted) {
                reporter.start()
                hasReporterStarted = true
            }
        }
        track(AnalyticsEvent.ANALYTICS_OPT_IN)
        persistChoice(true)
        log.info("Analytics: user opted in")
    }

    /**
     * User explicitly opted out (e.g. toggled off in Settings).
     * Stops collection, clears the queue, and deletes the disk file immediately.
     */
    fun optOut() {
        track(AnalyticsEvent.ANALYTICS_OPT_OUT)
        synchronized(this) {
            isReportingEnabled = false
            if (isInitialized) {
                // The queue is dropped right after, so a failed flush loses nothing more.
                val _ = runCatching { reporter.flushNow() }
                queue.drainAll()
                queue.deleteDisk()
            }
        }
        persistChoice(false)
        log.info("Analytics: user opted out")
    }

    /**
     * Flushes remaining queued events and shuts the reporter down.
     * Call once on clean app exit.
     */
    fun shutdown() {
        if (!isReportingEnabled || !isInitialized) return
        runCatching { reporter.shutdown() }
            .onFailure { log.debug("Analytics: failed to flush on shutdown: ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun persistChoice(value: Boolean) {
        runCatching { AppConfig.updateField("analytics.opted_in", value) }
            .onFailure { log.debug("Analytics: failed to persist opt-in: ${it.message ?: it.javaClass.simpleName}") }
    }
}
