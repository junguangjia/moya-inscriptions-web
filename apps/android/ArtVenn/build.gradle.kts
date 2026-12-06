import java.util.zip.ZipFile
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.work.DisableCachingByDefault

plugins {
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

abstract class VerifyJvmRuntime : DefaultTask() {
    @get:Input
    abstract val coordinates: ListProperty<String>

    @get:Classpath
    abstract val artifacts: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val androidGroup = Regex("^(?:androidx[.:]|com\\.android[.:]|android:)")
        val androidCoordinates = coordinates.get().filter { androidGroup.containsMatchIn(it) }
        val androidFiles = artifacts.files.filter { file ->
            file.extension == "aar" || (
                file.extension == "jar" && ZipFile(file).use { jar ->
                    jar.entries().asSequence().any { entry ->
                        entry.name.startsWith("android/") && entry.name.endsWith(".class")
                    }
                }
            )
        }
        check(androidCoordinates.isEmpty() && androidFiles.isEmpty()) {
            "Android runtime artifacts in ${path}: ${androidCoordinates + androidFiles.map { it.name }}"
        }
    }
}

@DisableCachingByDefault(because = "Prepares external artifacts without producing build outputs")
abstract class PrepareAndroidValidationDependencies : DefaultTask() {
    @get:Classpath
    abstract val artifacts: ConfigurableFileCollection

    @TaskAction
    fun prepare() {
        logger.lifecycle("Prepared ${artifacts.files.size} Android dependency artifacts")
    }
}

val validationDependencies = tasks.register<PrepareAndroidValidationDependencies>("prepareAndroidValidationDependencies")
val androidProjects = subprojects
val validationClasspaths = Regex(
    "(?:debug|debugUnitTest|debugAndroidTest|release|benchmarkRelease|nonMinifiedRelease|test)?(?:compileClasspath|runtimeClasspath)",
    RegexOption.IGNORE_CASE,
)
val validationTools = setOf(
    "androidLintTool", "lintChecks", "robolectricRuntime", "composeMappingProducerClasspath",
    "kotlinCompilerClasspath", "kotlinBuildToolsApiClasspath",
    "debugLintChecksClasspath", "debugUnitTestLintChecksClasspath", "debugAndroidTestLintChecksClasspath",
    "releaseLintChecksClasspath",
)
gradle.projectsEvaluated {
    validationDependencies.configure {
        for (module in androidProjects) {
            val configurations = module.configurations.filter { configuration ->
                val name = configuration.name
                configuration.isCanBeResolved &&
                    (validationClasspaths.matches(name) || name in validationTools || name.startsWith("kotlinCompilerPluginClasspath"))
            }
            for (configuration in configurations) {
                artifacts.from(configuration.incoming.artifactView {
                    componentFilter { it is ModuleComponentIdentifier }
                }.files)
            }
        }
    }
}

// Every plain Kotlin/JVM core module carries the runtime-boundary guard.
subprojects.filter { it.name.startsWith("core-") }.forEach { module ->
    module.pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        val runtime = module.configurations.named("runtimeClasspath")
        module.tasks.register<VerifyJvmRuntime>("verifyJvmRuntime") {
            coordinates.set(runtime.flatMap { it.incoming.artifacts.resolvedArtifacts }.map { artifacts ->
                artifacts.map { it.id.componentIdentifier.displayName }.sorted()
            })
            artifacts.from(runtime)
        }
    }
}
