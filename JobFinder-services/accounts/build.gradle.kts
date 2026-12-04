plugins { application }
dependencies {
    implementation(project(":runtime"))
    implementation("org.springframework.security:spring-security-crypto:7.0.3")
    implementation("commons-logging:commons-logging:1.3.5")
    implementation("redis.clients:jedis:6.2.0")
    implementation("io.jsonwebtoken:jjwt-api:0.13.0")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.13.0")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.13.0")
}
application { mainClass = "com.ofdun.jobfinder.services.accounts.AccountsApplication" }
