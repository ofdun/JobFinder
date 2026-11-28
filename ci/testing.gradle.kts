import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test

val testSourceSet = extensions.getByType<SourceSetContainer>().named("test")

tasks.register<Test>("e2eTest") {
    group = "verification"
    description = "Run the HTTP acceptance scenario against an isolated application and databases."
    testClassesDirs = testSourceSet.get().output.classesDirs
    classpath = testSourceSet.get().runtimeClasspath
    include("**/*E2E.class")
    exclude("**/PaymentJourneyE2E.class")
    shouldRunAfter(tasks.named("integrationTest"))
}

tasks.named("testAll") {
    description = "Run unit, integration and HTTP acceptance tests (requires Docker, curl, jq and the Ollama image)."
    dependsOn(tasks.named("e2eTest"))
}

tasks.register<Test>("bddTest") {
    group = "verification"
    description = "Run authentication BDD scenarios against an isolated application."
    testClassesDirs = testSourceSet.get().output.classesDirs
    classpath = testSourceSet.get().runtimeClasspath
    include("**/AuthenticationBddE2E.class")
    useJUnitPlatform {
        includeEngines("junit-platform-suite")
    }
}

listOf("Mock", "Real").forEach { mode ->
    tasks.register<Test>("payments${mode}Test") {
        group = "verification"
        description = "Проверка интеграции ЮKassa: $mode."
        testClassesDirs = testSourceSet.get().output.classesDirs
        classpath = testSourceSet.get().runtimeClasspath
        include("**/PaymentJourneyE2E.class")
        systemProperty("payments.real", (mode == "Real").toString())
        outputs.upToDateWhen { false }
        doFirst {
            if (mode == "Real") {
                require(!System.getenv("YOOKASSA_SHOP_ID").isNullOrBlank()) { "Задайте YOOKASSA_SHOP_ID тестового магазина" }
                require(System.getenv("YOOKASSA_SECRET_KEY")?.startsWith("test_") == true) { "Нужен тестовый YOOKASSA_SECRET_KEY" }
            }
        }
    }
}

tasks.named("testAll") {
    dependsOn(tasks.named("paymentsMockTest"))
}
