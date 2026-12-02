plugins { application }
dependencies {
    implementation(project(":runtime"))
}
application { mainClass = "com.ofdun.jobfinder.services.matching.MatchingApplication" }
