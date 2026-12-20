import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.work.DisableCachingByDefault
import java.awt.image.BufferedImage
import java.net.HttpURLConnection
import java.net.URI
import javax.imageio.ImageIO

plugins {
    // AGP 9 includes Kotlin support, so there is no separate Kotlin plugin here.
    alias(libs.plugins.android.application)
}

// ---------------------------------------------------------------------------
// Settings that come from gradle.properties (or -Pname=value on the command line)
// ---------------------------------------------------------------------------
fun prop(name: String): String? = providers.gradleProperty(name).orNull

val defaultUrl = prop("defaultUrl") ?: "https://example.com"
val appName = prop("appName") ?: "Web Wrapper"
// Which CPU architectures to bundle, e.g. "arm64-v8a" or "arm64-v8a,x86_64".
val abis = (prop("abis") ?: "arm64-v8a").split(",").map { it.trim() }

// Signing secrets come from environment variables first (CI), then gradle
// properties (~/.gradle/gradle.properties on your machine). They are never
// stored in this repository.
fun secret(name: String): String? =
    providers.environmentVariable(name).orNull ?: prop(name)

val signingStorePath = secret("SIGNING_KEYSTORE_PATH")
val signingStorePassword = secret("SIGNING_KEYSTORE_PASSWORD")
val signingKeyAlias = secret("SIGNING_KEY_ALIAS")
val signingKeyPassword = secret("SIGNING_KEY_PASSWORD")
val hasSigning = listOf(signingStorePath, signingStorePassword, signingKeyAlias, signingKeyPassword)
    .all { !it.isNullOrBlank() }

// ---------------------------------------------------------------------------
// Launcher icon that matches the website
// ---------------------------------------------------------------------------
// Android can't change an installed app's icon at runtime, so the icon is made at BUILD time.
// Order of preference:
//   1. app/site-icon.png, if you put one there (a square PNG, ideally 512x512)
//   2. the icon the website itself advertises (apple-touch-icon / <link rel="icon">)
//   3. a plain globe, if the site has no usable PNG/JPEG icon or can't be reached
// Skip the download with -PfetchIcon=false. The icon follows `defaultUrl`, not the site you
// switch to inside the app.
@DisableCachingByDefault(because = "Downloads from the network")
abstract class SiteIconTask : DefaultTask() {
    @get:Input abstract val siteUrl: Property<String>
    @get:Input abstract val fetch: Property<Boolean>
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val overrideIcon: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val res = outputDir.get().asFile
        res.deleteRecursively()

