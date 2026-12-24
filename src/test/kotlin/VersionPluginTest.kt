import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class VersionPluginTest {

    @TempDir
    lateinit var projectDir: File

    private fun writeVersionProperties(
        major: Int = 1,
        minor: Int = 2,
        patch: Int = 3,
        snapshot: Boolean = false,
    ) {
        projectDir.resolve("version.properties").writeText(
            """
            major=$major
            minor=$minor
            patch=$patch
            snapshot=$snapshot
            """.trimIndent()
        )
    }

    private fun writeBuildScript() {
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    mavenLocal()
                    gradlePluginPortal()
                }
            }
            rootProject.name = "test-project"
            """.trimIndent()
        )
        projectDir.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("io.github.alorma.version")
            }
            """.trimIndent()
        )
    }

    private fun runner(vararg tasks: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(projectDir)
            .withArguments(*tasks, "--stacktrace")
            .withPluginClasspath()

    // --- version name ---

    @Test
    fun `printVersionName outputs release version name`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeBuildScript()

        val result = runner("printVersionName").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":printVersionName")?.outcome)
        assertTrue(result.output.contains("1.2.3"), "Expected '1.2.3' in output:\n${result.output}")
    }

    @Test
    fun `printVersionName outputs snapshot version name`() {
        writeVersionProperties(major = 0, minor = 1, patch = 0, snapshot = true)
        writeBuildScript()

        val result = runner("printVersionName").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":printVersionName")?.outcome)
        assertTrue(result.output.contains("0.1.0-SNAPSHOT"), "Expected '0.1.0-SNAPSHOT' in output:\n${result.output}")
    }

    // --- version code ---

    @Test
    fun `printVersionCode is not available for non android application projects`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeBuildScript()

        val result = runner("printVersionCode").buildAndFail()

        assertTrue(
            result.output.contains("printVersionCode"),
            "Expected task-not-found error for 'printVersionCode':\n${result.output}"
        )
    }

    // --- version task ---

    @Test
    fun `version task prints all components`() {
        writeVersionProperties(major = 2, minor = 0, patch = 5, snapshot = false)
        writeBuildScript()

        val result = runner("version").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":version")?.outcome)
        with(result.output) {
            assertTrue(contains("Version Information"))
            assertTrue(contains("2.0.5"))
            assertTrue(contains("Major:"))
            assertTrue(contains("Minor:"))
            assertTrue(contains("Patch:"))
            assertTrue(contains("Snapshot:"))
            assertFalse(contains("Version Code:"), "Version Code should not appear in non-Android-app projects")
        }
    }

    // --- form factor (android application) ---

    private fun writeAndroidAppBuildScript(formFactor: String? = null) {
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    mavenLocal()
                    google()
                    gradlePluginPortal()
                    mavenCentral()
                }
            }
            rootProject.name = "test-android-project"
            """.trimIndent()
        )
        val formFactorBlock = formFactor?.let { "appVersion { formFactor = FormFactor.$it }" } ?: ""
        projectDir.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("com.android.application")
                id("io.github.alorma.version")
            }
            android {
                namespace = "com.example.test"
                compileSdk = 34
            }
            $formFactorBlock
            val agpCode = objects.property(Int::class.java)
            androidComponents.onVariants { variant -> agpCode.set(variant.outputs.single().versionCode) }
            tasks.register("printDefaultConfigVersionCode") {
                doLast { println("agpVersionCode=${'$'}{agpCode.get()}") }
            }
            """.trimIndent()
        )
    }

    private fun printedVersionCode(): String =
        runner("printVersionCode", "-q").build().output.trim()

    @Test
    fun `versionCode is unchanged when no form factor is configured`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript()

        assertEquals("10020031", printedVersionCode())
    }

    @Test
    fun `wear form factor adds offset to release and snapshot version codes`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript(formFactor = "WEAR")
        assertEquals("10020033", printedVersionCode())

        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = true)
        assertEquals("10020032", printedVersionCode())
    }

    @Test
    fun `android defaultConfig uses the version code with form factor offset`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript(formFactor = "WEAR")

        val result = runner("printDefaultConfigVersionCode").build()

        assertTrue(result.output.contains("agpVersionCode=10020033"), result.output)
    }

    @Test
    fun `version task includes form factor offset in version code`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript(formFactor = "TV")

        val result = runner("version").build()

        assertTrue(result.output.contains("Version Code: 10020035"), result.output)
    }

    @Test
    fun `printVersionCode reuses configuration cache`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript(formFactor = "WEAR")

        runner("printVersionCode", "--configuration-cache").build()
        val second = runner("printVersionCode", "--configuration-cache").build()

        assertTrue(second.output.contains("Reusing configuration cache"), second.output)
        assertTrue(second.output.contains("10020033"), second.output)
    }

    @Test
    fun `form factor offsets are even and fit in the last digit`() {
        assertEquals(0, FormFactor.PHONE.offset)
        assertTrue(FormFactor.entries.all { it.offset in 0..8 && it.offset % 2 == 0 })
        assertEquals(FormFactor.entries.size, FormFactor.entries.map { it.offset }.distinct().size)
    }

    // --- kotlin multiplatform ---

    private fun writeKmpBuildScript() {
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    mavenLocal()
                    gradlePluginPortal()
                    mavenCentral()
                }
            }
            dependencyResolutionManagement {
                repositories {
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            rootProject.name = "test-kmp-project"
            """.trimIndent()
        )
        projectDir.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "2.4.10"
                id("io.github.alorma.version")
            }
            kotlin {
                jvm()
            }
            tasks.register("printProjectVersion") {
                doLast {
                    println("projectVersion=${'$'}{project.version}")
                }
            }
            """.trimIndent()
        )
    }

    @Test
    fun `version task prints all components for kotlin multiplatform project`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeKmpBuildScript()

        val result = runner("version").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":version")?.outcome)
        with(result.output) {
            assertTrue(contains("Version Information"), "Expected 'Version Information' in output:\n$this")
            assertTrue(contains("1.2.3"), "Expected '1.2.3' in output:\n$this")
            assertTrue(contains("Major:"), "Expected 'Major:' in output:\n$this")
            assertTrue(contains("Minor:"), "Expected 'Minor:' in output:\n$this")
            assertTrue(contains("Patch:"), "Expected 'Patch:' in output:\n$this")
            assertTrue(contains("Snapshot:"), "Expected 'Snapshot:' in output:\n$this")
            assertFalse(contains("Version Code:"), "Version Code should not appear in KMP projects")
        }
    }

    @Test
    fun `plugin sets project version for kotlin multiplatform project`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeKmpBuildScript()

        val result = runner("printProjectVersion").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":printProjectVersion")?.outcome)
        assertTrue(
            result.output.contains("projectVersion=1.2.3"),
            "Expected 'projectVersion=1.2.3' in output:\n${result.output}"
        )
    }

    @Test
    fun `plugin sets snapshot project version for kotlin multiplatform project`() {
        writeVersionProperties(major = 0, minor = 3, patch = 1, snapshot = true)
        writeKmpBuildScript()

        val result = runner("printProjectVersion").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":printProjectVersion")?.outcome)
        assertTrue(
            result.output.contains("projectVersion=0.3.1-SNAPSHOT"),
            "Expected 'projectVersion=0.3.1-SNAPSHOT' in output:\n${result.output}"
        )
    }

    // --- jvm ---

    private fun writeJvmBuildScript(vararg plugins: String) {
        writeKmpBuildScript()
        projectDir.resolve("build.gradle.kts").writeText(
            """
            plugins {
                ${plugins.joinToString("\n                ")}
            }
            val projectVersion = provider { project.version.toString() }
            tasks.register("printProjectVersion") {
                doLast { println("projectVersion=${'$'}{projectVersion.get()}") }
            }
            """.trimIndent()
        )
    }

    private val versionPlugin = """id("io.github.alorma.version")"""

    @Test
    fun `plugin sets project version for kotlin jvm project`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeJvmBuildScript("""id("org.jetbrains.kotlin.jvm") version "2.4.10"""", versionPlugin)

        val result = runner("printProjectVersion").build()

        assertTrue(result.output.contains("projectVersion=1.2.3"), result.output)
    }

    @Test
    fun `plugin sets project version for java library applied after it`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = true)
        writeJvmBuildScript(versionPlugin, "`java-library`")

        val result = runner("printProjectVersion").build()

        assertTrue(result.output.contains("projectVersion=1.2.3-SNAPSHOT"), result.output)
    }

    @Test
    fun `plugin does not set project version for android application`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript()
        projectDir.resolve("build.gradle.kts").appendText(
            """

            val projectVersion = provider { project.version.toString() }
            tasks.register("printProjectVersion") {
                doLast { println("projectVersion=${'$'}{projectVersion.get()}") }
            }
            """.trimIndent()
        )

        val result = runner("printProjectVersion").build()

        assertTrue(result.output.contains("projectVersion=unspecified"), result.output)
    }

    // --- version task and configuration cache ---

    private fun assertVersionTaskReusesConfigurationCache(): String {
        runner("version", "--configuration-cache").build()
        val second = runner("version", "--configuration-cache").build()

        assertTrue(second.output.contains("Reusing configuration cache"), second.output)
        assertTrue(second.output.contains("Version Name: 1.2.3"), second.output)
        return second.output
    }

    @Test
    fun `version task reuses configuration cache`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeBuildScript()

        val output = assertVersionTaskReusesConfigurationCache()

        assertFalse(output.contains("Version Code:"), output)
    }

    @Test
    fun `version task reuses configuration cache for android application`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeAndroidAppBuildScript(formFactor = "WEAR")

        val output = assertVersionTaskReusesConfigurationCache()

        assertTrue(output.contains("Version Code: 10020033"), output)
    }

    @Test
    fun `configuration cache is invalidated when version properties change`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeBuildScript()
        runner("version", "--configuration-cache").build()

        writeVersionProperties(major = 1, minor = 2, patch = 4, snapshot = false)
        val result = runner("version", "--configuration-cache").build()

        assertTrue(result.output.contains("Version Name: 1.2.4"), result.output)
    }

    // --- precompiled convention plugins ---

    /** Applies [pluginId] and the version plugin from the `plugins {}` block of a convention plugin in build-logic. */
    private fun writeConventionPluginBuild(pluginId: String, dependency: String, configuration: String) {
        val repositories = "repositories { google(); mavenCentral(); gradlePluginPortal() }"
        // Only this plugin's own classes: the jars in the classpath under test could clash with [dependency]
        val classpath = GradleRunner.create().withPluginClasspath().pluginClasspath
            .filter { it.isDirectory }
            .joinToString { "\"${it.invariantSeparatorsPath}\"" }
        projectDir.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                $repositories
                includeBuild("build-logic")
            }
            dependencyResolutionManagement { $repositories }
            rootProject.name = "test-convention-project"
            """.trimIndent()
        )
        projectDir.resolve("build.gradle.kts").writeText(
            """
            plugins { id("my.convention") }
            val projectVersion = provider { project.version.toString() }
            tasks.register("printProjectVersion") {
                doLast { println("projectVersion=${'$'}{projectVersion.get()}") }
            }
            """.trimIndent()
        )
        val buildLogic = projectDir.resolve("build-logic")
        buildLogic.resolve("src/main/kotlin").mkdirs()
        buildLogic.resolve("settings.gradle.kts").writeText(
            "dependencyResolutionManagement { $repositories }"
        )
        buildLogic.resolve("build.gradle.kts").writeText(
            """
            plugins { `kotlin-dsl` }
            dependencies {
                implementation(files($classpath))
                implementation("$dependency")
            }
            """.trimIndent()
        )
        buildLogic.resolve("src/main/kotlin/my.convention.gradle.kts").writeText(
            """
            plugins {
                id("$pluginId")
                id("io.github.alorma.version")
            }
            $configuration
            """.trimIndent()
        )
    }

    // The plugins must come from build-logic only, so the plugin classpath is not injected
    private fun conventionRunner(vararg tasks: String): GradleRunner =
        GradleRunner.create().withProjectDir(projectDir).withArguments(*tasks, "--stacktrace")

    @Test
    fun `plugin works in the plugins block of a kotlin multiplatform convention plugin`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeConventionPluginBuild(
            pluginId = "org.jetbrains.kotlin.multiplatform",
            dependency = "org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.10",
            configuration = "kotlin { jvm() }",
        )

        val result = conventionRunner("printProjectVersion").build()

        assertTrue(result.output.contains("projectVersion=1.2.3"), result.output)
    }

    @Test
    fun `plugin works in the plugins block of a kotlin jvm convention plugin`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeConventionPluginBuild(
            pluginId = "org.jetbrains.kotlin.jvm",
            dependency = "org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.10",
            configuration = "",
        )

        val result = conventionRunner("printProjectVersion").build()

        assertTrue(result.output.contains("projectVersion=1.2.3"), result.output)
    }

    @Test
    fun `plugin works in the plugins block of an android application convention plugin`() {
        writeVersionProperties(major = 1, minor = 2, patch = 3, snapshot = false)
        writeConventionPluginBuild(
            pluginId = "com.android.application",
            dependency = "com.android.tools.build:gradle:9.1.0",
            configuration = """android { namespace = "com.example.test"; compileSdk = 34 }""",
        )

        val result = conventionRunner("printVersionCode").build()

        assertTrue(result.output.contains("10020031"), result.output)
    }

    // --- missing version.properties ---

    @Test
    fun `missing version properties file only fails when the version is used`() {
        writeBuildScript()

        runner("help").build()
        val result = runner("version").buildAndFail()

        assertTrue(result.output.contains("version.properties file not found"), result.output)
    }

    @Test
    fun `jvm project fails when version properties file is missing`() {
        writeJvmBuildScript(versionPlugin, "`java-library`")

        // Gradle itself reads project.version while configuring a JVM project
        val result = runner("help").buildAndFail()

        assertTrue(result.output.contains("version.properties file not found"), result.output)
    }

    @Test
    fun `build fails when version properties file is missing`() {
        writeBuildScript()
        // intentionally NOT writing version.properties

        val result = runner("printVersionName").buildAndFail()

        assertTrue(
            result.output.contains("version.properties file not found"),
            "Expected error about missing file:\n${result.output}"
        )
    }
}
