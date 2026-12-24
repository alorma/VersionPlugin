import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Action
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import java.util.Properties

class VersionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val extension = target.extensions.create("appVersion", VersionExtension::class.java, target)

        // To generate the accessors of a precompiled convention plugin, Gradle applies this plugin to a temporary
        // project without version.properties, and never evaluates it. Failing after evaluation, instead of here,
        // lets that work while real builds still report the missing file.
        if (!extension.hasVersionFile) {
            target.afterEvaluate { extension.versionName }
        }

        target.tasks.register("version", DefaultTask::class.java, Action { task ->
            task.group = "help"
            task.description = "Displays the current version information"

            val versionName = extension.versionName
            // Resolved outside doLast: capturing the project there breaks the configuration cache
            val versionCode = target.provider {
                if (target.pluginManager.hasPlugin("com.android.application")) extension.versionCode else null
            }
            val major = extension.major
            val minor = extension.minor
            val patch = extension.patch
            val snapshot = extension.snapshot

            task.doLast {
                println("====================================")
                println("  Version Information")
                println("====================================")
                println("Version Name: $versionName")
                versionCode.orNull?.let { println("Version Code: $it") }
                println()
                println("Components:")
                println("  Major:    $major")
                println("  Minor:    $minor")
                println("  Patch:    $patch")
                println("  Snapshot: $snapshot")
                println("====================================")
            }
        })

        target.tasks.register("printVersionName", DefaultTask::class.java, Action { task ->
            task.group = "help"
            task.description = "Prints the version name (for CI/CD)"

            val versionName = extension.versionName

            task.doLast {
                println(versionName)
            }
        })

        target.plugins.withId("com.android.application") {
            target.tasks.register("printVersionCode", DefaultTask::class.java, Action { task ->
                task.group = "help"
                task.description = "Prints the version code (for CI/CD)"

                val versionCode = target.provider { extension.versionCode }

                task.doLast {
                    println(versionCode.get())
                }
            })

            val android = target.extensions.getByType(ApplicationExtension::class.java)
            if (extension.hasVersionFile) {
                android.defaultConfig {
                    versionName = extension.versionName
                }
            }
            // formFactor is set in the user's appVersion { } block, which runs after this plugin is applied,
            // so the code is wired lazily through the variant API
            val versionCode = target.provider { extension.versionCode }
            target.extensions.getByType(ApplicationAndroidComponentsExtension::class.java).onVariants { variant ->
                variant.outputs.forEach { output -> output.versionCode.set(versionCode) }
            }
        }

        // "java" covers every JVM module (Kotlin/JVM, java-library, application...). "java-base" would not do:
        // AGP applies it to Android applications too, whose project.version must stay untouched.
        listOf("com.android.library", "org.jetbrains.kotlin.multiplatform", "java").forEach { pluginId ->
            target.plugins.withId(pluginId) {
                if (extension.hasVersionFile) {
                    target.version = extension.versionName
                }
            }
        }
    }
}

open class VersionExtension(project: Project) {
    private val versionFile = project.rootProject.file("version.properties")

    // Read lazily, so that the plugin can be applied without the file (see VersionPlugin.apply)
    private val versionProperties by lazy {
        check(versionFile.exists()) { "version.properties file not found at ${versionFile.absolutePath}" }
        Properties().apply { versionFile.inputStream().use(::load) }
    }

    internal val hasVersionFile: Boolean = versionFile.exists()

    val major: Int by lazy { versionProperties.getProperty("major").toInt() }
    val minor: Int by lazy { versionProperties.getProperty("minor").toInt() }
    val patch: Int by lazy { versionProperties.getProperty("patch").toInt() }
    val snapshot: Boolean by lazy { versionProperties.getProperty("snapshot").toBoolean() }

    val versionName: String by lazy {
        buildString {
            append("$major.$minor.$patch")
            if (snapshot) append("-SNAPSHOT")
        }
    }

    /**
     * Form factor of this module. Added to the `versionCode` so that modules sharing one Google Play
     * listing (phone, watch, ...) get distinct codes. Only applies to Android application modules.
     */
    var formFactor: FormFactor = FormFactor.PHONE

    val versionCode: Int
        get() = baseVersionCode + formFactor.offset

    private val baseVersionCode: Int by lazy {
        val majorPart = major.toString().padStart(3, '0')
        val minorPart = minor.toString().padStart(3, '0')
        val patchPart = patch.toString().padStart(3, '0')
        val snapshotPart = if (snapshot) "0" else "1"
        "$majorPart$minorPart$patchPart$snapshotPart".toInt()
    }
}

/**
 * Offsets are multiples of 2 so that release (`+1`) and snapshot (`+0`) codes of different form
 * factors never collide, and the maximum (8 + 1) stays within the patch's last digit.
 */
enum class FormFactor(val offset: Int) {
    PHONE(0),
    WEAR(2),
    TV(4),
    AUTOMOTIVE(6),
}
