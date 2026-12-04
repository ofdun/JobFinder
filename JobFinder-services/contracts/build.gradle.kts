plugins {
    `java-library`
    id("com.google.protobuf") version "0.9.5"
}
dependencies {
    api("io.grpc:grpc-protobuf:1.75.0")
    api("io.grpc:grpc-stub:1.75.0")
    api("com.google.protobuf:protobuf-java:4.28.2")
    compileOnly("javax.annotation:javax.annotation-api:1.3.2")
}
protobuf {
    protoc { artifact = "com.google.protobuf:protoc:4.28.2" }
    plugins { create("grpc") { artifact = "io.grpc:protoc-gen-grpc-java:1.75.0" } }
    generateProtoTasks { all().forEach { it.plugins { create("grpc") } } }
}
