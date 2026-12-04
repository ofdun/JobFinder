plugins { `java-library` }
dependencies {
    api(project(":contracts"))
    api("io.grpc:grpc-netty-shaded:1.75.0")
    api("org.postgresql:postgresql:42.7.10")
    api("com.zaxxer:HikariCP:7.0.2")
    api("com.fasterxml.jackson.core:jackson-databind:2.20.1")
    api("com.rabbitmq:amqp-client:5.27.0")
    api("io.opentelemetry:opentelemetry-sdk:1.62.0")
    api("io.opentelemetry:opentelemetry-exporter-otlp:1.62.0")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.17")
}
