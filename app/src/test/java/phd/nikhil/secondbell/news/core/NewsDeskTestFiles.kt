package phd.nikhil.secondbell.news.core

import phd.nikhil.secondbell.news.NewsDesk
import java.io.File

/** Gradle runs unit tests from the app module, so the bundled assets and the shared spec are a short path away. */
internal fun bundledAsset(path: String): ByteArray = File("src/main/assets", path).readBytes()

internal fun specFile(path: String): ByteArray = File("../spec/desks", path).readBytes()

/** The news desk exactly as the app builds it, from the files it bundles. */
internal val bundledNewsDesk: NewsDesk by lazy { createNewsDesk(::bundledAsset) }
