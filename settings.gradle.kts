import java.net.URI
import java.security.MessageDigest

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

// sherpa-onnx is published as an AAR on GitHub releases, not on Maven Central.
// It lives in a tiny local Maven repo and is fetched + verified on first build.
val sherpaVersion = "2.0.1"
val sherpaSha256 = "a8d09d1d32f3eb8520482c6d3d43fae674681c5b050385967c70a3c2c9bf0ee7"
val sherpaAar = file("third_party/maven/com/k2fsa/sherpa-onnx/$sherpaVersion/sherpa-onnx-$sherpaVersion.aar")

fun sha256(f: File): String = f.inputStream().use { input ->
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(1 shl 16)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        md.update(buf, 0, n)
    }
    md.digest().joinToString("") { "%02x".format(it) }
}

if (!sherpaAar.exists()) {
    sherpaAar.parentFile.mkdirs()
    val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
    logger.lifecycle("Downloading $url")
    val tmp = File(sherpaAar.path + ".part")
    URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
    val actual = sha256(tmp)
    if (actual != sherpaSha256) {
        tmp.delete()
        throw GradleException("sherpa-onnx AAR checksum mismatch: expected $sherpaSha256, got $actual")
    }
    tmp.renameTo(sherpaAar)
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven {
            name = "localThirdParty"
            url = uri("third_party/maven")
            content { includeGroup("com.k2fsa") }
        }
    }
}

rootProject.name = "Wisprflow"
include(":app", ":ime", ":core")
