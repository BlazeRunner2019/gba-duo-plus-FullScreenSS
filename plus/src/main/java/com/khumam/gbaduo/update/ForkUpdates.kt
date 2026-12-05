package com.khumam.gbaduo.update

import com.khumam.gbaduo.BuildConfig
import com.khumam.gbaduo.library.artwork.Http
import java.io.IOException

/**
 * The fork's own update channel. The "Full-screen SS release" workflow builds with
 * -PupdateRepo=<owner/repo> and -PupdateBuild=<run number> and tags each release ss-full-<run number>,
 * so a build knows where newer builds are published and which number it is.
 * Builds made any other way have no channel, and Settings > About shows no update button.
 */
object ForkUpdates {

    val enabled: Boolean get() = BuildConfig.UPDATE_REPO.isNotBlank() && BuildConfig.UPDATE_BUILD > 0

    fun latestUrl(repo: String = BuildConfig.UPDATE_REPO) = "https://api.github.com/repos/$repo/releases/latest"

    /** The build number at the end of a release tag such as ss-full-12, or null. */
    fun buildOf(tag: String): Int? = TRAILING_NUMBER.find(tag.trim())?.value?.toIntOrNull()

    /**
     * Looks up the latest release. A newer one comes back with its version set to its build number.
     * Blocking; call off the main thread.
     */
    fun check(http: Http, installed: Int = BuildConfig.UPDATE_BUILD, url: String = latestUrl()): UpdateCheck {
        val response = try {
            http.get(url, mapOf("Accept" to "application/vnd.github+json"))
        } catch (e: IOException) {
            return UpdateCheck.Failed(e.message)
        }
        if (response.code != 200) return UpdateCheck.Failed("HTTP ${response.code}")
        val release = AppRelease.parse(response.body.toString(Charsets.UTF_8)) ?: return UpdateCheck.UpToDate
        val build = buildOf(release.version) ?: return UpdateCheck.UpToDate
        return if (build > installed) UpdateCheck.Available(release.copy(version = build.toString())) else UpdateCheck.UpToDate
    }

    private val TRAILING_NUMBER = Regex("""\d+$""")
}
