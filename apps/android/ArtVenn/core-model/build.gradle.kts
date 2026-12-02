import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    explicitApi()
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test.junit)
}

val publicOpenApi = rootProject.layout.projectDirectory.file("../../../services/public-api/openapi/openapi.json")
val contractPin = layout.projectDirectory.file("public-api.properties")
tasks.test {
    testLogging.showStandardStreams = true
    inputs.files(publicOpenApi, contractPin)
    systemProperty("artvenn.openapi", publicOpenApi.asFile.absolutePath)
    systemProperty("artvenn.contractPin", contractPin.asFile.absolutePath)
}