        var image: BufferedImage? = null
        var themeColor: String? = null
        if (overrideIcon.isPresent) {
            image = ImageIO.read(overrideIcon.get().asFile)
            logger.lifecycle("Site icon: using ${overrideIcon.get().asFile.name}")
        } else if (fetch.get()) {
            try {
                val html = download(URI(siteUrl.get()))?.toString(Charsets.UTF_8)
                if (html != null) {
                    themeColor = Regex("""<meta[^>]*name\s*=\s*["']theme-color["'][^>]*>""", RegexOption.IGNORE_CASE)
                        .find(html)?.value?.let { attr(it, "content") }
                    for (candidate in iconCandidates(html, URI(siteUrl.get()))) {
                        val bytes = download(candidate) ?: continue
                        val img = try { ImageIO.read(bytes.inputStream()) } catch (e: Exception) { null }
                        if (img != null && img.width >= 48 && img.height >= 48) {
                            image = img
                            logger.lifecycle("Site icon: using $candidate (${img.width}x${img.height})")
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                logger.warn("Site icon: could not fetch from ${siteUrl.get()} (${e.message})")
            }
        }

        File(res, "mipmap-anydpi").mkdirs()
        File(res, "drawable").mkdirs()
        File(res, "values").mkdirs()

        if (image == null) {
            logger.lifecycle("Site icon: no icon found, using the default globe")
            File(res, "drawable/ic_launcher_foreground.xml").writeText(
                """<?xml version="1.0" encoding="utf-8"?>
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:drawable="@drawable/ic_globe" />
</layer-list>
""")
            writeAdaptive(res, monochrome = true)
            writeBackground(res, "#1F3A5F")
            return
        }

        // Pick a background colour that blends with the icon: the icon's own corner colour if
        // it is opaque, otherwise the site's theme-color, otherwise white.
        val corner = image.getRGB(0, 0)
        val background = if ((corner ushr 24) == 0xFF) {
            String.format("#%06X", corner and 0xFFFFFF)
        } else if (themeColor != null && Regex("#[0-9a-fA-F]{6}").matches(themeColor)) {
            themeColor
        } else "#FFFFFF"

        File(res, "drawable-nodpi").mkdirs()
        ImageIO.write(image, "png", File(res, "drawable-nodpi/ic_site_icon.png"))
        // An adaptive icon is 108dp wide but only the middle ~66dp is always visible,
        // so inset the picture to keep it from being cropped.
        File(res, "drawable/ic_launcher_foreground.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<inset xmlns:android="http://schemas.android.com/apk/res/android"
    android:drawable="@drawable/ic_site_icon"
    android:inset="22%" />
""")
        writeAdaptive(res, monochrome = false)
        writeBackground(res, background)
    }

    private fun writeAdaptive(res: File, monochrome: Boolean) {
        File(res, "mipmap-anydpi/ic_launcher.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
""" + (if (monochrome) "    <monochrome android:drawable=\"@drawable/ic_globe\" />\n" else "") +
                "</adaptive-icon>\n")
    }

    private fun writeBackground(res: File, color: String) {
        File(res, "values/ic_launcher_colors.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">$color</color>
</resources>
""")
    }

    /** Icon URLs the page advertises, best first: apple-touch icons, then other icons, largest first. */
    private fun iconCandidates(html: String, base: URI): List<URI> {
        data class Icon(val uri: URI, val rank: Int, val size: Int)
        val icons = mutableListOf<Icon>()
        for (tag in Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).map { it.value }) {
            val rel = attr(tag, "rel")?.lowercase() ?: continue
            val href = attr(tag, "href") ?: continue
            val apple = rel.contains("apple-touch-icon")
            if (!apple && !rel.split(' ').contains("icon")) continue
            val size = Regex("""(\d+)x\d+""").find(attr(tag, "sizes") ?: "")?.groupValues?.get(1)?.toInt()
                ?: if (apple) 180 else 0
            try { icons.add(Icon(base.resolve(href.trim()), if (apple) 0 else 1, size)) } catch (e: Exception) { }
        }
        val sorted = icons.sortedWith(compareBy<Icon> { it.rank }.thenByDescending { it.size }).map { it.uri }
        // Well-known locations as a last resort.
        return (sorted + listOf(base.resolve("/apple-touch-icon.png"), base.resolve("/favicon.png"))).distinct()
    }

    private fun attr(tag: String, name: String): String? =
        Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE).find(tag)
            ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }

    /** Downloads up to 5 MB, following redirects. Returns null on any failure. */
    private fun download(uri: URI): ByteArray? {
        if (uri.scheme != "http" && uri.scheme != "https") return null
        return try {
            val conn = uri.toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) WebWrapperBuild")
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.use { it.readNBytes(5_000_000) }
        } catch (e: Exception) { null }
    }
}

val siteIconTask = tasks.register<SiteIconTask>("generateSiteIcon") {
    siteUrl.set(defaultUrl)
    fetch.set((prop("fetchIcon") ?: "true").toBoolean())
    val manual = layout.projectDirectory.file("site-icon.png")
    if (manual.asFile.exists()) overrideIcon.set(manual)
    outputDir.set(layout.buildDirectory.dir("generated/siteIcon/res"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(siteIconTask, SiteIconTask::outputDir)
    }
}

android {
    namespace = "com.mchong.webwrapper"
    // GeckoView 162 requires compiling against API 37.2 or newer. compileSdk only decides
    // which APIs the code may use; targetSdk (below) decides how the app behaves at runtime.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The static shortcut in res/xml/shortcuts.xml hard-codes this id.
        // If you change it here, change it there too.
        applicationId = "com.mchong.webwrapper"
        minSdk = 26
        targetSdk = 37
        versionCode = prop("versionCode")?.toInt() ?: 1
        versionName = prop("versionName") ?: "0.1.0"

        // Becomes BuildConfig.DEFAULT_URL in Kotlin. Escape quotes so the value stays valid Java.
        buildConfigField("String", "DEFAULT_URL", "\"${defaultUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        // Becomes @string/app_name (the launcher label).
        resValue("string", "app_name", appName)

        ndk { abiFilters += abis }
    }

    buildFeatures {
        buildConfig = true
        resValues = true // needed for the generated app_name string
    }

    signingConfigs {
        // Only created when all four secrets are present, so debug builds
        // (and local release builds) work without them.
        if (hasSigning) {
            create("release") {
                storeFile = file(signingStorePath!!)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // GeckoView ships its own optimized code; shrinking gains little and adds risk.
            isMinifyEnabled = false
            // null (= unsigned APK) when no signing secrets are configured.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    packaging {
        jniLibs {
            // Store native libraries compressed inside the APK. GeckoView's libxul.so is
            // ~150 MB, so this makes the APK to download much smaller.
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.geckoview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.material)
}
