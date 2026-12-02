plugins { base }
subprojects {
    apply(plugin = "java-library")
    group = "com.ofdun.services"
    version = "1.0.0"
    repositories { mavenCentral() }
    configure<JavaPluginExtension> { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
    tasks.withType<Test> { useJUnitPlatform() }
    dependencies {
        "testImplementation"("org.junit.jupiter:junit-jupiter:5.12.2")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher:1.12.2")
    }
}
